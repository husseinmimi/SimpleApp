# todo-api - Go

A Go program built on the standard library (`net/http`, `database/sql`) and one
dependency, the PostgreSQL driver `github.com/lib/pq`. What it does and how it is
configured is described in [`docs/api.md`](../docs/api.md).

|                 |                                                                    |
|-----------------|--------------------------------------------------------------------|
| Build needs     | Go 1.22 or newer (tested with 1.24)                                |
| Build command   | `go build -o todo-api .`                                           |
| Runtime         | none: the result is a single executable                            |
| Start command   | `./todo-api`                                                       |
| Listens on      | `0.0.0.0:$APP_PORT` (default 8080)                                 |
| Health probe    | `./todo-api --healthcheck`                                         |

## Files

```text
go.mod, go.sum       module definition and the checksums of its dependency
*.go                 the application sources (package main)
```

## Build and run it without Docker

```sh
go build -o todo-api .
export DB_HOST=localhost DB_NAME=todos DB_USER=todo DB_PASSWORD=change-me
./todo-api
```

## Good to know

- `go mod download` fetches the dependency into Go's module cache (`go env GOMODCACHE`).
  What gets downloaded depends on `go.mod` and `go.sum` only, not on the sources.
  Compiled packages are kept in the build cache (`go env GOCACHE`).
- The program contains no C code. When a C compiler is installed, `go build` still links
  the executable dynamically against the C library of the build machine, and such an
  executable needs a C library at least that new wherever it runs. With `CGO_ENABLED=0`
  in the environment, `go build` produces a statically linked executable that depends on
  nothing.
- The executable is the only file the service needs at run time.
- On `SIGTERM` the service finishes the requests in flight, logs `shutting down` and exits
  with status 0.
