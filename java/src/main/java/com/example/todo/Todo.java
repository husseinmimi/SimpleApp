package com.example.todo;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** One row of the {@code todos} table. */
record Todo(long id, String title, boolean done, String createdBy, Instant createdAt, Instant updatedAt) {

    /** RFC 3339 in UTC with millisecond precision, for example 2026-01-31T09:15:02.417Z. */
    private static final DateTimeFormatter TIMESTAMP =
            DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT).withZone(ZoneOffset.UTC);

    /** The JSON representation; the insertion order is the field order of the API contract. */
    Map<String, Object> toJson() {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", id);
        json.put("title", title);
        json.put("done", done);
        json.put("created_by", createdBy);
        json.put("created_at", TIMESTAMP.format(createdAt));
        json.put("updated_at", TIMESTAMP.format(updatedAt));
        return json;
    }
}
