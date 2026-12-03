package com.example.todo;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URI;
import java.util.Map;

/**
 * Health probe for the running service: {@code java -jar todo-api.jar --healthcheck}.
 *
 * <p>Requests GET /healthz on 127.0.0.1:$APP_PORT and reports 0 when the answer is 200, otherwise
 * 1, so that container health checks work in images that ship neither curl nor wget.
 */
final class HealthCheck {

    private HealthCheck() {}

    static int run(Map<String, String> env) {
        String port = env.get("APP_PORT");
        String url = "http://127.0.0.1:" + (port == null || port.isEmpty() ? "8080" : port) + "/healthz";
        try {
            HttpURLConnection connection =
                    (HttpURLConnection) URI.create(url).toURL().openConnection(Proxy.NO_PROXY); // never use a proxy
            connection.setConnectTimeout(3000);
            connection.setReadTimeout(3000);
            int status = connection.getResponseCode();
            connection.disconnect();
            if (status == 200) {
                return 0;
            }
            System.err.println("unhealthy: " + url + " answered " + status);
        } catch (IOException | RuntimeException e) {
            System.err.println("unhealthy: " + url + ": " + e);
        }
        return 1;
    }
}
