package main

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net/http"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"
)

const (
	maxTitleLength  = 200
	maxBodyBytes    = 1024 * 1024
	maxIDDigits     = 18
	asciiWhitespace = " \t\n\r\f\v"
	queryTimeout    = 10 * time.Second
)

// apiError is reported to the client as {"error": message}.
type apiError struct {
	status  int
	message string
}

func (e *apiError) Error() string { return e.message }

var errTodoNotFound = &apiError{http.StatusNotFound, "todo not found"}

type api struct {
	store   *store
	version string
	logger  *log.Logger
}

func (a *api) routes() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("/{$}", a.handleIndex)
	mux.HandleFunc("/healthz", a.handleHealth)
	mux.HandleFunc("/api/todos", a.handleCollection)
	mux.HandleFunc("/api/todos/{id}", a.handleItem)
	mux.HandleFunc("/", func(w http.ResponseWriter, r *http.Request) {
		a.writeError(w, &apiError{http.StatusNotFound, "not found"})
	})
	return a.logRequests(mux)
}

func (a *api) handleIndex(w http.ResponseWriter, r *http.Request) {
	if !allowMethods(a, w, r, http.MethodGet, http.MethodHead) {
		return
	}
	a.writeJSON(w, http.StatusOK, struct {
		Service  string `json:"service"`
		Language string `json:"language"`
		Version  string `json:"version"`
	}{"todo-api", language, a.version})
}

func (a *api) handleHealth(w http.ResponseWriter, r *http.Request) {
	if !allowMethods(a, w, r, http.MethodGet, http.MethodHead) {
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 5*time.Second)
	defer cancel()

	body := struct {
		Status   string `json:"status"`
		Language string `json:"language"`
		Database string `json:"database"`
	}{"ok", language, "up"}
	status := http.StatusOK
	if err := a.store.ping(ctx); err != nil {
		body.Status, body.Database, status = "error", "down", http.StatusServiceUnavailable
	}
	a.writeJSON(w, status, body)
}

func (a *api) handleCollection(w http.ResponseWriter, r *http.Request) {
	ctx, cancel := context.WithTimeout(r.Context(), queryTimeout)
	defer cancel()

	switch r.Method {
	case http.MethodGet, http.MethodHead:
		todos, err := a.store.list(ctx)
		if err != nil {
			a.writeError(w, err)
			return
		}
		a.writeJSON(w, http.StatusOK, todos)

	case http.MethodPost:
		title, done, err := readTodoInput(w, r)
		if err != nil {
			a.writeError(w, err)
			return
		}
		created, err := a.store.create(ctx, title, done, language)
		if err != nil {
			a.writeError(w, err)
			return
		}
		w.Header().Set("Location", fmt.Sprintf("/api/todos/%d", created.ID))
		a.writeJSON(w, http.StatusCreated, created)

	default:
		allowMethods(a, w, r, http.MethodGet, http.MethodHead, http.MethodPost)
	}
}

func (a *api) handleItem(w http.ResponseWriter, r *http.Request) {
	if !allowMethods(a, w, r, http.MethodDelete, http.MethodGet, http.MethodHead, http.MethodPut) {
		return
	}
	id, err := parseID(r.PathValue("id"))
	if err != nil {
		a.writeError(w, err)
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), queryTimeout)
	defer cancel()

	switch r.Method {
	case http.MethodGet, http.MethodHead:
		found, err := a.store.get(ctx, id)
		if err != nil {
			a.writeError(w, err)
			return
		}
		a.writeJSON(w, http.StatusOK, found)

	case http.MethodPut:
		title, done, err := readTodoInput(w, r)
		if err != nil {
			a.writeError(w, err)
			return
		}
		updated, err := a.store.update(ctx, id, title, done)
		if err != nil {
			a.writeError(w, err)
			return
		}
		a.writeJSON(w, http.StatusOK, updated)

	case http.MethodDelete:
		if err := a.store.delete(ctx, id); err != nil {
			a.writeError(w, err)
			return
		}
		w.WriteHeader(http.StatusNoContent)
	}
}

