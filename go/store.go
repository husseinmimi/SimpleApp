package main

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"strings"
	"time"

	"github.com/lib/pq"
)

const todoColumns = "id, title, done, created_by, created_at, updated_at"

// errNotFound is returned when no todo has the requested id.
var errNotFound = errors.New("todo not found")

// timestamp is rendered as RFC 3339 in UTC with millisecond precision,
// for example 2026-01-31T09:15:02.417Z.
type timestamp time.Time

func (t timestamp) MarshalJSON() ([]byte, error) {
	return []byte(`"` + time.Time(t).UTC().Format("2006-01-02T15:04:05.000Z") + `"`), nil
}

type todo struct {
	ID        int64     `json:"id"`
	Title     string    `json:"title"`
	Done      bool      `json:"done"`
	CreatedBy string    `json:"created_by"`
	CreatedAt timestamp `json:"created_at"`
	UpdatedAt timestamp `json:"updated_at"`
}

// store is the data access layer for the todos table.
type store struct {
	db *sql.DB
}

func openStore(cfg config) (*store, error) {
	connector, err := pq.NewConnectorConfig(pq.Config{
		Host:            cfg.DBHost,
		Port:            uint16(cfg.DBPort),
		Database:        cfg.DBName,
		User:            cfg.DBUser,
		Password:        cfg.DBPassword,
		SSLMode:         pq.SSLMode(cfg.DBSSLMode),
		ConnectTimeout:  5 * time.Second,
		ApplicationName: "todo-api-go",
	})
	if err != nil {
		return nil, err
	}
	db := sql.OpenDB(connector) // a connection pool; nothing is connected yet
	db.SetMaxOpenConns(10)
	db.SetMaxIdleConns(2)
	db.SetConnMaxIdleTime(5 * time.Minute)
	return &store{db: db}, nil
}

func (s *store) close() error { return s.db.Close() }

// hasSchema reports whether the todos table exists. It returns an error when
// the database cannot be reached.
func (s *store) hasSchema(ctx context.Context) (bool, error) {
	var present bool
	err := s.db.QueryRowContext(ctx, "SELECT to_regclass('todos') IS NOT NULL").Scan(&present)
	return present, err
}

func (s *store) ping(ctx context.Context) error { return s.db.PingContext(ctx) }

func (s *store) list(ctx context.Context) ([]todo, error) {
	rows, err := s.db.QueryContext(ctx, "SELECT "+todoColumns+" FROM todos ORDER BY id")
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	todos := make([]todo, 0)
	for rows.Next() {
		t, err := scanTodo(rows)
		if err != nil {
			return nil, err
		}
		todos = append(todos, t)
	}
	return todos, rows.Err()
}

func (s *store) get(ctx context.Context, id int64) (todo, error) {
	return scanTodo(s.db.QueryRowContext(ctx, "SELECT "+todoColumns+" FROM todos WHERE id = $1", id))
}

func (s *store) create(ctx context.Context, title string, done bool, createdBy string) (todo, error) {
	return scanTodo(s.db.QueryRowContext(ctx,
		"INSERT INTO todos (title, done, created_by) VALUES ($1, $2, $3) RETURNING "+todoColumns,
		title, done, createdBy))
}

func (s *store) update(ctx context.Context, id int64, title string, done bool) (todo, error) {
	return scanTodo(s.db.QueryRowContext(ctx,
		"UPDATE todos SET title = $1, done = $2, updated_at = now() WHERE id = $3 RETURNING "+todoColumns,
		title, done, id))
}

func (s *store) delete(ctx context.Context, id int64) error {
	result, err := s.db.ExecContext(ctx, "DELETE FROM todos WHERE id = $1", id)
	if err != nil {
		return err
	}
	if affected, err := result.RowsAffected(); err != nil {
		return err
	} else if affected == 0 {
		return errNotFound
	}
	return nil
}

// scanTodo reads one row; *sql.Row and *sql.Rows both satisfy the parameter.
func scanTodo(row interface{ Scan(dest ...any) error }) (todo, error) {
	var (
		t                    todo
		createdAt, updatedAt time.Time
	)
	err := row.Scan(&t.ID, &t.Title, &t.Done, &t.CreatedBy, &createdAt, &updatedAt)
	if errors.Is(err, sql.ErrNoRows) {
		return todo{}, errNotFound
	}
	t.CreatedAt, t.UpdatedAt = timestamp(createdAt), timestamp(updatedAt)
	return t, err
}

// firstLine shortens multi-line driver errors for one-line log messages.
func firstLine(err error) string {
	line, _, _ := strings.Cut(strings.TrimSpace(err.Error()), "\n")
	return line
}

func checkDatabase(ctx context.Context, s *store, cfg config) error {
	target := fmt.Sprintf("%s:%d", cfg.DBHost, cfg.DBPort)
	present, err := s.hasSchema(ctx)
	if err != nil {
		return fmt.Errorf("cannot connect to database at %s: %s", target, firstLine(err))
	}
	if !present {
		return fmt.Errorf("table \"todos\" not found in database %q - has db/init.sql been applied?", cfg.DBName)
	}
	return nil
}
