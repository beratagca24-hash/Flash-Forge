package com.flashforge.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.test.context.ActiveProfiles;

import com.flashforge.support.PostgresIntegrationTest;

/** A-07: with the {@code prod} profile the session cookie is also {@code Secure}. */
@ActiveProfiles("prod")
class ProductionCookieIT extends PostgresIntegrationTest {

    @LocalServerPort
    private int port;

    @Test
    void theSessionCookieIsSecureInProduction() throws Exception {
        jdbcClient.sql("""
                        INSERT INTO users (id, email, password_hash, display_name, role)
                        VALUES (:id, 'customer@example.test', :hash, 'Test user', 'CUSTOMER')
                        """)
                .param("id", UUID.randomUUID())
                .param("hash", PasswordEncoderFactories.createDelegatingPasswordEncoder().encode("test-password"))
                .update();
        HttpRequest login = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/auth/login"))
                .header("Content-Type", "application/json")
                .header("Cookie", "XSRF-TOKEN=test-token")
                .header("X-XSRF-TOKEN", "test-token")
                .POST(HttpRequest.BodyPublishers.ofString(
                        "{\"email\":\"customer@example.test\",\"password\":\"test-password\"}"))
                .build();

        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> response = client.send(login, HttpResponse.BodyHandlers.ofString());

            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.headers().allValues("Set-Cookie"))
                    .filteredOn(value -> value.startsWith("SESSION="))
                    .singleElement()
                    .satisfies(value -> assertThat(value).contains("Secure", "HttpOnly", "SameSite=Lax"));
        }
    }
}
