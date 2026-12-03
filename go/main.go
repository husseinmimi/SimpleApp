// Todo API - Go implementation (net/http + database/sql + lib/pq).
package main

import (
	"context"
	"errors"
	"flag"
	"fmt"
	"log"
	"net/http"
	"os"
	"os/signal"
	"strconv"
	"syscall"
	"time"
)

const language = "go"

func main() {
	healthcheck := flag.Bool("healthcheck", false,
		"probe GET /healthz of the server running on this machine, exit 0 if healthy and 1 if not")
	flag.Parse()
	if *healthcheck {
		os.Exit(runHealthcheck(os.Getenv))
	}

	if err := run(); err != nil {
		fmt.Fprintf(os.Stderr, "fatal: %v\n", err)
		os.Exit(1)
	}
}

func run() error {
	logger := log.New(utcWriter{}, "", 0)

	cfg, err := loadConfig(os.Getenv)
	if err != nil {
		return err
	}
	todos, err := openStore(cfg)
	if err != nil {
		return err
	}
	defer todos.close()

	// Fail fast: refuse to start without a reachable database and its schema.
	startupCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	err = checkDatabase(startupCtx, todos, cfg)
	cancel()
	if err != nil {
		return err
	}

	server := &http.Server{
		Addr:              ":" + strconv.Itoa(cfg.AppPort), // every interface, not just 127.0.0.1
		Handler:           (&api{store: todos, version: cfg.AppVersion, logger: logger}).routes(),
		ReadHeaderTimeout: 5 * time.Second,
		ReadTimeout:       15 * time.Second,
		WriteTimeout:      30 * time.Second,
		IdleTimeout:       60 * time.Second,
	}

	// SIGTERM is what "docker stop" sends; Ctrl+C sends SIGINT.
	signals, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	serverFailed := make(chan error, 1)
	go func() { serverFailed <- server.ListenAndServe() }()
	logger.Printf("INFO todo-api (%s) version %s ready on port %d, database %s:%d/%s",
		language, cfg.AppVersion, cfg.AppPort, cfg.DBHost, cfg.DBPort, cfg.DBName)

	select {
	case err := <-serverFailed:
		return fmt.Errorf("http server: %w", err)
	case <-signals.Done():
	}

	logger.Printf("INFO shutting down")
	shutdownCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	if err := server.Shutdown(shutdownCtx); err != nil && !errors.Is(err, http.ErrServerClosed) {
		return fmt.Errorf("shutdown: %w", err)
	}
	return nil
}

// utcWriter prefixes every log line with a UTC timestamp and writes it to stdout.
type utcWriter struct{}

func (utcWriter) Write(line []byte) (int, error) {
	_, err := fmt.Fprintf(os.Stdout, "%s %s", time.Now().UTC().Format("2006-01-02T15:04:05Z"), line)
	return len(line), err
}

// runHealthcheck implements "todo-api --healthcheck", so that container health
// checks work in images that ship neither curl nor wget.
func runHealthcheck(getenv func(string) string) int {
	port := getenv("APP_PORT")
	if port == "" {
		port = "8080"
	}
	url := "http://127.0.0.1:" + port + "/healthz"
	client := &http.Client{
		Timeout:   3 * time.Second,
		Transport: &http.Transport{Proxy: nil}, // never go through a proxy
	}
	response, err := client.Get(url)
	if err != nil {
		fmt.Fprintf(os.Stderr, "unhealthy: %v\n", err)
		return 1
	}
	defer response.Body.Close()
	if response.StatusCode != http.StatusOK {
		fmt.Fprintf(os.Stderr, "unhealthy: %s answered %d\n", url, response.StatusCode)
		return 1
	}
	return 0
}
