package com.flashforge.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.session.jdbc.JdbcIndexedSessionRepository;

import com.flashforge.support.PostgresIntegrationTest;

/** SEC-003: login, logout, {@code /auth/me} and session fixation (A-06, A-07, A-09), like a browser would. */
@ExtendWith(OutputCaptureExtension.class)
class AuthenticationIT extends PostgresIntegrationTest {

    private static final String PASSWORD = "correct-horse-battery";

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcIndexedSessionRepository sessionRepository;

    private final CookieManager cookies = new CookieManager();
    private HttpClient client;
    private UUID userId;

    @BeforeEach
    void createCustomer() {
        client = HttpClient.newBuilder().cookieHandler(cookies).build();
        userId = insertUser("customer@example.test", true);
    }

    @AfterEach
    void closeClient() {
        client.close();
    }

    @Test
    void a09LoginMeAndLogout(CapturedOutput output) throws Exception {
        assertThat(send(get("/api/v1/auth/csrf")).statusCode()).isEqualTo(204);

        HttpResponse<String> login = login("Customer@Example.TEST", PASSWORD);

        assertThat(login.statusCode()).isEqualTo(200);
        assertThat(login.body()).contains("\"id\":\"" + userId + "\"", "\"email\":\"customer@example.test\"",
                "\"displayName\":\"Test user\"", "\"role\":\"CUSTOMER\"").doesNotContain("password", "bcrypt");
        assertThat(send(get("/api/v1/auth/me")).body()).contains(userId.toString());
        assertThat(jdbcClient.sql("SELECT principal_name FROM spring_session").query(String.class).single())
                .isEqualTo(userId.toString());

        String sessionBeforeLogout = cookie("SESSION");
        // Login dropped the old CSRF token, so a browser asks for a new one before the next POST.
        send(get("/api/v1/auth/csrf"));
        assertThat(send(post("/api/v1/auth/logout", "")).statusCode()).isEqualTo(204);

        assertThat(send(get("/api/v1/auth/me")).statusCode()).isEqualTo(401);
        assertThat(sendWithSession(sessionBeforeLogout).statusCode()).isEqualTo(401);
        assertThat(output.getAll()).doesNotContain(PASSWORD);
    }

    @Test
    void a09WrongPasswordUnknownEmailAndDisabledAccountAnswerAlike() throws Exception {
        insertUser("disabled@example.test", false);
        send(get("/api/v1/auth/csrf"));

        for (String[] attempt : new String[][] {
                {"customer@example.test", "wrong"},
                {"nobody@example.test", PASSWORD},
                {"disabled@example.test", PASSWORD},
                {"customer@example.test", "x".repeat(200)},
                {"", ""}}) {
            HttpResponse<String> response = login(attempt[0], attempt[1]);

            assertThat(response.statusCode()).isEqualTo(401);
            assertThat(response.body()).contains("\"code\":\"INVALID_CREDENTIALS\"",
                    "\"detail\":\"Email or password is incorrect.\"");
        }
        assertThat(send(get("/api/v1/auth/me")).statusCode()).isEqualTo(401);
    }

    @Test
    void a06LoginReplacesAnExistingSessionId() throws Exception {
        String planted = storeEmptySession(sessionRepository);
        String plantedCookie = Base64.getEncoder().encodeToString(planted.getBytes(StandardCharsets.UTF_8));
        HttpRequest loginWithPlantedSession = get("/api/v1/auth/login")
                .header("Content-Type", "application/json")
                .header("Cookie", "SESSION=" + plantedCookie + "; XSRF-TOKEN=test-token")
                .header("X-XSRF-TOKEN", "test-token")
                .POST(HttpRequest.BodyPublishers.ofString(
                        "{\"email\":\"customer@example.test\",\"password\":\"" + PASSWORD + "\"}"))
                .build();

        HttpResponse<String> response;
        try (HttpClient browser = HttpClient.newHttpClient()) {
            response = browser.send(loginWithPlantedSession, HttpResponse.BodyHandlers.ofString());
        }

        assertThat(response.statusCode()).isEqualTo(200);
        String issued = response.headers().allValues("Set-Cookie").stream()
                .filter(value -> value.startsWith("SESSION="))
                .map(value -> value.substring("SESSION=".length(), value.indexOf(';')))
                .findFirst().orElseThrow();
        assertThat(issued).isNotEqualTo(plantedCookie);
        assertThat(exists(sessionRepository, planted)).isFalse();
        assertThat(sendWithSession(issued).statusCode()).isEqualTo(200);
        assertThat(sendWithSession(plantedCookie).statusCode()).isEqualTo(401);
    }

    @Test
    void a07TheSessionCookieIsHttpOnlyAndSameSiteLax() throws Exception {
        send(get("/api/v1/auth/csrf"));

        HttpResponse<String> login = login("customer@example.test", PASSWORD);

        assertThat(login.headers().allValues("Set-Cookie"))
                .filteredOn(value -> value.startsWith("SESSION="))
                .singleElement()
                .satisfies(value -> assertThat(value).contains("HttpOnly", "SameSite=Lax"));
    }

    @Test
    void loginWithoutACsrfTokenIsRejected() throws Exception {
        assertThat(login("customer@example.test", PASSWORD).body()).contains("\"code\":\"CSRF_TOKEN_INVALID\"");
    }

    private UUID insertUser(String email, boolean enabled) {
        UUID id = UUID.randomUUID();
        jdbcClient.sql("""
                        INSERT INTO users (id, email, password_hash, display_name, role, enabled)
                        VALUES (:id, :email, :hash, 'Test user', 'CUSTOMER', :enabled)
                        """)
                .param("id", id)
                .param("email", email)
                .param("hash", PasswordEncoderFactories.createDelegatingPasswordEncoder().encode(PASSWORD))
                .param("enabled", enabled)
                .update();
        return id;
    }

    private static <S extends Session> String storeEmptySession(SessionRepository<S> repository) {
        S session = repository.createSession();
        repository.save(session);
        return session.getId();
    }

    private static <S extends Session> boolean exists(SessionRepository<S> repository, String id) {
        return repository.findById(id) != null;
    }

    private HttpResponse<String> login(String email, String password) throws Exception {
        return send(post("/api/v1/auth/login",
                "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"));
    }

    private String cookie(String name) {
        return cookies.getCookieStore().getCookies().stream()
                .filter(cookie -> cookie.getName().equals(name) && !cookie.getValue().isEmpty())
                .map(HttpCookie::getValue)
                .findFirst().orElse(null);
    }

    private HttpRequest.Builder get(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(10));
    }

    private HttpRequest.Builder post(String path, String json) {
        HttpRequest.Builder request = get(path).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json));
        String token = cookie("XSRF-TOKEN");
        return token == null ? request : request.header("X-XSRF-TOKEN", token);
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** A second client that only knows the given session cookie. */
    private HttpResponse<String> sendWithSession(String sessionCookie) throws Exception {
        try (HttpClient other = HttpClient.newHttpClient()) {
            return other.send(get("/api/v1/auth/me").header("Cookie", "SESSION=" + sessionCookie).build(),
                    HttpResponse.BodyHandlers.ofString());
        }
    }
}
