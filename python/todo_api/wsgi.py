"""WSGI entry point, used by gunicorn as ``todo_api.wsgi:app``."""

import sys

from .app import StartupError, create_app

try:
    app = create_app()
except StartupError as exc:
    print(f"fatal: {exc}", file=sys.stderr, flush=True)
    raise SystemExit(1) from None
