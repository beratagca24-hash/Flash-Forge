package com.flashforge.shared.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** {@link PeriodicWorker} on a real scheduler built like the worker scheduler (marked worker threads). */
class PeriodicWorkerTest {

    private static final Duration DELAY = Duration.ofMillis(10);

    private ThreadPoolTaskScheduler scheduler;

    @BeforeEach
    void startScheduler() {
        scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadFactory(WorkerThreads.factory("test-worker-"));
        // A cancelled schedule then leaves the queue at once, so the tests can see that it was cancelled.
        scheduler.setRemoveOnCancelPolicy(true);
        scheduler.initialize();
    }

    @AfterEach
    void stopScheduler() {
        scheduler.shutdown();
    }

    /** Rounds repeat on a worker thread; a round that throws does not stop the following ones. */
    @Test
    void runsRoundsRepeatedlyOnAWorkerThreadAndSurvivesAFailingRound() throws Exception {
        CountDownLatch threeRounds = new CountDownLatch(3);
        AtomicInteger rounds = new AtomicInteger();
        AtomicInteger onWorkerThread = new AtomicInteger();
        PeriodicWorker worker = new PeriodicWorker("test", scheduler, () -> {
            if (WorkerThreads.isCurrent()) {
                onWorkerThread.incrementAndGet();
            }
            threeRounds.countDown();
            if (rounds.incrementAndGet() == 1) {
                throw new IllegalStateException("first round fails");
            }
        }, DELAY, true);

        worker.start();
        try {
            assertThat(worker.isRunning()).isTrue();
            assertThat(threeRounds.await(10, TimeUnit.SECONDS)).isTrue();
        } finally {
            worker.stop();
        }

        assertThat(worker.isRunning()).isFalse();
        assertThat(onWorkerThread.get()).isGreaterThanOrEqualTo(3);
        assertThat(scheduler.getScheduledThreadPoolExecutor().getQueue()).isEmpty();
    }

    /** A disabled worker is never scheduled. */
    @Test
    void aDisabledWorkerIsNeverScheduled() {
        PeriodicWorker worker = new PeriodicWorker("test", scheduler, () -> {
            throw new AssertionError("must not run");
        }, DELAY, false);

        worker.start();

        assertThat(worker.isRunning()).isFalse();
        assertThat(scheduler.getScheduledThreadPoolExecutor().getQueue()).isEmpty();
        assertThat(scheduler.getScheduledThreadPoolExecutor().getTaskCount()).isZero();
    }

    /**
     * Started twice, the worker is scheduled once: with a one-hour delay the round runs once at start and then
     * waits in the queue as the only task.
     */
    @Test
    void startingTwiceSchedulesOnce() {
        AtomicInteger rounds = new AtomicInteger();
        PeriodicWorker worker = new PeriodicWorker("test", scheduler, rounds::incrementAndGet, Duration.ofHours(1),
                true);

        worker.start();
        worker.start();
        try {
            await().atMost(Duration.ofSeconds(10)).until(() -> rounds.get() >= 1
                    && scheduler.getScheduledThreadPoolExecutor().getActiveCount() == 0);
            assertThat(rounds).hasValue(1);
            assertThat(scheduler.getScheduledThreadPoolExecutor().getQueue()).hasSize(1);
        } finally {
            worker.stop();
        }
        assertThat(scheduler.getScheduledThreadPoolExecutor().getQueue()).isEmpty();
    }

    @Test
    void rejectsADelayThatIsNotPositive() {
        assertThatThrownBy(() -> new PeriodicWorker("test", scheduler, () -> { }, Duration.ZERO, true))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PeriodicWorker("test", scheduler, () -> { }, Duration.ofSeconds(-1), true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /**
     * With parallelism 2 (the outbox dispatcher, ADR-010 §4) two loops run: a round that waits until a second
     * round has started is released, which is only possible if both run at the same time. Stopping cancels both.
     */
    @Test
    void parallelLoopsRunRoundsAtTheSameTime() throws Exception {
        ThreadPoolTaskScheduler twoThreads = new ThreadPoolTaskScheduler();
        twoThreads.setPoolSize(2);
        twoThreads.setThreadFactory(WorkerThreads.factory("test-parallel-"));
        twoThreads.setRemoveOnCancelPolicy(true);
        twoThreads.initialize();
        AtomicInteger started = new AtomicInteger();
        CountDownLatch secondStarted = new CountDownLatch(1);
        AtomicReference<Boolean> firstSawSecond = new AtomicReference<>();
        PeriodicWorker worker = new PeriodicWorker("test", twoThreads, () -> {
            int round = started.incrementAndGet();
            if (round == 1) {
                try {
                    // Run one after the other, the second round could only start after this wait timed out.
                    firstSawSecond.set(secondStarted.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            } else if (round == 2) {
                secondStarted.countDown();
            }
        }, DELAY, true, 2);
        try {
            worker.start();
            await().atMost(Duration.ofSeconds(10)).until(() -> firstSawSecond.get() != null);
            assertThat(firstSawSecond.get()).isTrue();
            assertThat(worker.isRunning()).isTrue();
            worker.stop();
            assertThat(worker.isRunning()).isFalse();
            assertThat(twoThreads.getScheduledThreadPoolExecutor().getQueue()).isEmpty();
        } finally {
            twoThreads.shutdown();
        }
    }

    @Test
    void rejectsAParallelismBelowOne() {
        assertThatThrownBy(() -> new PeriodicWorker("test", scheduler, () -> { }, DELAY, true, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
