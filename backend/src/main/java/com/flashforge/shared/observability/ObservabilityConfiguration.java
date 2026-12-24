package com.flashforge.shared.observability;

import org.slf4j.MDC;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;

import com.flashforge.shared.correlation.CorrelationId;

import io.micrometer.common.KeyValue;
import io.micrometer.observation.ObservationFilter;
import io.micrometer.observation.ObservationPredicate;
import io.micrometer.tracing.exporter.SpanExportingPredicate;

/**
 * Rules for every observation and span (OPS-003, OPS-004, ADR-013).
 *
 * <ul>
 *   <li>Requests to {@code /actuator/**} are not observed: a Prometheus scrape or health check every few seconds
 *       would otherwise fill the traces and the request-rate metric.</li>
 *   <li>The correlation ID of the unit of work (BE-005, {@code X-Correlation-ID}) is added to the span as the
 *       high-cardinality key {@value #CORRELATION_ID}, never as a metric tag. It stays the business ID that ties an
 *       HTTP request to the worker units it causes (each worker unit starts its own trace); the trace ID only ties
 *       the spans of one trace together.</li>
 *   <li>A worker unit that found nothing to do ({@link Observations#NONE_DUE}) is counted by its timer, but its span
 *       is not exported: an idle worker polling every second would otherwise produce a trace per poll.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class ObservabilityConfiguration {

    /** The span attribute that carries the correlation ID. */
    static final String CORRELATION_ID = "flashforge.correlation_id";

    private static final String ACTUATOR_PREFIX = "/actuator";

    @Bean
    ObservationPredicate actuatorRequestsAreNotObserved() {
        return (name, context) -> !(context instanceof ServerRequestObservationContext server
                && isActuator(server.getCarrier().getRequestURI()));
    }

    @Bean
    ObservationFilter correlationIdOnSpans() {
        return context -> {
            String correlationId = MDC.get(CorrelationId.MDC_KEY);
            if (correlationId != null) {
                context.addHighCardinalityKeyValue(KeyValue.of(CORRELATION_ID, correlationId));
            }
            return context;
        };
    }

    @Bean
    SpanExportingPredicate idleWorkerUnitsAreNotExported() {
        return span -> !Observations.NONE_DUE.equals(span.getTags().get(Observations.OUTCOME));
    }

    private static boolean isActuator(String uri) {
        return uri != null && (uri.equals(ACTUATOR_PREFIX) || uri.startsWith(ACTUATOR_PREFIX + "/"));
    }
}
