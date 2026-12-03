"""Flask application factory and HTTP routes."""

from __future__ import annotations

import json
import logging
import sys
import time
from datetime import datetime, timezone

import psycopg
from flask import Flask, Response, g, jsonify, request
from werkzeug.exceptions import HTTPException

from . import LANGUAGE
from .config import Config, ConfigError
from .db import Database, Row

MAX_TITLE_LENGTH = 200
MAX_BODY_BYTES = 1024 * 1024
MAX_ID_DIGITS = 18
ASCII_WHITESPACE = " \t\n\r\f\v"

log = logging.getLogger("todo_api")


class StartupError(Exception):
    """The service cannot start: bad configuration, unreachable database or missing schema."""


class ApiError(Exception):
    """An error that is reported to the client as ``{"error": message}``."""

    def __init__(self, status: int, message: str) -> None:
        super().__init__(message)
        self.status = status
        self.message = message


def create_app(config: Config | None = None) -> Flask:
    _configure_logging()
    if config is None:
        try:
            config = Config.from_env()
        except ConfigError as exc:
            raise StartupError(str(exc)) from exc

    database = Database(config)
    _check_database(database, config)

    app = Flask(__name__)
    app.json.sort_keys = False  # keep the field order of the API contract
    app.json.ensure_ascii = False  # send UTF-8 as is instead of \uXXXX escapes
    app.config["MAX_CONTENT_LENGTH"] = MAX_BODY_BYTES
    app.config["PROVIDE_AUTOMATIC_OPTIONS"] = False  # OPTIONS is answered with 405 like any other unsupported method

    @app.get("/")
    def index() -> Response:
        return jsonify(service="todo-api", language=LANGUAGE, version=config.app_version)

    @app.get("/healthz")
    def healthz() -> tuple[Response, int]:
        up = database.ping()
        body = {"status": "ok" if up else "error", "language": LANGUAGE, "database": "up" if up else "down"}
        return jsonify(body), 200 if up else 503

    @app.get("/api/todos")
    def list_todos() -> Response:
        return jsonify([_to_json(row) for row in database.list_todos()])

    @app.post("/api/todos")
    def create_todo() -> Response:
        title, done = _read_todo_input()
        row = database.create_todo(title, done, LANGUAGE)
        response = jsonify(_to_json(row))
        response.status_code = 201
        response.headers["Location"] = f"/api/todos/{row['id']}"
        return response

    @app.get("/api/todos/<raw_id>")
    def get_todo(raw_id: str) -> Response:
        row = database.get_todo(_parse_id(raw_id))
        if row is None:
            raise ApiError(404, "todo not found")
        return jsonify(_to_json(row))

    @app.put("/api/todos/<raw_id>")
    def update_todo(raw_id: str) -> Response:
        todo_id = _parse_id(raw_id)
        title, done = _read_todo_input()
        row = database.update_todo(todo_id, title, done)
        if row is None:
            raise ApiError(404, "todo not found")
        return jsonify(_to_json(row))

    @app.delete("/api/todos/<raw_id>")
    def delete_todo(raw_id: str) -> Response:
        if not database.delete_todo(_parse_id(raw_id)):
            raise ApiError(404, "todo not found")
        response = Response(status=204)
        del response.headers["Content-Type"]  # there is no body to describe
        return response

    @app.errorhandler(ApiError)
    def handle_api_error(exc: ApiError) -> tuple[Response, int]:
        return jsonify(error=exc.message), exc.status

    @app.errorhandler(HTTPException)
    def handle_http_error(exc: HTTPException) -> Response:
        messages = {404: "not found", 405: "method not allowed", 413: "request body too large"}
        status = exc.code or 500
        response = jsonify(error=messages.get(status, exc.name.lower()))
        response.status_code = status
        allowed = getattr(exc, "valid_methods", None)
        if allowed:
            response.headers["Allow"] = ", ".join(sorted(allowed))
        return response

    @app.errorhandler(psycopg.Error)
    def handle_database_error(exc: psycopg.Error) -> tuple[Response, int]:
        log.error("database error: %s", _first_line(exc))
        return jsonify(error="internal server error"), 500

    @app.errorhandler(Exception)
    def handle_unexpected_error(exc: Exception) -> tuple[Response, int]:
        log.exception("unhandled error")
        return jsonify(error="internal server error"), 500

    @app.before_request
    def start_timer() -> None:
        g.started = time.perf_counter()

    @app.after_request
    def log_request(response: Response) -> Response:
        if request.path != "/healthz":  # keep health probes out of the log
            elapsed_ms = (time.perf_counter() - g.get("started", time.perf_counter())) * 1000
            log.info("%s %s %d %.1fms", request.method, request.path, response.status_code, elapsed_ms)
        return response

    log.info(
        "todo-api (%s) version %s ready, database %s:%d/%s",
        LANGUAGE,
        config.app_version,
        config.db_host,
        config.db_port,
        config.db_name,
    )
    return app


