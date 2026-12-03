package com.example.todo;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/** One-line log messages on stdout with a UTC timestamp, the same format as the other implementations. */
final class Log {

    private Log() {}

    static void info(String message) {
        write("INFO", message);
    }

    static void error(String message) {
        write("ERROR", message);
    }

    private static void write(String level, String message) {
        System.out.println(Instant.now().truncatedTo(ChronoUnit.SECONDS) + " " + level + " " + message);
    }

    /** Shortens driver errors to one line and names the root cause, for example an unknown host. */
    static String firstLine(Throwable error) {
        String message = error.getMessage() == null ? error.toString() : error.getMessage().strip();
        int newline = message.indexOf('\n');
        if (newline >= 0) {
            message = message.substring(0, newline);
        }
        Throwable root = error;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root == error ? message : message + " (" + root + ")";
    }
}
