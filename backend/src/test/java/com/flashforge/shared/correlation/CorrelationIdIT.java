package com.flashforge.shared.correlation;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.flashforge.support.PostgresIntegrationTest;

/** BE-005: the correlation ID through the real server, including its log output and error paths. */
@ExtendWith(OutputCaptureExtension.class)
class CorrelationIdIT extends PostgresIntegrationTest {

    private static final HttpClient CLIENT = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @AfterAll
    static void closeClient() {
        CLIENT.close();
    }

    @Test
    void generatesAnIdWhenTheRequestHasNoneAndReturnsItInTheResponse() throws Exception {
        HttpResponse<String> response = send("/test/correlation", null);

        String id = correlationIdOf(response);
        assertThat(UUID.fromString(id)).hasToString(id);
        assertThat(response.body()).isEqualTo(id);
    }

    @Test
    void carriesAValidIdIntoTheMdcTheResponseAndTheLogLine(CapturedOutput output) throws Exception {
        HttpResponse<String> response = send("/test/correlation", "client-supplied-id");

        assertThat(correlationIdOf(response)).isEqualTo("client-supplied-id");
        assertThat(response.body()).isEqualTo("client-supplied-id");
        assertThat(logLinesContaining(output, "handling test request"))
                .anySatisfy(line -> assertThat(line).contains("[client-supplied-id]"));
    }

    @Test
    void replacesAnInvalidIdAndNeverLogsTheRejectedValue(CapturedOutput output) throws Exception {
        String rejected = "rejected value " + "x".repeat(80);

        HttpResponse<String> response = send("/test/correlation", rejected);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(correlationIdOf(response)).hasSize(36).isEqualTo(response.body());
        assertThat(output.getAll()).doesNotContain(rejected);
    }

    @Test
    void addsTheHeaderToActuatorAndNotFoundResponses() throws Exception {
        assertThat(correlationIdOf(send("/actuator/health", "health-check"))).isEqualTo("health-check");

        HttpResponse<String> notFound = send("/no-such-path", "missing-page");

        assertThat(notFound.statusCode()).isEqualTo(404);
        assertThat(correlationIdOf(notFound)).isEqualTo("missing-page");
    }

    @Test
    void keepsTheIdOnAServerErrorAndLogsTheExceptionWithIt(CapturedOutput output) throws Exception {
        HttpResponse<String> response = send("/test/correlation/failure", null);

        assertThat(response.statusCode()).isEqualTo(500);
        String id = correlationIdOf(response);
        assertThat(logLinesContaining(output, "Unhandled exception: GET /test/correlation/failure"))
                .anySatisfy(line -> assertThat(line).contains("[" + id + "]"));
    }

    @Test
    void keepsIdsApartAcrossConcurrentRequests() {
        List<CompletableFuture<HttpResponse<String>>> responses = IntStream.range(0, 50)
                .mapToObj(index -> CLIENT.sendAsync(request("/test/correlation", "parallel-" + index),
                        HttpResponse.BodyHandlers.ofString()))
                .toList();

        for (int index = 0; index < responses.size(); index++) {
            HttpResponse<String> response = responses.get(index).join();
            assertThat(correlationIdOf(response)).isEqualTo("parallel-" + index);
            assertThat(response.body()).isEqualTo("parallel-" + index);
        }
    }

    private HttpResponse<String> send(String path, String correlationId) throws Exception {
        return CLIENT.send(request(path, correlationId), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest request(String path, String correlationId) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10));
        if (correlationId != null) {
            builder.header(CorrelationId.HEADER, correlationId);
        }
        return builder.build();
    }

    private static String correlationIdOf(HttpResponse<String> response) {
        return response.headers().firstValue(CorrelationId.HEADER).orElseThrow();
    }

    private static List<String> logLinesContaining(CapturedOutput output, String text) {
        return output.getAll().lines().filter(line -> line.contains(text)).toList();
    }

    /** Test-only endpoints; being nested in a test class keeps them out of other tests' component scan. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Endpoints {

        @Bean
        ProbeController probeController() {
            return new ProbeController();
        }
    }

    @RestController
    static class ProbeController {

        private static final Logger log = LoggerFactory.getLogger(ProbeController.class);

        @GetMapping("/test/correlation")
        String currentId() {
            log.info("handling test request");
            return MDC.get(CorrelationId.MDC_KEY);
        }

        @GetMapping("/test/correlation/failure")
        String fail() {
            throw new IllegalStateException("deliberate test failure");
        }
    }
}
