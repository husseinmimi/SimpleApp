# Todo API - contract

The three implementations in `python/`, `java/` and `go/` are interchangeable: same
endpoints, same JSON, same configuration, same start-up behaviour. They all work on one
table, `todos`, defined in [`db/init.sql`](../db/init.sql).

## Configuration

Everything is configured through environment variables. Nothing is read from a config file.

| Variable           | Required | Default   | Meaning |
|--------------------|----------|-----------|---------|
| `DB_HOST`          | yes      |           | Host name or IP address of the PostgreSQL server |
| `DB_PORT`          | no       | `5432`    | Port of the PostgreSQL server |
| `DB_NAME`          | yes      |           | Database name |
| `DB_USER`          | yes      |           | Database user |
| `DB_PASSWORD`      | yes\*    |           | Password of that user |
| `DB_PASSWORD_FILE` | yes\*    |           | Path of a file that contains the password; trailing line breaks are ignored |
| `DB_SSLMODE`       | no       | `disable` | `disable` or `require` (TLS to the database; the stock `postgres` image has TLS off) |
| `APP_PORT`         | no       | `8080`    | Port the HTTP server listens on, on all interfaces |
| `APP_VERSION`      | no       | `dev`     | Free text, reported by `GET /` - handy to see which build is running |

\* Set exactly one of `DB_PASSWORD` and `DB_PASSWORD_FILE`. Setting both is an error.

An empty value counts as not set.

## Start-up behaviour

On start, a service

1. reads its configuration,
2. connects to the database (it waits at most 5 seconds for the connection),
3. checks that the table `todos` exists,
4. starts listening.

If any of the first three steps fails, the service prints one line that starts with
`fatal:` to stderr and **exits with status 1**. It does not wait and it does not retry.
Typical messages:

```text
fatal: missing required environment variable DB_HOST
fatal: cannot connect to database at db:5432: ... connection refused
fatal: cannot connect to database at db:5432: ... password authentication failed for user "todo"
fatal: table "todos" not found in database "todos" - has db/init.sql been applied?
```

The services never create or change the table themselves.

Once it is running, a service survives a database outage: `GET /healthz` answers 503,
the `/api` endpoints answer 500, and everything recovers when the database is back.

## Run-time behaviour

- Logs go to stdout and stderr, one line per event. Requests to `/healthz` are not logged.
- Nothing is written to disk. The services run as any unprivileged user and on a
  read-only filesystem.
- `SIGTERM` and `SIGINT` stop a service cleanly within about a second.

## Health probe without curl

Each implementation can probe itself. The command requests `GET /healthz` on
`127.0.0.1:$APP_PORT`, exits with status 0 if the answer is 200 and with status 1 otherwise.

| Implementation | Command |
|----------------|---------|
| Python         | `python -m todo_api.healthcheck` (from the directory that contains `todo_api/`) |
| Java           | `java -jar todo-api.jar --healthcheck` |
| Go             | `todo-api --healthcheck` |

## Endpoints

All bodies are JSON (`Content-Type: application/json`, UTF-8).

| Method   | Path              | Success | Purpose |
|----------|-------------------|---------|---------|
| `GET`    | `/`               | 200     | Which implementation and version is answering |
| `GET`    | `/healthz`        | 200     | Health: 200 when the database answers, 503 when it does not |
| `GET`    | `/api/todos`      | 200     | List all todos, ordered by `id` |
| `POST`   | `/api/todos`      | 201     | Create a todo |
| `GET`    | `/api/todos/{id}` | 200     | Read one todo |
| `PUT`    | `/api/todos/{id}` | 200     | Replace title and done flag of a todo |
| `DELETE` | `/api/todos/{id}` | 204     | Delete a todo |

`HEAD` works wherever `GET` does.

### A todo

```json
{
  "id": 4,
  "title": "Buy milk",
  "done": false,
  "created_by": "go",
  "created_at": "2026-11-29T12:11:12.497Z",
  "updated_at": "2026-11-29T12:11:12.497Z"
}
```

`created_by` is the implementation that created the row (`python`, `java` or `go`; the
seed rows say `init.sql`). Timestamps are UTC with millisecond precision.

### Request body for `POST` and `PUT`

```json
{ "title": "Buy milk", "done": false }
```

| Field   | Type    | Rules |
|---------|---------|-------|
| `title` | string  | Required. Leading and trailing whitespace is removed; 1 to 200 characters must remain. |
| `done`  | boolean | Optional, default `false`. `PUT` without `done` therefore sets it back to `false`. |

Unknown fields are ignored. The body may be at most 1 MiB.

### Errors

Every error has the same shape:

```json
{ "error": "title is required and must be a non-empty string" }
```

| Status | When |
|--------|------|
| 400    | The body is not a JSON object, or a field is missing or invalid |
| 404    | Unknown path (`not found`) or no todo with that id (`todo not found`) |
| 405    | The path exists but not for this method; the `Allow` header lists the valid ones |
| 413    | The body is larger than 1 MiB |
| 500    | The database could not be used; the reason is in the service log |
| 503    | Only from `/healthz`: the database does not answer |

### Examples

```console
$ curl -s http://localhost:8080/
{"service":"todo-api","language":"go","version":"dev"}

$ curl -s http://localhost:8080/healthz
{"status":"ok","language":"go","database":"up"}

$ curl -s -X POST -H 'Content-Type: application/json' -d '{"title": "Buy milk"}' http://localhost:8080/api/todos
{"id":4,"title":"Buy milk","done":false,"created_by":"go","created_at":"2026-11-29T12:11:12.497Z","updated_at":"2026-11-29T12:11:12.497Z"}

$ curl -s -X PUT -H 'Content-Type: application/json' -d '{"title": "Buy oat milk", "done": true}' http://localhost:8080/api/todos/4
{"id":4,"title":"Buy oat milk","done":true,"created_by":"go","created_at":"2026-11-29T12:11:12.497Z","updated_at":"2026-11-29T12:13:40.062Z"}

$ curl -s -o /dev/null -w '%{http_code}\n' -X DELETE http://localhost:8080/api/todos/4
204

$ curl -s http://localhost:8080/api/todos/4
{"error":"todo not found"}
```

## Checking a running service

[`scripts/smoke-test.sh`](../scripts/smoke-test.sh) runs a create / read / update / delete
round trip against one or more base URLs and exits with status 0 when every check passed:

```sh
scripts/smoke-test.sh http://localhost:8081 http://localhost:8082 http://localhost:8083
```

With more than one URL it also checks that a todo written through one service can be read
through the others, which only works when they share the same database.
