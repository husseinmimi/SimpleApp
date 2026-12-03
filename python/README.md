# todo-api - Python

A Flask application served by gunicorn. It talks to PostgreSQL through psycopg 3.
What it does and how it is configured is described in [`docs/api.md`](../docs/api.md).

|                 |                                                                    |
|-----------------|--------------------------------------------------------------------|
| Runtime         | Python 3.10 or newer (tested with 3.11, 3.12 and 3.13)             |
| Dependencies    | [`requirements.txt`](requirements.txt), every version pinned       |
| Start command   | `gunicorn --config gunicorn.conf.py`, run from this directory      |
| Listens on      | `0.0.0.0:$APP_PORT` (default 8080)                                 |
| Health probe    | `python -m todo_api.healthcheck`, run from this directory          |

## Files

```text
requirements.txt     dependencies
gunicorn.conf.py     server settings: bind address, workers, logging
todo_api/            the application package
```

## Run it without Docker

```sh
python3 -m venv .venv
.venv/bin/pip install -r requirements.txt
export DB_HOST=localhost DB_NAME=todos DB_USER=todo DB_PASSWORD=change-me
.venv/bin/gunicorn --config gunicorn.conf.py
```

## Good to know

- All dependencies install from ready-made wheels. Neither a C compiler nor the PostgreSQL
  client library is needed: `psycopg[binary]` brings its own copy of `libpq`.
- At run time the service needs a Python interpreter, the installed dependencies,
  `gunicorn.conf.py` and the `todo_api/` directory. Nothing else in this directory is used.
- A virtual environment only works with the interpreter it was created with, at the path
  where it was created.
- `gunicorn` looks for `gunicorn.conf.py` and for the `todo_api` package in the current
  working directory. Without the config file it would listen on `127.0.0.1:8000`.
- The number of worker processes is 2. Set `WEB_CONCURRENCY` to change it.
- On `SIGTERM` gunicorn finishes the requests in flight and exits with status 0.
