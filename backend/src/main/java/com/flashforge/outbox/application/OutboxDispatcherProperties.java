package com.flashforge.outbox.application;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import com.flashforge.shared.worker.WorkerThreads;

/**
 * {@code flashforge.outbox.dispatcher.*}: the outbox dispatcher ({@code Architecture.md} §6.8, §9.5). Checked when
 * the properties are bound, so the application does not start with an unusable value. The lease is
 * {@code flashforge.worker.lease}.
 *
 * @param enabled whether the dispatcher runs on its schedule; the test profile turns it off and tests run rounds
 *     themselves
 * @param interval the pause after a round of one loop; positive, default 500 ms
 * @param maxPerPoll the most events one round claims, one claim at a time; at least 1, default 50
 * @param threads the number of dispatcher loops running at the same time on the worker scheduler; 1 to 4,
 *     default 2 (ADR-010 §4)
 */
@ConfigurationProperties("flashforge.outbox.dispatcher")
public record OutboxDispatcherProperties(@DefaultValue("true") boolean enabled,
        @DefaultValue("500ms") Duration interval, @DefaultValue("50") int maxPerPoll,
        @DefaultValue("2") int threads) {

    public OutboxDispatcherProperties {
        if (interval == null || interval.isNegative() || interval.isZero()) {
            throw new IllegalArgumentException(
                    "flashforge.outbox.dispatcher.interval must be positive, was " + interval);
        }
        if (maxPerPoll < 1) {
            throw new IllegalArgumentException(
                    "flashforge.outbox.dispatcher.max-per-poll must be at least 1, was " + maxPerPoll);
        }
        if (threads < 1 || threads > WorkerThreads.SCHEDULER_THREADS) {
            throw new IllegalArgumentException("flashforge.outbox.dispatcher.threads must be between 1 and "
                    + WorkerThreads.SCHEDULER_THREADS + ", was " + threads);
        }
    }
}
