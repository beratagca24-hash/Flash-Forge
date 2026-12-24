package com.flashforge.shared.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.flashforge.outbox.application.OutboxDispatcher;
import com.flashforge.reservation.application.ReservationExpiryWorker;
import com.flashforge.shared.correlation.CorrelationId;
import com.flashforge.support.ApiClient;
import com.flashforge.support.PostgresIntegrationTest;
import com.flashforge.support.WorkerThread;

import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SpanExporter;

/**
 * OPS-004 (ADR-013): W3C trace context and spans, exported as in production but collected in memory.
 *
 * <ul>
 *   <li>An incoming {@code traceparent} is continued: the server span joins the caller's trace, and the trace and
 *       span IDs are in the MDC and on the log line next to the correlation ID.</li>
 *   <li>A reservation request has the server span, its {@code reservation create} span and the
 *       {@code inventory reserve} span below it; no span carries a password, session ID, CSRF token or request body.</li>
 *   <li>Each worker unit (outbox event, expired reservation) starts a trace of its own, tied to the request by the
 *       correlation ID only; a unit that found nothing to do is not exported.</li>
 *   <li>The OTLP exporter points at a port where nothing listens: the application keeps working, export is async.</li>
 * </ul>
 */
@AutoConfigureTracing
@TestPropertySource(properties = {
        "management.tracing.export.enabled=true",
        "management.tracing.sampling.probability=1.0",
        "management.opentelemetry.tracing.export.schedule-delay=100ms",
        // The collector is down: nothing listens on port 1.
        "management.opentelemetry.tracing.export.otlp.endpoint=http://127.0.0.1:1/v1/traces"})
@ExtendWith(OutputCaptureExtension.class)
class TracingIT extends PostgresIntegrationTest {

    private static final String PASSWORD = "tracing-test-password";
    private static final HttpClient PLAIN = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @Autowired
    private CollectingSpanExporter spans;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private OutboxDispatcher outboxDispatcher;

    @Autowired
    private ReservationExpiryWorker reservationExpiryWorker;

    @Autowired
    @Qualifier("workerTaskScheduler")
    private ThreadPoolTaskScheduler workerTaskScheduler;

    @BeforeEach
    void forgetEarlierSpans() {
        spans.clear();
    }

    /** The OTLP exporter is really configured (and failing); the in-memory one sits next to it. */
    @Test
    void theOtlpExporterIsConfiguredNextToTheCollectingOne() {
        assertThat(context.getBeansOfType(SpanExporter.class).values())
                .extracting(exporter -> exporter.getClass().getSimpleName())
                .contains("OtlpHttpSpanExporter", "CollectingSpanExporter");
    }

