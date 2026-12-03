package com.example.todo;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Properties;

/**
 * Data access for the {@code todos} table (plain JDBC).
 *
 * <p>Every call opens a short-lived connection. That is plenty for a lab-sized service and keeps
 * the code free of a connection pool.
 */
final class TodoStore {

    private static final String COLUMNS = "id, title, done, created_by, created_at, updated_at";

    private final String url;
    private final Properties properties = new Properties();

    TodoStore(Config config) {
        String host = config.dbHost().contains(":") ? "[" + config.dbHost() + "]" : config.dbHost(); // IPv6 literal
        this.url = "jdbc:postgresql://" + host + ":" + config.dbPort() + "/"
                + URLEncoder.encode(config.dbName(), StandardCharsets.UTF_8);
        properties.setProperty("user", config.dbUser());
        properties.setProperty("password", config.dbPassword());
        properties.setProperty("sslmode", config.dbSslMode());
        properties.setProperty("connectTimeout", "5"); // seconds
        properties.setProperty("loginTimeout", "5");
        properties.setProperty("socketTimeout", "30");
        properties.setProperty("ApplicationName", "todo-api-java");
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(url, properties);
    }

    /** True when the todos table exists. Throws when the database cannot be reached. */
    boolean hasSchema() throws SQLException {
        try (Connection connection = connect();
                Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("SELECT to_regclass('todos') IS NOT NULL")) {
            return rows.next() && rows.getBoolean(1);
        }
    }

    boolean ping() {
        try (Connection connection = connect();
                Statement statement = connection.createStatement()) {
            statement.execute("SELECT 1");
            return true;
        } catch (SQLException e) {
            return false;
        }
    }

    List<Todo> list() throws SQLException {
        try (Connection connection = connect();
                Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("SELECT " + COLUMNS + " FROM todos ORDER BY id")) {
            List<Todo> todos = new ArrayList<>();
            while (rows.next()) {
                todos.add(read(rows));
            }
            return todos;
        }
    }

    Optional<Todo> get(long id) throws SQLException {
        try (Connection connection = connect();
                PreparedStatement statement =
                        connection.prepareStatement("SELECT " + COLUMNS + " FROM todos WHERE id = ?")) {
            statement.setLong(1, id);
            return first(statement);
        }
    }

    Todo create(String title, boolean done, String createdBy) throws SQLException {
        try (Connection connection = connect();
                PreparedStatement statement = connection.prepareStatement(
                        "INSERT INTO todos (title, done, created_by) VALUES (?, ?, ?) RETURNING " + COLUMNS)) {
            statement.setString(1, title);
            statement.setBoolean(2, done);
            statement.setString(3, createdBy);
            return first(statement).orElseThrow(() -> new SQLException("INSERT returned no row"));
        }
    }

    Optional<Todo> update(long id, String title, boolean done) throws SQLException {
        try (Connection connection = connect();
                PreparedStatement statement = connection.prepareStatement(
                        "UPDATE todos SET title = ?, done = ?, updated_at = now() WHERE id = ? RETURNING " + COLUMNS)) {
            statement.setString(1, title);
            statement.setBoolean(2, done);
            statement.setLong(3, id);
            return first(statement);
        }
    }

    boolean delete(long id) throws SQLException {
        try (Connection connection = connect();
                PreparedStatement statement = connection.prepareStatement("DELETE FROM todos WHERE id = ?")) {
            statement.setLong(1, id);
            return statement.executeUpdate() == 1;
        }
    }

    private static Optional<Todo> first(PreparedStatement statement) throws SQLException {
        try (ResultSet rows = statement.executeQuery()) {
            return rows.next() ? Optional.of(read(rows)) : Optional.empty();
        }
    }

    private static Todo read(ResultSet rows) throws SQLException {
        return new Todo(
                rows.getLong("id"),
                rows.getString("title"),
                rows.getBoolean("done"),
                rows.getString("created_by"),
                rows.getObject("created_at", OffsetDateTime.class).toInstant(),
                rows.getObject("updated_at", OffsetDateTime.class).toInstant());
    }
}
