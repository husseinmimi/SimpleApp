package com.example.todo;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** HTTP routing and request handling for the todo API. */
final class TodoApi implements HttpHandler {

    private static final int MAX_TITLE_LENGTH = 200;
    private static final int MAX_BODY_BYTES = 1024 * 1024;
    private static final int MAX_ID_DIGITS = 18;
    private static final String ASCII_WHITESPACE = " \t\n\r\f\u000B";

    /** An error that is reported to the client as {"error": message}. */
    private static final class ApiException extends Exception {
        private static final long serialVersionUID = 1L;
        final int status;

        ApiException(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    /** What a route produced: a status code and an optional JSON body. */
    private record Result(int status, Object body, String location) {
        static Result json(int status, Object body) {
            return new Result(status, body, null);
        }
    }

    private final TodoStore store;
    private final String version;

    TodoApi(TodoStore store, String version) {
        this.store = store;
        this.version = version;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        long started = System.nanoTime();
        String method = exchange.getRequestMethod();
        String path = exchange.getRequestURI().getPath();
        int status;
        try (exchange) {
            Result result;
            try {
                result = route(exchange, method, path);
            } catch (ApiException e) {
                result = Result.json(e.status, Map.of("error", e.getMessage()));
            } catch (SQLException e) {
                Log.error("database error: " + Log.firstLine(e));
                result = Result.json(500, Map.of("error", "internal server error"));
            } catch (RuntimeException e) {
                Log.error("unhandled error: " + e);
                e.printStackTrace(System.out);
                result = Result.json(500, Map.of("error", "internal server error"));
            }
            status = result.status();
            send(exchange, method, result);
        }
        if (!path.equals("/healthz")) { // keep health probes out of the log
            double elapsedMs = (System.nanoTime() - started) / 1_000_000.0;
            Log.info(String.format(Locale.ROOT, "%s %s %d %.1fms", method, path, status, elapsedMs));
        }
    }

    private Result route(HttpExchange exchange, String method, String path) throws ApiException, SQLException, IOException {
        if (path.equals("/")) {
            allow(exchange, method, "GET", "HEAD");
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("service", "todo-api");
            body.put("language", Main.LANGUAGE);
            body.put("version", version);
            return Result.json(200, body);
        }
        if (path.equals("/healthz")) {
            allow(exchange, method, "GET", "HEAD");
            boolean up = store.ping();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("status", up ? "ok" : "error");
            body.put("language", Main.LANGUAGE);
            body.put("database", up ? "up" : "down");
            return Result.json(up ? 200 : 503, body);
        }
        if (path.equals("/api/todos")) {
            allow(exchange, method, "GET", "HEAD", "POST");
            if (method.equals("POST")) {
                TodoInput input = readTodoInput(exchange);
                Todo created = store.create(input.title(), input.done(), Main.LANGUAGE);
                return new Result(201, created.toJson(), "/api/todos/" + created.id());
            }
            List<Map<String, Object>> todos = new ArrayList<>();
            for (Todo todo : store.list()) {
                todos.add(todo.toJson());
            }
            return Result.json(200, todos);
        }
        if (path.startsWith("/api/todos/") && path.indexOf('/', "/api/todos/".length()) < 0
                && path.length() > "/api/todos/".length()) {
            allow(exchange, method, "DELETE", "GET", "HEAD", "PUT");
            long id = parseId(path.substring("/api/todos/".length()));
            switch (method) {
                case "PUT": {
                    TodoInput input = readTodoInput(exchange);
                    Todo updated = store.update(id, input.title(), input.done()).orElseThrow(TodoApi::todoNotFound);
                    return Result.json(200, updated.toJson());
                }
                case "DELETE":
                    if (!store.delete(id)) {
                        throw todoNotFound();
                    }
                    return Result.json(204, null);
                default:
                    return Result.json(200, store.get(id).orElseThrow(TodoApi::todoNotFound).toJson());
            }
        }
        throw new ApiException(404, "not found");
    }

    private static ApiException todoNotFound() {
        return new ApiException(404, "todo not found");
    }

    /** Throws 405 with an Allow header unless the request method is listed. */
    private static void allow(HttpExchange exchange, String method, String... allowed) throws ApiException {
        for (String candidate : allowed) {
            if (candidate.equals(method)) {
                return;
            }
        }
        exchange.getResponseHeaders().set("Allow", String.join(", ", allowed));
        throw new ApiException(405, "method not allowed");
    }

    private static long parseId(String raw) throws ApiException {
        if (raw.length() > MAX_ID_DIGITS || !raw.chars().allMatch(c -> c >= '0' && c <= '9')) {
            throw todoNotFound();
        }
        return Long.parseLong(raw);
    }

    private record TodoInput(String title, boolean done) {}

    /** Parses and validates the JSON body of a create or update request. */
    private static TodoInput readTodoInput(HttpExchange exchange) throws ApiException, IOException {
        byte[] raw = exchange.getRequestBody().readNBytes(MAX_BODY_BYTES + 1);
        if (raw.length > MAX_BODY_BYTES) {
            throw new ApiException(413, "request body too large");
        }

        Object payload;
        try {
            payload = Json.parse(new String(raw, StandardCharsets.UTF_8));
        } catch (Json.ParseException e) {
            payload = null;
        }
        if (!(payload instanceof Map)) {
            throw new ApiException(400, "request body must be a JSON object");
        }
        Map<?, ?> fields = (Map<?, ?>) payload;

        String title = fields.get("title") instanceof String ? trim((String) fields.get("title")) : "";
        if (title.isEmpty()) {
            throw new ApiException(400, "title is required and must be a non-empty string");
        }
        title = replaceLoneSurrogates(title);
        if (title.indexOf('\0') >= 0) {
            throw new ApiException(400, "title must not contain NUL characters");
        }
        if (title.codePointCount(0, title.length()) > MAX_TITLE_LENGTH) {
            throw new ApiException(400, "title must be at most " + MAX_TITLE_LENGTH + " characters");
        }

        boolean done = false;
        if (fields.containsKey("done")) {
            if (!(fields.get("done") instanceof Boolean)) {
                throw new ApiException(400, "done must be a boolean");
            }
            done = (Boolean) fields.get("done");
        }
        return new TodoInput(title, done);
    }

    /** Removes leading and trailing ASCII whitespace (String.strip() would also remove other Unicode spaces). */
    private static String trim(String value) {
        int start = 0;
        int end = value.length();
        while (start < end && ASCII_WHITESPACE.indexOf(value.charAt(start)) >= 0) {
            start++;
        }
        while (end > start && ASCII_WHITESPACE.indexOf(value.charAt(end - 1)) >= 0) {
            end--;
        }
        return value.substring(start, end);
    }

    /** A JSON string may carry an unpaired surrogate, which PostgreSQL cannot store: make it U+FFFD. */
    private static String replaceLoneSurrogates(String value) {
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isHighSurrogate(c) && i + 1 < value.length() && Character.isLowSurrogate(value.charAt(i + 1))) {
                out.append(c).append(value.charAt(++i));
            } else {
                out.append(Character.isSurrogate(c) ? '�' : c);
            }
        }
        return out.toString();
    }

    private static void send(HttpExchange exchange, String method, Result result) throws IOException {
        if (result.location() != null) {
            exchange.getResponseHeaders().set("Location", result.location());
        }
        if (result.status() == 204) {
            exchange.sendResponseHeaders(204, -1);
            return;
        }
        byte[] body = (Json.write(result.body()) + "\n").getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        if (method.equals("HEAD")) {
            exchange.getResponseHeaders().set("Content-Length", Integer.toString(body.length));
            exchange.sendResponseHeaders(result.status(), -1);
            return;
        }
        exchange.sendResponseHeaders(result.status(), body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }
}
