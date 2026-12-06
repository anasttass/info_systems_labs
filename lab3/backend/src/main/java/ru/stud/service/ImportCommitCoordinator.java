package ru.stud.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import ru.stud.dto.ImportHumanForm;
import ru.stud.model.LoadingRecord;
import ru.stud.model.RecordStatus;
import ru.stud.model.User;
import ru.stud.websocket.HumanBeingWebSocketHandler;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.List;
import java.util.UUID;

import static java.nio.file.StandardOpenOption.*;

@Service
public class ImportCommitCoordinator {
    private static final Logger log = LoggerFactory.getLogger(ImportCommitCoordinator.class);
    private final ImportTransactionService transaction;
    private final ImportFileStorage storage;
    private final JdbcTemplate jdbc;
    private final HumanBeingWebSocketHandler websocket;
    private final Path journal;
    private final SqliteImportJournal sqliteJournal;
    private final boolean failAfterUpload;

    public ImportCommitCoordinator(ImportTransactionService transaction, ImportFileStorage storage,
                                   JdbcTemplate jdbc, HumanBeingWebSocketHandler websocket,
                                   @Value("${imports.commit.journal:../.rustfs/transactions}") String journal,
                                   @Value("${imports.demo.fail-after-upload:false}") boolean failAfterUpload) {
        this.transaction = transaction;
        this.storage = storage;
        this.jdbc = jdbc;
        this.websocket = websocket;
        this.journal = Path.of(journal).toAbsolutePath().normalize();
        this.sqliteJournal = System.getProperty("os.name").startsWith("Windows")
                ? new SqliteImportJournal(this.journal.resolve("decisions.sqlite"))
                : null;
        this.failAfterUpload = failAfterUpload;
    }

    public void verifyPostgresConfiguration() {
        String limit = jdbc.queryForObject("show max_prepared_transactions", String.class);
        if (limit == null || Integer.parseInt(limit) == 0) {
            throw new ImportService.ImportFailedException(
                    "Для импорта включите max_prepared_transactions в PostgreSQL и перезапустите сервер");
        }
    }

