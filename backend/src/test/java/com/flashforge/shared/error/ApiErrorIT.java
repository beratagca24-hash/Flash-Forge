package com.flashforge.shared.error;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.flashforge.inventory.domain.InsufficientStockException;
import com.flashforge.support.PostgresIntegrationTest;

import jakarta.servlet.Filter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** BE-003: every kind of failure reaches the client as Problem Details with a code and a correlation ID. */
@ExtendWith(OutputCaptureExtension.class)
class ApiErrorIT extends PostgresIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final UUID PRODUCT_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

    @LocalServerPort
    private int port;

    @Test
    void reportsABusinessErrorWithItsCatalogEntry() throws Exception {
        JsonNode body = expectProblem(send(get("/test/errors/business")), 409, "INSUFFICIENT_STOCK");

        assertThat(body.get("type").asString()).isEqualTo("https://flashforge.local/problems/insufficient-stock");
        assertThat(body.get("title").asString()).isEqualTo("Insufficient stock");
        assertThat(body.get("detail").asString()).contains(PRODUCT_ID.toString());
        assertThat(body.get("instance").asString()).isEqualTo("/test/errors/business");
    }

    @Test
    void reportsInvalidInputAsValidationFailed() throws Exception {
        expectProblem(send(get("/test/errors/number?value=abc")), 400, "VALIDATION_FAILED");
        expectProblem(send(get("/test/errors/number")), 400, "VALIDATION_FAILED");
        expectProblem(send(post("/test/errors/body", "application/json", "{not json")), 400, "VALIDATION_FAILED");
    }

    @Test
    void reportsFrameworkRejectionsWithTheirStatus() throws Exception {
        expectProblem(send(get("/no-such-path")), 404, "RESOURCE_NOT_FOUND");
        expectProblem(send(post("/test/errors/business", "application/json", "{}")), 405, "METHOD_NOT_ALLOWED");
        expectProblem(send(post("/test/errors/body", "text/csv", "a,b")), 415, "UNSUPPORTED_MEDIA_TYPE");
    }

    @Test
    void hidesTheCauseOfAnUnexpectedErrorFromTheClientAndLogsIt(CapturedOutput output) throws Exception {
        HttpResponse<String> response = send(get("/test/errors/unexpected"));

        expectProblem(response, 500, "INTERNAL_ERROR");
        assertThat(response.body()).doesNotContain("internal-cause", "IllegalStateException");
        assertThat(output.getAll()).contains("internal-cause");
    }

    @Test
    void usesTheSameFormatForFailuresOutsideSpringMvc() throws Exception {
        HttpResponse<String> response = send(get("/test/errors/filter"));

        JsonNode body = expectProblem(response, 500, "INTERNAL_ERROR");
        assertThat(body.get("instance").asString()).isEqualTo("/test/errors/filter");
        assertThat(response.body()).doesNotContain("filter-cause");
    }

    @Test
    void returnsTheBodyEvenWhenTheClientAsksForHtml() throws Exception {
        expectProblem(send(get("/no-such-path").header("Accept", "text/html")), 404, "RESOURCE_NOT_FOUND");
        expectProblem(send(get("/test/errors/business").header("Accept", "text/html")), 409, "INSUFFICIENT_STOCK");
    }

    private JsonNode expectProblem(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type"))
                .hasValueSatisfying(type -> assertThat(type).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE));
        JsonNode body = JSON.readTree(response.body());
        assertThat(body.get("status").asInt()).isEqualTo(status);
        assertThat(body.get("code").asString()).isEqualTo(code);
        assertThat(body.get("correlationId").asString())
                .isEqualTo(response.headers().firstValue("X-Correlation-ID").orElseThrow());
        return body;
    }

    private HttpRequest.Builder get(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(10));
    }

    private HttpRequest.Builder post(String path, String contentType, String body) {
        return get(path).header("Content-Type", contentType)
                .header("Cookie", "XSRF-TOKEN=test-token").header("X-XSRF-TOKEN", "test-token")
                .POST(HttpRequest.BodyPublishers.ofString(body));
    }

    private static HttpResponse<String> send(HttpRequest.Builder request) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    /** Test-only failure sources; nested in a test class, so other tests' component scan skips them. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Failures {

        @Bean
        FailingController failingController() {
            return new FailingController();
        }

        @Bean
        FilterRegistrationBean<Filter> failingFilter() {
            FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>((request, response, chain) -> {
                throw new IllegalStateException("filter-cause");
            });
            registration.addUrlPatterns("/test/errors/filter");
            return registration;
        }
    }

    @RestController
    static class FailingController {

        @GetMapping("/test/errors/business")
        void business() {
            throw new InsufficientStockException(PRODUCT_ID, 5);
        }

        @GetMapping("/test/errors/number")
        int number(@RequestParam("value") int value) {
            return value;
        }

        @PostMapping(path = "/test/errors/body", consumes = MediaType.APPLICATION_JSON_VALUE)
        void body(@RequestBody Object body) {
        }

        @GetMapping("/test/errors/unexpected")
        void unexpected() {
            throw new IllegalStateException("internal-cause");
        }
    }
}
