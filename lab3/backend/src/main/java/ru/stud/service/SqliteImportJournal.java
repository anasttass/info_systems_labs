package ru.stud.service;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

final class SqliteImportJournal {
    private final String url;

    SqliteImportJournal(Path file) {
        url = "jdbc:sqlite:" + file;
    }

    void add(String name) throws IOException {
        update("INSERT INTO import_journal (name) VALUES (?)", name);
    }

    void rename(String from, String to) throws IOException {
        update("UPDATE import_journal SET name = ? WHERE name = ?", to, from);
    }

    void remove(String name) throws IOException {
        update("DELETE FROM import_journal WHERE name = ?", name);
    }

    List<String> entries() throws IOException {
        try (var connection = open();
             var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT name FROM import_journal")) {
            List<String> names = new ArrayList<>();
            while (rows.next()) {
                names.add(rows.getString(1));
            }
            return names;
        } catch (SQLException ex) {
            throw new IOException("Не удалось прочитать журнал импорта", ex);
        }
    }

    private void update(String sql, String... values) throws IOException {
        try (var connection = open(); var statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) {
                statement.setString(i + 1, values[i]);
            }
            if (statement.executeUpdate() != 1) {
                throw new IOException("Ожидалось изменение одной записи журнала импорта");
            }
        } catch (SQLException ex) {
            throw new IOException("Не удалось записать решение в журнал импорта", ex);
        }
    }

    private Connection open() throws SQLException {
        Connection connection = DriverManager.getConnection(url);
        try (var statement = connection.createStatement()) {
            // SQLite's rollback journal provides durable updates on Windows.
            statement.execute("PRAGMA journal_mode = DELETE");
            statement.execute("PRAGMA synchronous = EXTRA");
            statement.execute("CREATE TABLE IF NOT EXISTS import_journal (name TEXT NOT NULL PRIMARY KEY)");
            return connection;
        } catch (SQLException ex) {
            try {
                connection.close();
            } catch (SQLException closeError) {
                ex.addSuppressed(closeError);
            }
            throw ex;
        }
    }
}