    @Test
    void anIncomingTraceparentIsContinuedAndLogged(CapturedOutput output) throws Exception {
        String traceId = randomHex(32);
        String parentSpanId = randomHex(16);

        HttpResponse<String> response = PLAIN.send(HttpRequest.newBuilder(URI.create(url("/test/tracing")))
                .header("traceparent", "00-" + traceId + "-" + parentSpanId + "-01")
                .header(CorrelationId.HEADER, "trace-corr-1")
                .timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        // The MDC of the request thread holds the caller's trace ID; the correlation ID stays the client's.
        assertThat(response.body()).isEqualTo(traceId);
        assertThat(response.headers().firstValue(CorrelationId.HEADER)).hasValue("trace-corr-1");
        assertThat(output.getAll().lines().filter(line -> line.contains("tracing probe")))
                .anySatisfy(line -> assertThat(line).contains("[trace-corr-1] [" + traceId + ","));

        SpanData server = awaitSpan(span -> span.getTraceId().equals(traceId) && span.getKind() == SpanKind.SERVER);
        assertThat(server.getParentSpanId()).isEqualTo(parentSpanId);
        assertThat(server.getName()).isEqualTo("http get /test/tracing");
        assertThat(attributes(server)).containsEntry(ObservabilityConfiguration.CORRELATION_ID, "trace-corr-1");
    }

    @Test
    void aReservationRequestHasItsSpansAndNoSecrets() throws Exception {
        testData.createUser("customer@example.test", "CUSTOMER", PASSWORD);
        UUID product = testData.createProductWithStock(5);
        UUID campaign = testData.createActiveCampaign(product, new BigDecimal("19.90"));
        String traceId = randomHex(32);
        String body = "{\"campaignId\":\"" + campaign + "\",\"items\":[{\"productId\":\"" + product
                + "\",\"quantity\":1}]}";
        String cookies;
        String csrfToken;
        try (ApiClient customer = new ApiClient(port).login("customer@example.test", PASSWORD)) {
            HttpResponse<String> created = customer.post("/api/v1/reservations", body, "Idempotency-Key",
                    "trace-key-1", "traceparent", "00-" + traceId + "-" + randomHex(16) + "-01",
                    CorrelationId.HEADER, "trace-corr-2");
            assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
            cookies = customer.cookieHeader();
            csrfToken = customer.csrfToken();
        }

        SpanData server = awaitSpan(span -> span.getTraceId().equals(traceId) && span.getKind() == SpanKind.SERVER);
        SpanData reservation = awaitSpan(span -> span.getTraceId().equals(traceId)
                && span.getName().equals("reservation create"));
        SpanData inventory = awaitSpan(span -> span.getTraceId().equals(traceId)
                && span.getName().equals("inventory reserve"));
        assertThat(server.getName()).isEqualTo("http post /api/v1/reservations");
        assertThat(reservation.getParentSpanId()).isEqualTo(server.getSpanId());
        assertThat(attributes(reservation)).containsEntry("outcome", "created")
                .containsEntry(ObservabilityConfiguration.CORRELATION_ID, "trace-corr-2");
        assertThat(inventory.getParentSpanId()).isEqualTo(reservation.getSpanId());
        assertThat(attributes(inventory)).containsEntry("outcome", "reserved");

        List<String> secrets = new java.util.ArrayList<>(List.of(PASSWORD, csrfToken, body, product.toString()));
        Arrays.stream(cookies.split("; ")).map(cookie -> cookie.substring(cookie.indexOf('=') + 1))
                .filter(value -> !value.isEmpty()).forEach(secrets::add);
        for (SpanData span : spans.all()) {
            attributes(span).forEach((key, value) -> {
                assertThat(key.toLowerCase(Locale.ROOT)).doesNotContain("session", "csrf", "cookie", "password", "body");
                assertThat(value).doesNotContain(secrets.toArray(String[]::new));
            });
        }
    }

    @Test
    void eachWorkerUnitStartsATraceOfItsOwn() {
        testData.createUser("customer@example.test", "CUSTOMER", PASSWORD);
        UUID product = testData.createProductWithStock(5);
        UUID campaign = testData.createActiveCampaign(product, new BigDecimal("29.90"));
        String requestTraceId = randomHex(32);
        String reservationId;
        try (ApiClient customer = new ApiClient(port).login("customer@example.test", PASSWORD)) {
            HttpResponse<String> created = customer.post("/api/v1/reservations", "{\"campaignId\":\"" + campaign
                            + "\",\"items\":[{\"productId\":\"" + product + "\",\"quantity\":2}]}",
                    "Idempotency-Key", "trace-key-2", "traceparent", "00-" + requestTraceId + "-" + randomHex(16)
                            + "-01", CorrelationId.HEADER, "trace-corr-3");
            assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
            reservationId = created.body().replaceAll(".*\"reservationId\":\"([^\"]+)\".*", "$1");
        }

        // The ReservationCreated event: a new trace, tied to the request by its correlation ID.
        assertThat(WorkerThread.call(workerTaskScheduler, outboxDispatcher::runOnce)).isEqualTo(1);
        SpanData dispatch = awaitSpan(span -> span.getName().equals("outbox dispatch"));
        assertThat(dispatch.getTraceId()).isNotEqualTo(requestTraceId);
        assertThat(dispatch.getParentSpanContext().isValid()).isFalse();
        assertThat(attributes(dispatch)).containsEntry("event.type", "ReservationCreated")
                .containsEntry("outcome", "processed")
                .containsEntry(ObservabilityConfiguration.CORRELATION_ID, "trace-corr-3");

        // The expiry of the reservation: another new trace; the claim that ends the poll is not exported.
        jdbcClient.sql("UPDATE reservations SET expires_at = clock_timestamp() - interval '1 second' WHERE id = :id")
                .param("id", UUID.fromString(reservationId)).update();
        assertThat(WorkerThread.call(workerTaskScheduler, reservationExpiryWorker::runOnce)).isEqualTo(1);
        SpanData expiry = awaitSpan(span -> span.getName().equals("reservation expiry"));
        assertThat(expiry.getTraceId()).isNotEqualTo(requestTraceId).isNotEqualTo(dispatch.getTraceId());
        assertThat(expiry.getParentSpanContext().isValid()).isFalse();
        assertThat(attributes(expiry)).containsEntry("outcome", "expired")
                .containsEntry("flashforge.reservation.id", reservationId);

        assertThat(WorkerThread.call(workerTaskScheduler, reservationExpiryWorker::runOnce)).isZero();
        // Give the batch processor time to export anything it would export, then check none_due never arrived.
        awaitSpan(span -> span.getName().equals("reservation expiry"));
        await().pollDelay(Duration.ofMillis(500)).atMost(Duration.ofSeconds(5)).until(() -> true);
        assertThat(spans.all()).filteredOn(span -> span.getName().equals("reservation expiry"))
                .hasSize(1)
                .noneMatch(span -> "none_due".equals(attributes(span).get("outcome")));
    }

    private SpanData awaitSpan(Predicate<SpanData> wanted) {
        return await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(50))
                .until(() -> spans.all().stream().filter(wanted).findFirst().orElse(null), found -> found != null);
    }

    private static Map<String, String> attributes(SpanData span) {
        Map<String, String> values = new java.util.HashMap<>();
        span.getAttributes().forEach((key, value) -> values.put(key.getKey(), String.valueOf(value)));
        return values;
    }

    private String url(String path) {
        return "http://localhost:" + port + path;
    }

    private static String randomHex(int length) {
        String hex = UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
        return hex.substring(0, length);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Collector {

        @Bean
        CollectingSpanExporter collectingSpanExporter() {
            return new CollectingSpanExporter();
        }

        @Bean
        TracingProbeController tracingProbeController() {
            return new TracingProbeController();
        }
    }

    /** Keeps every exported span in memory. */
    static final class CollectingSpanExporter implements SpanExporter {

        private final List<SpanData> exported = new CopyOnWriteArrayList<>();

        @Override
        public CompletableResultCode export(Collection<SpanData> batch) {
            exported.addAll(batch);
            return CompletableResultCode.ofSuccess();
        }

        @Override
        public CompletableResultCode flush() {
            return CompletableResultCode.ofSuccess();
        }

        @Override
        public CompletableResultCode shutdown() {
            return CompletableResultCode.ofSuccess();
        }

        List<SpanData> all() {
            return List.copyOf(exported);
        }

        void clear() {
            exported.clear();
        }
    }

    @RestController
    static class TracingProbeController {

        private static final Logger log = LoggerFactory.getLogger(TracingProbeController.class);

        @GetMapping("/test/tracing")
        String currentTraceId() {
            log.info("tracing probe");
            return MDC.get("traceId");
        }
    }
}
