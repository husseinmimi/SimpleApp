package com.example.todo;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.sql.SQLException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Todo API - Java implementation (JDK HTTP server + JDBC). */
public final class Main {

    static final String LANGUAGE = "java";

    /** The service cannot start: bad configuration, unreachable database or missing schema. */
    private static final class StartupException extends Exception {
        private static final long serialVersionUID = 1L;

        StartupException(String message) {
            super(message);
        }
    }

    private Main() {}

    public static void main(String[] args) {
        if (args.length == 1 && (args[0].equals("--healthcheck") || args[0].equals("-healthcheck"))) {
            System.exit(HealthCheck.run(System.getenv()));
        }
        if (args.length > 0) {
            System.err.println("usage: java -jar todo-api.jar [--healthcheck]");
            System.exit(2);
        }
        try {
            start();
        } catch (StartupException e) {
            System.err.println("fatal: " + e.getMessage());
            System.exit(1);
        }
    }

    private static void start() throws StartupException {
        Config config;
        try {
            config = Config.fromEnv(System.getenv());
        } catch (Config.ConfigException e) {
            throw new StartupException(e.getMessage());
        }

        // Fail fast: refuse to start without a reachable database and its schema.
        TodoStore store = new TodoStore(config);
        boolean hasSchema;
        try {
            hasSchema = store.hasSchema();
        } catch (SQLException e) {
            throw new StartupException("cannot connect to database at " + config.dbHost() + ":" + config.dbPort()
                    + ": " + Log.firstLine(e));
        }
        if (!hasSchema) {
            throw new StartupException("table \"todos\" not found in database \"" + config.dbName()
                    + "\" - has db/init.sql been applied?");
        }

        HttpServer server;
        try {
            // No host name: listen on every interface, not just 127.0.0.1.
            server = HttpServer.create(new InetSocketAddress(config.appPort()), 0);
        } catch (IOException e) {
            throw new StartupException("http server: cannot listen on port " + config.appPort() + ": " + e.getMessage());
        }
        ExecutorService workers = Executors.newFixedThreadPool(8);
        server.setExecutor(workers);
        server.createContext("/", new TodoApi(store, config.appVersion()));

        // SIGTERM is what "docker stop" sends; the JVM then runs this hook before it exits.
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            Log.info("shutting down");
            server.stop(2); // seconds to let requests in flight finish
            workers.shutdown();
        }, "shutdown"));

        server.start();
        Log.info("todo-api (" + LANGUAGE + ") version " + config.appVersion() + " ready on port " + config.appPort()
                + ", database " + config.dbHost() + ":" + config.dbPort() + "/" + config.dbName());
    }
}
