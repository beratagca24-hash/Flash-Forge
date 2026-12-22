package com.flashforge.shared.worker;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ScheduledFuture;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.scheduling.TaskScheduler;

/**
 * Runs one round of a background worker again and again on the worker scheduler, with a fixed delay between
 * the end of one round and the start of the next, from context start until shutdown.
 *
 * <p>Pass the scheduler named {@code workerTaskScheduler}: its threads use the worker connection pool
 * ({@link WorkerThreads}). A round that throws is logged and the next round still runs. A disabled worker is
 * never scheduled; tests disable the workers and call their rounds themselves, so no round runs at a time the
 * test does not control ({@code TestingStrategy.md} §4).
 */
public final class PeriodicWorker implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(PeriodicWorker.class);

    private final String name;
    private final TaskScheduler scheduler;
    private final Runnable round;
    private final Duration delay;
    private final boolean enabled;

    private volatile ScheduledFuture<?> schedule;

    /**
     * @param name the worker's name in log lines
     * @param delay the pause after each round; positive
     * @param enabled {@code false} to never run the worker
     */
    public PeriodicWorker(String name, TaskScheduler scheduler, Runnable round, Duration delay, boolean enabled) {
        this.name = Objects.requireNonNull(name, "name");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.round = Objects.requireNonNull(round, "round");
        this.delay = Objects.requireNonNull(delay, "delay");
        if (delay.isNegative() || delay.isZero()) {
            throw new IllegalArgumentException(name + " delay must be positive, was " + delay);
        }
        this.enabled = enabled;
    }

    @Override
    public synchronized void start() {
        if (!enabled) {
            log.info("Worker {} is disabled", name);
            return;
        }
        if (schedule == null) {
            schedule = scheduler.scheduleWithFixedDelay(this::runRound, delay);
            log.info("Worker {} started, delay {}", name, delay);
        }
    }

    /** Stops scheduling new rounds; a round in progress is not interrupted. */
    @Override
    public synchronized void stop() {
        if (schedule != null) {
            schedule.cancel(false);
            schedule = null;
            log.info("Worker {} stopped", name);
        }
    }

    @Override
    public boolean isRunning() {
        return schedule != null;
    }

    private void runRound() {
        try {
            round.run();
        } catch (RuntimeException failure) {
            log.error("Worker {} round failed; the next round runs as scheduled", name, failure);
        }
    }
}
