package com.flashforge.support;

import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.stream.Collectors;

/**
 * An HTTP client that behaves like the browser SPA: it keeps cookies, fetches the CSRF token and sends it with
 * every state-changing request. Close it after the test.
 */
public final class ApiClient implements AutoCloseable {

    private final String baseUrl;
    private final CookieManager cookies = new CookieManager();
    private final HttpClient client;

    public ApiClient(int port) {
        this.baseUrl = "http://localhost:" + port;
        this.client = HttpClient.newBuilder().cookieHandler(cookies).build();
    }

    /** Logs in and fetches the CSRF token for the new session. */
    public ApiClient login(String email, String password) {
        get("/api/v1/auth/csrf");
        HttpResponse<String> response = send("POST", "/api/v1/auth/login",
                "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}");
        if (response.statusCode() != 200) {
            throw new IllegalStateException("Login failed: " + response.statusCode() + " " + response.body());
        }
        get("/api/v1/auth/csrf");
        return this;
    }

    public HttpResponse<String> get(String path) {
        return send("GET", path, null);
    }

    public HttpResponse<String> post(String path, String json) {
        return send("POST", path, json);
    }

    /** As {@link #post}, with extra headers given as name, value, name, value, ... */
    public HttpResponse<String> post(String path, String json, String... headerNamesAndValues) {
        return send("POST", path, json, headerNamesAndValues);
    }

    public HttpResponse<String> patch(String path, String json) {
        return send("PATCH", path, json);
    }

    public HttpResponse<String> put(String path, String json) {
        return send("PUT", path, json);
    }

    /** As {@link #put}, without the CSRF header. */
    public HttpResponse<String> putWithoutCsrf(String path, String json) {
        return execute(builder(path).header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(json)));
    }

    /** As {@link #post}, without the CSRF header. */
    public HttpResponse<String> postWithoutCsrf(String path, String json) {
        return execute(builder(path).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json)));
    }

    private HttpResponse<String> send(String method, String path, String json, String... headerNamesAndValues) {
        HttpRequest.Builder request = builder(path);
        if (headerNamesAndValues.length > 0) {
            request.headers(headerNamesAndValues);
        }
        if (json == null) {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            request.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(json));
        }
        String token = csrfToken();
        if (!method.equals("GET") && token != null) {
            request.header("X-XSRF-TOKEN", token);
        }
        return execute(request);
    }

    private HttpRequest.Builder builder(String path) {
        return HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(Duration.ofSeconds(15));
    }

    private HttpResponse<String> execute(HttpRequest.Builder request) {
        try {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        } catch (java.io.IOException exception) {
            throw new java.io.UncheckedIOException(exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }

    /** The current CSRF token (the {@code XSRF-TOKEN} cookie), or {@code null}. */
    public String csrfToken() {
        return cookies.getCookieStore().getCookies().stream()
                .filter(cookie -> cookie.getName().equals("XSRF-TOKEN") && !cookie.getValue().isEmpty())
                .map(HttpCookie::getValue)
                .findFirst().orElse(null);
    }

    /**
     * The cookies this client holds (session and CSRF) as a {@code Cookie} request header, for tests that send
     * many requests of many logged-in users through one shared {@link HttpClient}.
     */
    public String cookieHeader() {
        return cookies.getCookieStore().getCookies().stream()
                .map(cookie -> cookie.getName() + "=" + cookie.getValue())
                .collect(Collectors.joining("; "));
    }

    @Override
    public void close() {
        client.close();
    }
}
