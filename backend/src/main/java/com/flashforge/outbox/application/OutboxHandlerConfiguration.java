package com.flashforge.outbox.application;

import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.flashforge.outbox.domain.OutboxEventType;
import com.flashforge.shared.worker.WorkerLeaseProperties;

/**
 * Collects the {@link OutboxEventHandler} beans into the {@link OutboxEventHandlerRegistry} and checks the lease
 * rule of ADR-010 §3 for every handler that makes an external call: the application does not start if
 * {@code flashforge.worker.lease} is shorter than the handler's call timeout + the worker {@code statement_timeout}
 * + 5 s (O-17).
 */
@Configuration(proxyBeanMethods = false)
class OutboxHandlerConfiguration {

    private static final Logger log = LoggerFactory.getLogger(OutboxHandlerConfiguration.class);

    @Bean
    OutboxEventHandlerRegistry outboxEventHandlerRegistry(ObjectProvider<OutboxEventHandler> handlers,
            WorkerLeaseProperties leaseProperties) {
        OutboxEventHandlerRegistry registry = new OutboxEventHandlerRegistry(handlers.orderedStream().toList());
        registry.handlers().forEach((type, handler) -> leaseProperties.requireCovers(handler.externalCallTimeout(),
                "the outbox handler of " + type.eventName()));
        if (!registry.waitingTypes().isEmpty()) {
            log.warn("No outbox handler registered for {}: these events are not dispatched and stay PENDING until"
                    + " their handler is deployed", registry.waitingTypes().stream().map(OutboxEventType::eventName)
                    .collect(Collectors.joining(", ")));
        }
        return registry;
    }
}
