package com.example.todo;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Map;

/** Settings read once from environment variables (see docs/api.md). */
record Config(
        int appPort,
        String appVersion,
        String dbHost,
        int dbPort,
        String dbName,
        String dbUser,
        String dbPassword,
        String dbSslMode) {

    /** The environment does not describe a usable configuration. */
    static final class ConfigException extends Exception {
        private static final long serialVersionUID = 1L;

        ConfigException(String message) {
            super(message);
        }
    }

    static Config fromEnv(Map<String, String> env) throws ConfigException {
        return new Config(
                port(env, "APP_PORT", 8080),
                optional(env, "APP_VERSION", "dev"),
                required(env, "DB_HOST"),
                port(env, "DB_PORT", 5432),
                required(env, "DB_NAME"),
                required(env, "DB_USER"),
                password(env),
                sslMode(env));
    }

    private static String optional(Map<String, String> env, String name, String fallback) {
        String value = env.get(name);
        return value == null || value.isEmpty() ? fallback : value;
    }

    private static String required(Map<String, String> env, String name) throws ConfigException {
        String value = optional(env, name, null);
        if (value == null) {
            throw new ConfigException("missing required environment variable " + name);
        }
        return value;
    }

    private static int port(Map<String, String> env, String name, int fallback) throws ConfigException {
        String raw = optional(env, name, null);
        if (raw == null) {
            return fallback;
        }
        if (raw.length() <= 5 && raw.chars().allMatch(c -> c >= '0' && c <= '9')) {
            int port = Integer.parseInt(raw);
            if (port >= 1 && port <= 65535) {
                return port;
            }
        }
        throw new ConfigException(name + " must be a number between 1 and 65535 (got \"" + raw + "\")");
    }

    private static String password(Map<String, String> env) throws ConfigException {
        String password = optional(env, "DB_PASSWORD", null);
        String passwordFile = optional(env, "DB_PASSWORD_FILE", null);
        if (password != null && passwordFile != null) {
            throw new ConfigException("set either DB_PASSWORD or DB_PASSWORD_FILE, not both");
        }
        if (password != null) {
            return password;
        }
        if (passwordFile == null) {
            throw new ConfigException("missing required environment variable DB_PASSWORD (or DB_PASSWORD_FILE)");
        }
        try {
            password = Files.readString(Path.of(passwordFile), StandardCharsets.UTF_8).replaceAll("[\\r\\n]+\\z", "");
        } catch (NoSuchFileException e) {
            throw new ConfigException("cannot read DB_PASSWORD_FILE " + passwordFile + ": no such file or directory");
        } catch (IOException | RuntimeException e) {
            throw new ConfigException("cannot read DB_PASSWORD_FILE " + passwordFile + ": " + e);
        }
        if (password.isEmpty()) {
            throw new ConfigException("DB_PASSWORD_FILE " + passwordFile + " is empty");
        }
        return password;
    }

    private static String sslMode(Map<String, String> env) throws ConfigException {
        String mode = optional(env, "DB_SSLMODE", "disable");
        if (!mode.equals("disable") && !mode.equals("require")) {
            throw new ConfigException("DB_SSLMODE must be one of disable, require (got \"" + mode + "\")");
        }
        return mode;
    }
}
