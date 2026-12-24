package com.flashforge.identity.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.session.jdbc.JdbcIndexedSessionRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.flashforge.support.PostgresIntegrationTest;

import jakarta.servlet.http.HttpServletRequest;

/** SEC-002: A-01, A-04, A-05 and the cookie, CSRF and actuator settings, over real HTTP. */
@ExtendWith(OutputCaptureExtension.class)
class SecurityIT extends PostgresIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcIndexedSessionRepository sessionRepository;

    @Test
    void a01AProtectedEndpointWithoutASessionIs401AndCreatesNoSession() throws Exception {
        HttpResponse<String> response = send(request("/api/v1/reservations/x"));

        assertProblem(response, 401, "AUTHENTICATION_REQUIRED");
        assertThat(jdbcClient.sql("SELECT count(*) FROM spring_session").query(Long.class).single()).isZero();
    }

    @Test
    void a04ACustomerCannotReachAdminEndpoints() throws Exception {
        String customer = sessionCookie("CUSTOMER");

        assertProblem(send(request("/api/v1/admin/inventory").header("Cookie", customer)), 403, "ACCESS_DENIED");
        assertProblem(send(request("/api/v1/admin/inventory")), 401, "AUTHENTICATION_REQUIRED");
    }

    /**
     * An Admin passes the admin rule: the stock list (OPS-001) answers, and a path without an endpoint ends in "not
     * found" rather than being refused.
     */
    @Test
    void anAdminPassesTheAdminRule() throws Exception {
        String admin = sessionCookie("ADMIN");

        assertThat(send(request("/api/v1/admin/inventory").header("Cookie", admin)).statusCode()).isEqualTo(200);
        assertProblem(send(request("/api/v1/admin/no-such-endpoint").header("Cookie", admin)), 404,
                "RESOURCE_NOT_FOUND");
    }

    @Test
    void a05APostWithoutACsrfTokenIs403() throws Exception {
        assertProblem(send(post("/api/v1/reservations")), 403, "CSRF_TOKEN_INVALID");
        assertProblem(send(post("/api/v1/reservations")
                .header("Cookie", "XSRF-TOKEN=one").header("X-XSRF-TOKEN", "another")), 403, "CSRF_TOKEN_INVALID");
    }

    @Test
    void theTokenFromTheCsrfCookieIsAcceptedInTheHeader() throws Exception {
        String setCookie = setCookies(send(request("/actuator/health"))).stream()
                .filter(cookie -> cookie.startsWith("XSRF-TOKEN=")).findFirst().orElseThrow();
        String cookie = setCookie.substring(0, setCookie.indexOf(';'));
        String token = cookie.substring("XSRF-TOKEN=".length());

        assertThat(setCookie).doesNotContain("HttpOnly");
        // Past the CSRF check; the request is still anonymous.
        assertProblem(send(post("/api/v1/reservations").header("Cookie", cookie).header("X-XSRF-TOKEN", token)),
                401, "AUTHENTICATION_REQUIRED");
    }

    @Test
    void catalogReadsNeedNoSession() throws Exception {
        // The storefront reads exist since CAT-002 and CAM-004: an anonymous caller is served, never asked to log in.
        assertThat(send(request("/api/v1/products")).statusCode()).isEqualTo(200);
        assertThat(send(request("/api/v1/campaigns/active")).statusCode()).isEqualTo(200);
        assertProblem(send(request("/api/v1/products/" + UUID.randomUUID())), 404, "PRODUCT_NOT_FOUND");
        assertProblem(send(request("/api/v1/campaigns/" + UUID.randomUUID())), 404, "CAMPAIGN_NOT_FOUND");
    }

    /** Health is public; the rest of the actuator is ADMIN-only (OPS-002), and only metrics exists there. */
    @Test
    void onlyHealthIsPublicOnTheActuator() throws Exception {
        String customer = sessionCookie("CUSTOMER");
        String admin = sessionCookie("ADMIN");

        assertThat(send(request("/actuator/health")).statusCode()).isEqualTo(200);
        assertProblem(send(request("/actuator/env")), 401, "AUTHENTICATION_REQUIRED");
        assertProblem(send(request("/actuator/metrics")), 401, "AUTHENTICATION_REQUIRED");
        assertProblem(send(request("/actuator/metrics").header("Cookie", customer)), 403, "ACCESS_DENIED");
        assertThat(send(request("/actuator/metrics").header("Cookie", admin)).statusCode()).isEqualTo(200);
        assertThat(send(request("/actuator/env").header("Cookie", admin)).statusCode()).isEqualTo(404);
    }

    @Test
    void theSessionCookieIsHttpOnlyAndSameSiteLax() throws Exception {
        assertThat(setCookies(send(request("/test/security/session"))))
                .filteredOn(cookie -> cookie.startsWith("SESSION="))
                .singleElement()
                .satisfies(cookie -> assertThat(cookie).contains("HttpOnly", "SameSite=Lax"));
    }

    @Test
    void noDefaultUserIsGenerated(CapturedOutput output) {
        assertThat(output.getAll()).doesNotContain("Using generated security password");
    }

    private String sessionCookie(String role) {
        return "SESSION=" + Base64.getEncoder()
                .encodeToString(storeSession(sessionRepository, role).getBytes(StandardCharsets.UTF_8));
    }

    private static <S extends Session> String storeSession(SessionRepository<S> repository, String role) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                "test-" + role, null, AuthorityUtils.createAuthorityList("ROLE_" + role)));
        S session = repository.createSession();
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);
        repository.save(session);
        return session.getId();
    }

    private static void assertProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type"))
                .hasValueSatisfying(type -> assertThat(type).startsWith("application/problem+json"));
        assertThat(response.body()).contains("\"code\":\"" + code + "\"", "\"correlationId\":\"");
    }

    private static List<String> setCookies(HttpResponse<String> response) {
        return response.headers().allValues("Set-Cookie");
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(10));
    }

    private HttpRequest.Builder post(String path) {
        return request(path).POST(HttpRequest.BodyPublishers.noBody());
    }

    private static HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Config {

        @Bean
        SessionEndpoint sessionEndpoint() {
            return new SessionEndpoint();
        }
    }

    @RestController
    static class SessionEndpoint {

        @GetMapping("/test/security/session")
        void createSession(HttpServletRequest request) {
            request.getSession().setAttribute("test", "value");
        }
    }
}
