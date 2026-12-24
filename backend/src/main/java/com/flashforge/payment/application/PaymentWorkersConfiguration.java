package com.flashforge.payment.application;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.transaction.PlatformTransactionManager;

import com.flashforge.payment.infrastructure.PaymentAttemptRepository;
import com.flashforge.shared.transaction.TransientDbRetryExecutor;
import com.flashforge.shared.worker.PeriodicWorker;
import com.flashforge.shared.worker.WorkerLeaseProperties;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.ObservationRegistry;

/**
 * The payment recovery workers and their schedules on the worker scheduler ({@code Architecture.md} §9.5):
 * reconciliation every 5 s, at most 20 claims per round (PAY-003); stale {@code PENDING} recovery every 30 s, at
 * most 100 attempts per round (PAY-004). Building the reconciler checks the lease rule of ADR-010 §3 for its
 * provider calls; the application does not start if the lease does not cover them.
 */
@Configuration(proxyBeanMethods = false)
class PaymentWorkersConfiguration {

    @Bean
    PaymentReconciler paymentReconciler(PaymentAttemptRepository attempts, PaymentAttemptTransitions transitions,
            PaymentGateway gateway, ReconciliationSchedule schedule, TransientDbRetryExecutor retryExecutor,
            PlatformTransactionManager transactionManager, WorkerLeaseProperties leaseProperties,
            PaymentProperties properties, MeterRegistry meterRegistry, ObservationRegistry observations) {
        return new PaymentReconciler(attempts, transitions, gateway, schedule, retryExecutor, transactionManager,
                leaseProperties, properties, meterRegistry, observations);
    }

    @Bean
    PeriodicWorker paymentReconciliationSchedule(@Qualifier("workerTaskScheduler") TaskScheduler workerTaskScheduler,
            PaymentReconciler reconciler, PaymentProperties properties) {
        return new PeriodicWorker("payment-reconciliation", workerTaskScheduler, reconciler::runOnce,
                properties.reconciliation().interval(), properties.reconciliation().enabled());
    }

    @Bean
    StalePendingRecoveryWorker stalePendingRecoveryWorker(PaymentAttemptTransitions transitions,
            PaymentAttemptRepository attempts, TransientDbRetryExecutor retryExecutor, PaymentProperties properties,
            MeterRegistry meterRegistry) {
        return new StalePendingRecoveryWorker(transitions, attempts, retryExecutor, properties, meterRegistry);
    }

    @Bean
    PeriodicWorker stalePendingRecoverySchedule(@Qualifier("workerTaskScheduler") TaskScheduler workerTaskScheduler,
            StalePendingRecoveryWorker worker, PaymentProperties properties) {
        return new PeriodicWorker("stale-pending-recovery", workerTaskScheduler, worker::runOnce,
                properties.stalePendingRecovery().interval(), properties.stalePendingRecovery().enabled());
    }
}
