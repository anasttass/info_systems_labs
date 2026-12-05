package ru.stud.service;

import jakarta.persistence.EntityManager;
import org.hibernate.CacheMode;
import org.hibernate.Session;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.stud.dto.ImportHumanForm;
import ru.stud.model.*;
import ru.stud.repository.*;
import java.util.List;

@Service
public class ImportTransactionService {
    private final LoadingRecordRepository records;
    private final HumanBeingRepository humans;
    private final CoordinatesRepository coordinates;
    private final CarRepository cars;
    private final EntityManager entityManager;

    public ImportTransactionService(HumanBeingRepository humans, CoordinatesRepository coordinates,
                                    CarRepository cars, LoadingRecordRepository records,
                                    EntityManager entityManager) {
        this.records = records;
        this.humans = humans;
        this.coordinates = coordinates;
        this.cars = cars;
        this.entityManager = entityManager;
    }

    @Transactional(rollbackFor = Exception.class)
    public void prepare(List<ImportHumanForm> items, User owner, LoadingRecord record,
                        String key, String transactionId) {
        if (!transactionId.matches("lab3_[0-9]+_[a-f0-9]{32}")) {
            throw new IllegalArgumentException("Недопустимый идентификатор транзакции");
        }
        Session session = entityManager.unwrap(Session.class);
        CacheMode previousCacheMode = session.getCacheMode();
        session.setCacheMode(CacheMode.IGNORE);
        try {
            for (ImportHumanForm item : items) {
                Coordinates c = new Coordinates();
                c.setX(item.coordinates().getX());
                c.setY(item.coordinates().getY());
                c = coordinates.save(c);
                Car car = null;
                if (item.car() != null) {
                    car = new Car();
                    car.setCool(item.car().getCool());
                    car = cars.save(car);
                }
                HumanBeing human = new HumanBeing();
                human.setOwner(owner);
                human.setName(item.name());
                human.setCoordinates(c);
                human.setRealHero(item.realHero());
                human.setHasToothpick(item.hasToothpick());
                human.setCar(car);
                human.setMood(item.mood());
                human.setImpactSpeed(item.impactSpeed());
                human.setSoundtrackName(item.soundtrackName());
                human.setMinutesOfWaiting(item.minutesOfWaiting());
                human.setWeaponType(item.weaponType());
                humans.save(human);
            }
            record.setFileKey(key);
            record.setStatus(RecordStatus.SUCCEED);
            record.setNumberOfEntities(items.size());
            records.saveAndFlush(record);
            session.doWork(connection -> {
                try (var statement = connection.createStatement()) {
                    statement.execute("PREPARE TRANSACTION '" + transactionId + "'");
                }
            });
            entityManager.clear();
        } finally {
            session.setCacheMode(previousCacheMode);
        }
    }
}
