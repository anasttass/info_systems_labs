package ru.stud.service;

import com.fasterxml.jackson.databind.*;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import ru.stud.dto.ImportHistoryResponse;
import ru.stud.dto.ImportHumanForm;
import ru.stud.model.*;
import ru.stud.repository.*;

import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ImportService {
    private final ObjectMapper mapper;
    private final Validator validator;
    private final ImportCommitCoordinator transaction;
    private final LoadingRecordRepository records;
    private final UserRepository users;
    private final ImportFileStorage storage;

    public ImportService(ObjectMapper mapper, Validator validator, ImportCommitCoordinator transaction,
                         LoadingRecordRepository records, UserRepository users, ImportFileStorage storage) {
        this.storage = storage;
        this.mapper = mapper;
        this.validator = validator;
        this.transaction = transaction;
        this.records = records;
        this.users = users;
    }

    public ImportHistoryResponse importFile(MultipartFile file, Jwt jwt) {
        User user = currentUser(jwt);
        transaction.verifyPostgresConfiguration();
        LoadingRecord record = new LoadingRecord();
        record.setCreator(user);
        record.setStatus(RecordStatus.PENDING);
        record = records.saveAndFlush(record);
        byte[] bytes;
        List<ImportHumanForm> items = new ArrayList<>();
        try {
            if (file.isEmpty()) throw new IllegalArgumentException("Файл пуст");
            bytes = file.getBytes();
            JsonNode root = mapper.readTree(bytes);
            if (root == null || !root.isArray() || root.isEmpty())
                throw new IllegalArgumentException("Ожидается непустой JSON-массив");
            int index = 0;
            for (JsonNode node : root) {
                if (!node.isObject()) throw new IllegalArgumentException("Элемент " + index + " должен быть объектом");
                ImportHumanForm item = mapper.treeToValue(node, ImportHumanForm.class);
                Set<ConstraintViolation<ImportHumanForm>> violations = validator.validate(item);
                if (!violations.isEmpty()) {
                    var violation = violations.iterator().next();
                    throw new IllegalArgumentException("Элемент " + index + ": " + violation.getPropertyPath() + " — " + violation.getMessage());
                }
                items.add(item);
                index++;
            }
        } catch (Exception ex) {
            long id = record.getId();
            try {
                records.findById(id).filter(saved -> saved.getStatus() == RecordStatus.PENDING)
                        .ifPresent(saved -> {
                            saved.setStatus(RecordStatus.FAILED);
                            records.save(saved);
                        });
            } catch (RuntimeException journalError) {
                ex.addSuppressed(journalError);
            }
            org.slf4j.LoggerFactory.getLogger(ImportService.class).warn("Ошибка импорта {}", id, ex);
            throw new ImportFailedException("Импорт #" + record.getId() + " отклонён: " + ex.getMessage());
        }
        boolean committed = transaction.importFile(items, user, record, bytes);
        return new ImportHistoryResponse(record.getId(),
                committed ? RecordStatus.SUCCEED : RecordStatus.PENDING,
                user.getLogin(), committed ? items.size() : null, committed);
    }

    public List<ImportHistoryResponse> history(Jwt jwt) {
        User user = currentUser(jwt);
        List<LoadingRecord> list = user.getRole() == UserRoles.ADMIN
                ? records.findAllByOrderByIdDesc()
                : records.findByCreatorIdOrderByIdDesc(user.getId());
        return list.stream().map(this::response).toList();
    }

    public byte[] download(long id, Jwt jwt) {
        User user = currentUser(jwt);
        LoadingRecord record = records.findById(id)
                .filter(saved -> user.getRole() == UserRoles.ADMIN
                        || saved.getCreator().getId().equals(user.getId()))
                .filter(saved -> saved.getStatus() == RecordStatus.SUCCEED && saved.getFileKey() != null)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Файл импорта не найден"));
        try {
            return storage.download(record.getFileKey());
        } catch (software.amazon.awssdk.services.s3.model.NoSuchKeyException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Файл импорта не найден", ex);
        } catch (RuntimeException ex) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Хранилище недоступно", ex);
        }
    }

    private User currentUser(Jwt jwt) {
        Long id = Long.valueOf(jwt.getSubject());
        return users.findById(id).orElseThrow(() -> new IllegalArgumentException("Пользователь не найден"));
    }

    private ImportHistoryResponse response(LoadingRecord r) {
        return new ImportHistoryResponse(r.getId(), r.getStatus(), r.getCreator().getLogin(), r.getNumberOfEntities(),
                r.getStatus() == RecordStatus.SUCCEED && r.getFileKey() != null);
    }

    public static class ImportFailedException extends RuntimeException {
        public ImportFailedException(String message) { super(message); }
        public ImportFailedException(String message, Throwable cause) { super(message, cause); }
    }
}
