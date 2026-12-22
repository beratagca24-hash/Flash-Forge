package com.flashforge.outbox.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.shared.worker.WorkerLeaseProperties;

/**
 * The outbox settings (OUT-002, OUT-004): the defaults of {@code Architecture.md} §6.8 / §9.5, no start with an
 * unusable value, and the lease rule of ADR-010 §3 (O-17): the application does not start if
 * {@code lease < call timeout + worker statement_timeout + 5 s}, and the message states the rule.
 */
class OutboxConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesAndRegistry.class);

    @Test
    void theDefaultsAreThoseOfTheArchitecture() {
        contextRunner.run(context -> {
            OutboxDispatcherProperties dispatcher = context.getBean(OutboxDispatcherProperties.class);
            assertThat(dispatcher.enabled()).isTrue();
            assertThat(dispatcher.interval()).isEqualTo(Duration.ofMillis(500));
            assertThat(dispatcher.maxPerPoll()).isEqualTo(50);
            assertThat(dispatcher.threads()).isEqualTo(2);
            OutboxRetryProperties retry = context.getBean(OutboxRetryProperties.class);
            assertThat(retry.maxAttempts()).isEqualTo(10);
            assertThat(retry.initialDelay()).isEqualTo(Duration.ofSeconds(10));
            assertThat(retry.maxDelay()).isEqualTo(Duration.ofMinutes(5));
            assertThat(retry.jitter()).isEqualTo(0.2);
            WorkerLeaseProperties lease = context.getBean(WorkerLeaseProperties.class);
            assertThat(lease.lease()).isEqualTo(Duration.ofSeconds(30));
            assertThat(lease.statementTimeout()).isEqualTo(Duration.ofSeconds(15));
            assertThat(context.getBean(OutboxEventHandlerRegistry.class).waitingTypes())
                    .containsExactly(OutboxEventType.ORDER_CREATED);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"outbox.dispatcher.interval=0s", "outbox.dispatcher.max-per-poll=0",
            "outbox.dispatcher.threads=0", "outbox.dispatcher.threads=5", "outbox.retry.max-attempts=0",
            "outbox.retry.initial-delay=0s", "outbox.retry.max-delay=5s", "outbox.retry.jitter=1",
            "outbox.retry.jitter=-0.1", "worker.lease=0s", "worker.statement-timeout=0s"})
    void anUnusableValueDoesNotStart(String property) {
        contextRunner.withPropertyValues("flashforge." + property)
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().rootCause().hasMessageContaining("flashforge."));
    }

    /** O-17 without any external call: the lease must still cover a statement plus the margin (15 s + 5 s). */
    @Test
    void o17ALeaseShorterThanStatementTimeoutPlusMarginDoesNotStart() {
        contextRunner.withPropertyValues("flashforge.worker.lease=19s")
                .run(context -> assertThat(context).hasFailed().getFailure().rootCause()
                        .hasMessageContaining("flashforge.worker.lease (PT19S) must be at least")
                        .hasMessageContaining("statement_timeout (PT15S)").hasMessageContaining("ADR-010 §3"));
        contextRunner.withPropertyValues("flashforge.worker.lease=20s")
                .run(context -> assertThat(context).hasNotFailed());
    }

    /**
     * O-17 for a handler that calls out (the payment handler of PAY-002 with its 3 s gateway timeout): 3 + 15 + 5 =
     * 23 s fits the default 30 s lease; a gateway timeout of 11 s (31 s) or a lease of 22 s does not start.
     */
    @Test
    void o17ALeaseThatDoesNotCoverTheHandlersCallDoesNotStart() {
        contextRunner.withUserConfiguration(HandlerCallingOut.class)
                .withPropertyValues("test.call-timeout-seconds=3")
                .run(context -> assertThat(context).hasNotFailed());
        contextRunner.withUserConfiguration(HandlerCallingOut.class)
                .withPropertyValues("test.call-timeout-seconds=11")
                .run(context -> assertThat(context).hasFailed().getFailure().rootCause()
                        .hasMessageContaining("external call timeout (PT11S)")
                        .hasMessageContaining("the outbox handler of OrderCreated"));
        contextRunner.withUserConfiguration(HandlerCallingOut.class)
                .withPropertyValues("test.call-timeout-seconds=3", "flashforge.worker.lease=22s")
                .run(context -> assertThat(context).hasFailed().getFailure().rootCause()
                        .hasMessageContaining("= PT23S"));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({OutboxDispatcherProperties.class, OutboxRetryProperties.class,
            WorkerLeaseProperties.class})
    @Import(OutboxHandlerConfiguration.class)
    static class PropertiesAndRegistry {
    }

    @Configuration(proxyBeanMethods = false)
    static class HandlerCallingOut {

        @Bean
        OutboxEventHandler orderCreatedHandler(
                @Value("${test.call-timeout-seconds}") long timeoutSeconds) {
            Duration timeout = Duration.ofSeconds(timeoutSeconds);
            return new OutboxEventHandler() {
                @Override
                public OutboxEventType eventType() {
                    return OutboxEventType.ORDER_CREATED;
                }

                @Override
                public Duration externalCallTimeout() {
                    return timeout;
                }

                @Override
                public void handle(ClaimedOutboxEvent event) {
                }
            };
        }
    }
}
