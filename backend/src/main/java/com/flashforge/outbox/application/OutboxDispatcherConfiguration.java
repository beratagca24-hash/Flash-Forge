package com.flashforge.outbox.application;

import java.util.concurrent.ThreadLocalRandom;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.TaskScheduler;

import com.flashforge.outbox.infrastructure.OutboxEventRepository;
import com.flashforge.shared.transaction.TransientDbRetryExecutor;
import com.flashforge.shared.worker.PeriodicWorker;
import com.flashforge.shared.worker.WorkerLeaseProperties;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.ObservationRegistry;

/**
 * The outbox dispatcher and its schedule on the worker scheduler ({@code Architecture.md} §9.5: every 500 ms, 2
 * loops, at most 50 claims per round).
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({OutboxDispatcherProperties.class, OutboxRetryProperties.class})
class OutboxDispatcherConfiguration {

    @Bean
    OutboxRetryPolicy outboxRetryPolicy(OutboxRetryProperties properties) {
        return new OutboxRetryPolicy(properties, () -> ThreadLocalRandom.current().nextDouble());
    }

    @Bean
    OutboxDispatcher outboxDispatcher(OutboxEventRepository events, OutboxEventHandlerRegistry handlers,
            OutboxRetryPolicy retryPolicy, TransientDbRetryExecutor retryExecutor,
            WorkerLeaseProperties leaseProperties, OutboxDispatcherProperties properties,
            MeterRegistry meterRegistry, ObservationRegistry observations) {
        return new OutboxDispatcher(events, handlers, retryPolicy, retryExecutor, leaseProperties,
                properties.maxPerPoll(), meterRegistry, observations);
    }

    @Bean
    PeriodicWorker outboxDispatcherSchedule(@Qualifier("workerTaskScheduler") TaskScheduler workerTaskScheduler,
            OutboxDispatcher dispatcher, OutboxDispatcherProperties properties) {
        return new PeriodicWorker("outbox-dispatcher", workerTaskScheduler, dispatcher::runOnce,
                properties.interval(), properties.enabled(), properties.threads());
    }
}
