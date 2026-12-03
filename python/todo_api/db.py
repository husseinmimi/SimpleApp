"""Data access for the ``todos`` table (psycopg 3).

Every call opens a short-lived connection. That is plenty for a lab-sized
service and keeps the code free of pool and fork handling.
"""

from __future__ import annotations

from typing import Any

import psycopg
from psycopg.conninfo import make_conninfo
from psycopg.rows import dict_row

from .config import Config

Row = dict[str, Any]

_COLUMNS = "id, title, done, created_by, created_at, updated_at"


class Database:
    def __init__(self, config: Config) -> None:
        self._conninfo = make_conninfo(
            host=config.db_host,
            port=config.db_port,
            dbname=config.db_name,
            user=config.db_user,
            password=config.db_password,
            sslmode=config.db_sslmode,
            connect_timeout=5,
            application_name="todo-api-python",
        )

    def _connect(self) -> psycopg.Connection[Row]:
        return psycopg.connect(self._conninfo, autocommit=True, row_factory=dict_row)

    def has_schema(self) -> bool:
        """True when the ``todos`` table exists. Raises psycopg.Error if the database is unreachable."""
        with self._connect() as conn:
            row = conn.execute("SELECT to_regclass('todos') IS NOT NULL AS present").fetchone()
        return bool(row and row["present"])

    def ping(self) -> bool:
        try:
            with self._connect() as conn:
                conn.execute("SELECT 1")
        except psycopg.Error:
            return False
        return True

    def list_todos(self) -> list[Row]:
        with self._connect() as conn:
            return conn.execute(f"SELECT {_COLUMNS} FROM todos ORDER BY id").fetchall()

    def get_todo(self, todo_id: int) -> Row | None:
        with self._connect() as conn:
            return conn.execute(f"SELECT {_COLUMNS} FROM todos WHERE id = %s", (todo_id,)).fetchone()

    def create_todo(self, title: str, done: bool, created_by: str) -> Row:
        with self._connect() as conn:
            row = conn.execute(
                f"INSERT INTO todos (title, done, created_by) VALUES (%s, %s, %s) RETURNING {_COLUMNS}",
                (title, done, created_by),
            ).fetchone()
        assert row is not None  # INSERT ... RETURNING always yields the new row
        return row

    def update_todo(self, todo_id: int, title: str, done: bool) -> Row | None:
        with self._connect() as conn:
            return conn.execute(
                f"UPDATE todos SET title = %s, done = %s, updated_at = now() WHERE id = %s RETURNING {_COLUMNS}",
                (title, done, todo_id),
            ).fetchone()

    def delete_todo(self, todo_id: int) -> bool:
        with self._connect() as conn:
            return conn.execute("DELETE FROM todos WHERE id = %s", (todo_id,)).rowcount == 1
