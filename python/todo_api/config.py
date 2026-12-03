"""Configuration, read once from environment variables (see docs/api.md)."""

from __future__ import annotations

import os
from collections.abc import Mapping
from dataclasses import dataclass

SSL_MODES = ("disable", "require")


class ConfigError(Exception):
    """The environment does not describe a usable configuration."""


@dataclass(frozen=True)
class Config:
    app_port: int
    app_version: str
    db_host: str
    db_port: int
    db_name: str
    db_user: str
    db_password: str
    db_sslmode: str

    @classmethod
    def from_env(cls, env: Mapping[str, str] = os.environ) -> Config:
        return cls(
            app_port=_port(env, "APP_PORT", 8080),
            app_version=env.get("APP_VERSION") or "dev",
            db_host=_required(env, "DB_HOST"),
            db_port=_port(env, "DB_PORT", 5432),
            db_name=_required(env, "DB_NAME"),
            db_user=_required(env, "DB_USER"),
            db_password=_password(env),
            db_sslmode=_sslmode(env),
        )


def _required(env: Mapping[str, str], name: str) -> str:
    value = env.get(name)
    if not value:
        raise ConfigError(f"missing required environment variable {name}")
    return value


def _port(env: Mapping[str, str], name: str, default: int) -> int:
    raw = env.get(name)
    if not raw:
        return default
    if raw.isascii() and raw.isdigit() and 1 <= int(raw) <= 65535:
        return int(raw)
    raise ConfigError(f'{name} must be a number between 1 and 65535 (got "{raw}")')


def _password(env: Mapping[str, str]) -> str:
    password = env.get("DB_PASSWORD")
    password_file = env.get("DB_PASSWORD_FILE")
    if password and password_file:
        raise ConfigError("set either DB_PASSWORD or DB_PASSWORD_FILE, not both")
    if password:
        return password
    if not password_file:
        raise ConfigError("missing required environment variable DB_PASSWORD (or DB_PASSWORD_FILE)")
    try:
        with open(password_file, encoding="utf-8") as handle:
            password = handle.read().rstrip("\r\n")
    except OSError as exc:
        raise ConfigError(f"cannot read DB_PASSWORD_FILE {password_file}: {exc.strerror}") from exc
    if not password:
        raise ConfigError(f"DB_PASSWORD_FILE {password_file} is empty")
    return password


def _sslmode(env: Mapping[str, str]) -> str:
    mode = env.get("DB_SSLMODE") or "disable"
    if mode not in SSL_MODES:
        raise ConfigError(f'DB_SSLMODE must be one of {", ".join(SSL_MODES)} (got "{mode}")')
    return mode
