package main

import (
	"errors"
	"fmt"
	"os"
	"strconv"
	"strings"
)

// config holds the settings read from environment variables (see docs/api.md).
type config struct {
	AppPort    int
	AppVersion string
	DBHost     string
	DBPort     int
	DBName     string
	DBUser     string
	DBPassword string
	DBSSLMode  string
}

func loadConfig(getenv func(string) string) (config, error) {
	var (
		cfg config
		err error
	)
	if cfg.AppPort, err = portFromEnv(getenv, "APP_PORT", 8080); err != nil {
		return cfg, err
	}
	cfg.AppVersion = getenv("APP_VERSION")
	if cfg.AppVersion == "" {
		cfg.AppVersion = "dev"
	}
	if cfg.DBHost, err = requiredFromEnv(getenv, "DB_HOST"); err != nil {
		return cfg, err
	}
	if cfg.DBPort, err = portFromEnv(getenv, "DB_PORT", 5432); err != nil {
		return cfg, err
	}
	if cfg.DBName, err = requiredFromEnv(getenv, "DB_NAME"); err != nil {
		return cfg, err
	}
	if cfg.DBUser, err = requiredFromEnv(getenv, "DB_USER"); err != nil {
		return cfg, err
	}
	if cfg.DBPassword, err = passwordFromEnv(getenv); err != nil {
		return cfg, err
	}
	cfg.DBSSLMode = getenv("DB_SSLMODE")
	switch cfg.DBSSLMode {
	case "":
		cfg.DBSSLMode = "disable"
	case "disable", "require":
	default:
		return cfg, fmt.Errorf("DB_SSLMODE must be one of disable, require (got %q)", cfg.DBSSLMode)
	}
	return cfg, nil
}

func requiredFromEnv(getenv func(string) string, name string) (string, error) {
	value := getenv(name)
	if value == "" {
		return "", fmt.Errorf("missing required environment variable %s", name)
	}
	return value, nil
}

func portFromEnv(getenv func(string) string, name string, fallback int) (int, error) {
	raw := getenv(name)
	if raw == "" {
		return fallback, nil
	}
	port, err := strconv.ParseUint(raw, 10, 16)
	if err != nil || port == 0 {
		return 0, fmt.Errorf("%s must be a number between 1 and 65535 (got %q)", name, raw)
	}
	return int(port), nil
}

func passwordFromEnv(getenv func(string) string) (string, error) {
	password, passwordFile := getenv("DB_PASSWORD"), getenv("DB_PASSWORD_FILE")
	switch {
	case password != "" && passwordFile != "":
		return "", errors.New("set either DB_PASSWORD or DB_PASSWORD_FILE, not both")
	case password != "":
		return password, nil
	case passwordFile == "":
		return "", errors.New("missing required environment variable DB_PASSWORD (or DB_PASSWORD_FILE)")
	}
	content, err := os.ReadFile(passwordFile)
	if err != nil {
		var pathErr *os.PathError
		if errors.As(err, &pathErr) {
			err = pathErr.Err
		}
		return "", fmt.Errorf("cannot read DB_PASSWORD_FILE %s: %v", passwordFile, err)
	}
	password = strings.TrimRight(string(content), "\r\n")
	if password == "" {
		return "", fmt.Errorf("DB_PASSWORD_FILE %s is empty", passwordFile)
	}
	return password, nil
}
