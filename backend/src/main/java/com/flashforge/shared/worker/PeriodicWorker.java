package com.flashforge.shared.worker;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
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
 *
 * <p>With a parallelism above 1 the worker runs that many independent loops, each with its own fixed delay, so
 * up to that many rounds run at the same time (the outbox dispatcher uses 2, ADR-010 §4). The rounds of one loop
 * never overlap; the round itself must be safe to run concurrently.
 */
public final class PeriodicWorker implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(PeriodicWorker.class);

    private final String name;
    private final TaskScheduler scheduler;
    private final Runnable round;
    private final Duration delay;
    private final boolean enabled;
    private final int parallelism;

    private final List<ScheduledFuture<?>> schedules = new ArrayList<>();
    private volatile boolean running;

    /**
     * A worker with a single loop.
     *
     * @param name the worker's name in log lines
     * @param delay the pause after each round; positive
     * @param enabled {@code false} to never run the worker
     */
    public PeriodicWorker(String name, TaskScheduler scheduler, Runnable round, Duration delay, boolean enabled) {
        this(name, scheduler, round, delay, enabled, 1);
    }

    /**
     * @param name the worker's name in log lines
     * @param delay the pause after each round of a loop; positive
     * @param enabled {@code false} to never run the worker
     * @param parallelism the number of independent loops; at least 1
     */
    public PeriodicWorker(String name, TaskScheduler scheduler, Runnable round, Duration delay, boolean enabled,
            int parallelism) {
        this.name = Objects.requireNonNull(name, "name");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.round = Objects.requireNonNull(round, "round");
        this.delay = Objects.requireNonNull(delay, "delay");
        if (delay.isNegative() || delay.isZero()) {
            throw new IllegalArgumentException(name + " delay must be positive, was " + delay);
        }
        if (parallelism < 1) {
            throw new IllegalArgumentException(name + " parallelism must be at least 1, was " + parallelism);
        }
        this.enabled = enabled;
        this.parallelism = parallelism;
    }

    @Override
    public synchronized void start() {
        if (!enabled) {
            log.info("Worker {} is disabled", name);
            return;
        }
        if (schedules.isEmpty()) {
            for (int loop = 0; loop < parallelism; loop++) {
                schedules.add(scheduler.scheduleWithFixedDelay(this::runRound, delay));
            }
            running = true;
            log.info("Worker {} started, delay {}, parallelism {}", name, delay, parallelism);
        }
    }

    /** Stops scheduling new rounds; a round in progress is not interrupted. */
    @Override
    public synchronized void stop() {
        if (!schedules.isEmpty()) {
            schedules.forEach(schedule -> schedule.cancel(false));
            schedules.clear();
            running = false;
            log.info("Worker {} stopped", name);
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private void runRound() {
        try {
            round.run();
        } catch (RuntimeException failure) {
            log.error("Worker {} round failed; the next round runs as scheduled", name, failure);
        }
    }
}
