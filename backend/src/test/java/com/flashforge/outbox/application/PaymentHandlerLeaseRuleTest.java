package com.flashforge.outbox.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;

import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.payment.application.PaymentAttemptTransitions;
import com.flashforge.payment.application.PaymentGateway;
import com.flashforge.payment.application.PaymentInitiationHandler;
import com.flashforge.payment.application.PaymentProperties;
import com.flashforge.shared.transaction.TransientDbRetryExecutor;
import com.flashforge.shared.worker.WorkerLeaseProperties;

import tools.jackson.databind.json.JsonMapper;

/**
 * O-17 with the real payment handler of PAY-002 (ADR-010 §3): its external call timeout is
 * {@code flashforge.payment.gateway.timeout}, and the application does not start if
 * {@code lease < gateway timeout + worker statement_timeout + 5 s}. Defaults: 3 + 15 + 5 = 23 s ≤ 30 s.
 */
class PaymentHandlerLeaseRuleTest {

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner().withUserConfiguration(RegistryWithThePaymentHandler.class);

    @Test
    void theDefaultGatewayTimeoutFitsTheDefaultLeaseAndOrderCreatedNoLongerWaits() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            OutboxEventHandlerRegistry registry = context.getBean(OutboxEventHandlerRegistry.class);
            assertThat(registry.waitingTypes()).isEmpty();
            assertThat(registry.handlers().get(OutboxEventType.ORDER_CREATED))
                    .isInstanceOf(PaymentInitiationHandler.class);
        });
    }

    @Test
    void o17AGatewayTimeoutTheLeaseDoesNotCoverDoesNotStart() {
        contextRunner.withPropertyValues("flashforge.payment.gateway.timeout=10s")
                .run(context -> assertThat(context).hasNotFailed());
        contextRunner.withPropertyValues("flashforge.payment.gateway.timeout=11s")
                .run(context -> assertThat(context).hasFailed().getFailure().rootCause()
                        .hasMessageContaining("external call timeout (PT11S)")
                        .hasMessageContaining("the outbox handler of OrderCreated"));
        contextRunner.withPropertyValues("flashforge.worker.lease=22s")
                .run(context -> assertThat(context).hasFailed().getFailure().rootCause()
                        .hasMessageContaining("= PT23S"));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({WorkerLeaseProperties.class, PaymentProperties.class})
    @Import(OutboxHandlerConfiguration.class)
    static class RegistryWithThePaymentHandler {

        @Bean
        PaymentInitiationHandler paymentInitiationHandler(PaymentProperties properties) {
            return new PaymentInitiationHandler(mock(PaymentAttemptTransitions.class), mock(PaymentGateway.class),
                    mock(OutboxEventCompletion.class), mock(TransientDbRetryExecutor.class),
                    mock(PlatformTransactionManager.class), JsonMapper.builder().build(), properties);
        }
    }
}