    public synchronized boolean importFile(List<ImportHumanForm> items, User owner,
                                           LoadingRecord record, byte[] bytes) {
        try (var channel = openJournalLock(); var lock = channel.lock()) {
            return coordinate(items, owner, record, bytes);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private boolean coordinate(List<ImportHumanForm> items, User owner, LoadingRecord record, byte[] bytes) {
        String id = "lab3_" + record.getId() + "_" + UUID.randomUUID().toString().replace("-", "");
        Path pending = journal.resolve(id + ".pending");
        Path commit = journal.resolve(id + ".commit");

        try {
            persistIntent(pending);
            storage.upload(stagedKey(id), bytes);
            if (failAfterUpload) {
                throw new IllegalStateException("Демонстрационный сбой после подготовки файла");
            }
            transaction.prepare(items, owner, record, finalKey(id), id);
            if (sqliteJournal == null) {
                Files.move(pending, commit, StandardCopyOption.ATOMIC_MOVE);
                syncDirectory(journal);
            } else {
                sqliteJournal.rename(pending.getFileName().toString(), commit.getFileName().toString());
            }
        } catch (Exception ex) {
            List<String> entries;
            try {
                entries = journalEntries();
            } catch (IOException journalError) {
                ex.addSuppressed(journalError);
                log.error("Не удалось определить сохранённое решение по импорту {}", id, ex);
                return false;
            }
            if (entries.contains(commit.getFileName().toString())) {
                log.error("Решение по импорту {} будет завершено при восстановлении", id, ex);
                return false;
            }
            if (entries.contains(pending.getFileName().toString())) {
                try {
                    finish(pending, id, false);
                } catch (RuntimeException | IOException rollbackError) {
                    ex.addSuppressed(rollbackError);
                }
            }
            log.warn("Ошибка подготовки импорта {}", id, ex);
            throw new ImportService.ImportFailedException("Импорт #" + record.getId() + " отклонён: "
                    + (ex instanceof IllegalStateException ? ex.getMessage() : "ошибка подготовки"), ex);
        }

        try {
            finish(commit, id, true);
            return true;
        } catch (RuntimeException | IOException ex) {
            log.warn("Фиксация импорта {} будет продолжена при восстановлении", id, ex);
            return false;
        }
    }

    @Scheduled(fixedDelay = 5000)
    public synchronized void recover() {
        if (!Files.isDirectory(journal)) {
            return;
        }
        try (var channel = openJournalLock(); var lock = channel.tryLock()) {
            if (lock != null) {
                recoverEntries();
            }
        } catch (IOException ex) {
            log.warn("Не удалось открыть журнал импорта", ex);
        }
    }

    private void recoverEntries() throws IOException {
        for (String name : journalEntries()) {
            if (!name.matches("lab3_[0-9]+_[a-f0-9]{32}\\.(pending|commit)")) {
                continue;
            }
            try {
                if (sqliteJournal == null) {
                    syncDirectory(journal);
                }
                finish(journal.resolve(name), name.substring(0, name.lastIndexOf('.')), name.endsWith(".commit"));
            } catch (RuntimeException | IOException ex) {
                log.warn("Не удалось завершить восстановление {}", name, ex);
            }
        }
    }

    private List<String> journalEntries() throws IOException {
        if (sqliteJournal != null) {
            return sqliteJournal.entries();
        }
        try (var entries = Files.list(journal)) {
            return entries.map(entry -> entry.getFileName().toString()).toList();
        }
    }

    private FileChannel openJournalLock() throws IOException {
        Files.createDirectories(journal);
        if (sqliteJournal == null) {
            syncDirectory(journal.getParent());
        }
        return FileChannel.open(journal.resolve(".lock"), CREATE, WRITE);
    }

    private void finish(Path entry, String id, boolean commit) throws IOException {
        long recordId = Long.parseLong(id.split("_")[1]);
        if (commit) {
            // Copy can be retried as long as the staged object exists.
            if (!storage.exists(finalKey(id))) {
                storage.copy(stagedKey(id), finalKey(id));
            }
            resolvePostgres(id, true);
            storage.delete(stagedKey(id));
            websocket.notifyClients();
        } else {
            try {
                resolvePostgres(id, false);
                jdbc.update("update lab2_loading_record set status = ? where id = ? and status = ?",
                        RecordStatus.FAILED.name(), recordId, RecordStatus.PENDING.name());
            } finally {
                storage.delete(stagedKey(id));
            }
        }
        if (sqliteJournal == null) {
            Files.delete(entry);
            syncDirectory(journal);
        } else {
            sqliteJournal.remove(entry.getFileName().toString());
        }
    }

    private void resolvePostgres(String id, boolean commit) {
        try {
            // This JDBC operation uses a new autocommit connection, outside the prepare transaction.
            jdbc.execute((commit ? "COMMIT PREPARED '" : "ROLLBACK PREPARED '") + id + "'");
        } catch (org.springframework.dao.DataAccessException ex) {
            if (!(ex.getMostSpecificCause() instanceof java.sql.SQLException sql)
                    || !"42704".equals(sql.getSQLState())) {
                throw ex;
            }
            if (commit) {
                long recordId = Long.parseLong(id.split("_")[1]);
                Integer count = jdbc.queryForObject(
                        "select count(*) from lab2_loading_record where id = ? and status = ? and file_key = ?",
                        Integer.class, recordId, RecordStatus.SUCCEED.name(), finalKey(id));
                if (count == null || count != 1) {
                    throw ex;
                }
            }
        }
    }

    private void persistIntent(Path entry) throws IOException {
        if (sqliteJournal != null) {
            sqliteJournal.add(entry.getFileName().toString());
            return;
        }
        try (var file = FileChannel.open(entry, CREATE_NEW, WRITE)) {
            file.force(true);
        }
        syncDirectory(journal);
    }

    private void syncDirectory(Path path) throws IOException {
        try (var directory = FileChannel.open(path, READ)) {
            directory.force(true);
        }
    }

    private String stagedKey(String id) {
        return "staging/" + id + ".json";
    }

    private String finalKey(String id) {
        return "imports/" + id + ".json";
    }
}