def _configure_logging() -> None:
    """Log to stdout, one line per event, timestamps in UTC."""
    formatter = logging.Formatter("%(asctime)s %(levelname)s %(message)s", "%Y-%m-%dT%H:%M:%SZ")
    formatter.converter = time.gmtime
    handler = logging.StreamHandler(sys.stdout)
    handler.setFormatter(formatter)
    log.handlers[:] = [handler]
    log.setLevel(logging.INFO)
    log.propagate = False


def _check_database(database: Database, config: Config) -> None:
    """Fail fast: the service refuses to start without a reachable database and its schema."""
    target = f"{config.db_host}:{config.db_port}"
    try:
        has_schema = database.has_schema()
    except psycopg.Error as exc:
        raise StartupError(f"cannot connect to database at {target}: {_first_line(exc)}") from exc
    if not has_schema:
        raise StartupError(f'table "todos" not found in database "{config.db_name}" - has db/init.sql been applied?')


def _first_line(exc: Exception) -> str:
    lines = str(exc).strip().splitlines()
    return lines[0] if lines else type(exc).__name__


def _parse_id(raw: str) -> int:
    if not (raw.isascii() and raw.isdigit() and len(raw) <= MAX_ID_DIGITS):
        raise ApiError(404, "todo not found")
    return int(raw)


def _read_todo_input() -> tuple[str, bool]:
    try:
        payload = json.loads(request.get_data().decode("utf-8", "replace"), parse_constant=_reject_constant)
    except (ValueError, RecursionError):  # not JSON, or nested absurdly deep
        payload = None
    if not isinstance(payload, dict):
        raise ApiError(400, "request body must be a JSON object")

    title = payload.get("title")
    if isinstance(title, str):
        title = title.strip(ASCII_WHITESPACE)
    if not isinstance(title, str) or not title:
        raise ApiError(400, "title is required and must be a non-empty string")
    # A JSON string may carry an unpaired surrogate, which PostgreSQL cannot store: make it U+FFFD.
    title = title.encode("utf-16-le", "surrogatepass").decode("utf-16-le", "replace")
    if "\x00" in title:
        raise ApiError(400, "title must not contain NUL characters")
    if len(title) > MAX_TITLE_LENGTH:
        raise ApiError(400, f"title must be at most {MAX_TITLE_LENGTH} characters")

    done = payload.get("done", False)
    if not isinstance(done, bool):
        raise ApiError(400, "done must be a boolean")
    return title, done


def _reject_constant(name: str) -> None:
    """NaN and Infinity are not JSON, although Python's json module accepts them by default."""
    raise ValueError(f"{name} is not valid JSON")


def _to_json(row: Row) -> dict[str, object]:
    return {
        "id": row["id"],
        "title": row["title"],
        "done": row["done"],
        "created_by": row["created_by"],
        "created_at": _timestamp(row["created_at"]),
        "updated_at": _timestamp(row["updated_at"]),
    }


def _timestamp(value: datetime) -> str:
    """RFC 3339 in UTC with millisecond precision, e.g. 2026-01-31T09:15:02.417Z."""
    return value.astimezone(timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z")