// allowMethods answers 405 and returns false unless the request method is listed.
func allowMethods(a *api, w http.ResponseWriter, r *http.Request, methods ...string) bool {
	for _, method := range methods {
		if r.Method == method {
			return true
		}
	}
	w.Header().Set("Allow", strings.Join(methods, ", "))
	a.writeError(w, &apiError{http.StatusMethodNotAllowed, "method not allowed"})
	return false
}

func parseID(raw string) (int64, error) {
	if raw == "" || len(raw) > maxIDDigits || strings.Trim(raw, "0123456789") != "" {
		return 0, errTodoNotFound
	}
	id, err := strconv.ParseInt(raw, 10, 64)
	if err != nil {
		return 0, errTodoNotFound
	}
	return id, nil
}

// readTodoInput parses and validates the JSON body of a create or update request.
func readTodoInput(w http.ResponseWriter, r *http.Request) (title string, done bool, err error) {
	body, err := io.ReadAll(http.MaxBytesReader(w, r.Body, maxBodyBytes))
	if err != nil {
		var tooLarge *http.MaxBytesError
		if errors.As(err, &tooLarge) {
			return "", false, &apiError{http.StatusRequestEntityTooLarge, "request body too large"}
		}
		return "", false, &apiError{http.StatusBadRequest, "request body must be a JSON object"}
	}

	var fields map[string]json.RawMessage
	if err := json.Unmarshal(body, &fields); err != nil || fields == nil {
		return "", false, &apiError{http.StatusBadRequest, "request body must be a JSON object"}
	}

	// A JSON null or a non-string leaves title empty, which is rejected just like "".
	_ = json.Unmarshal(fields["title"], &title)
	title = strings.Trim(title, asciiWhitespace)
	switch {
	case title == "":
		return "", false, &apiError{http.StatusBadRequest, "title is required and must be a non-empty string"}
	case strings.ContainsRune(title, 0):
		return "", false, &apiError{http.StatusBadRequest, "title must not contain NUL characters"}
	case utf8.RuneCountInString(title) > maxTitleLength:
		return "", false, &apiError{http.StatusBadRequest,
			fmt.Sprintf("title must be at most %d characters", maxTitleLength)}
	}

	if raw, present := fields["done"]; present {
		if bytes.Equal(raw, []byte("null")) || json.Unmarshal(raw, &done) != nil {
			return "", false, &apiError{http.StatusBadRequest, "done must be a boolean"}
		}
	}
	return title, done, nil
}

func (a *api) writeJSON(w http.ResponseWriter, status int, value any) {
	var buffer bytes.Buffer
	encoder := json.NewEncoder(&buffer)
	encoder.SetEscapeHTML(false) // plain UTF-8 output, no < style escapes
	if err := encoder.Encode(value); err != nil {
		a.logger.Printf("ERROR cannot encode response: %v", err)
		http.Error(w, `{"error":"internal server error"}`, http.StatusInternalServerError)
		return
	}
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	_, _ = w.Write(buffer.Bytes())
}

// writeError maps an error to a response: apiError as is, anything else
// (in practice a database failure) to a logged 500.
func (a *api) writeError(w http.ResponseWriter, err error) {
	var apiErr *apiError
	switch {
	case errors.As(err, &apiErr):
	case errors.Is(err, errNotFound):
		apiErr = errTodoNotFound
	default:
		a.logger.Printf("ERROR database error: %s", firstLine(err))
		apiErr = &apiError{http.StatusInternalServerError, "internal server error"}
	}
	a.writeJSON(w, apiErr.status, struct {
		Error string `json:"error"`
	}{apiErr.message})
}

type statusRecorder struct {
	http.ResponseWriter
	status int
}

func (r *statusRecorder) WriteHeader(status int) {
	r.status = status
	r.ResponseWriter.WriteHeader(status)
}

// logRequests writes one line per request; health probes are left out.
func (a *api) logRequests(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		started := time.Now()
		recorder := &statusRecorder{ResponseWriter: w, status: http.StatusOK}
		next.ServeHTTP(recorder, r)
		if r.URL.Path != "/healthz" {
			elapsedMs := float64(time.Since(started).Microseconds()) / 1000
			a.logger.Printf("INFO %s %s %d %.1fms", r.Method, r.URL.Path, recorder.status, elapsedMs)
		}
	})
}
