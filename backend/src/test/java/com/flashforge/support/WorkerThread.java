package com.flashforge.support;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * Runs a worker round on a thread of the worker scheduler, as the schedule would, so that its database work
 * uses the worker pool. Tests call rounds this way instead of waiting for the schedule (TestingStrategy.md §4;
 * the schedules are off in the test profile).
 */
public final class WorkerThread {

    private static final long TIMEOUT_SECONDS = 60;

    private WorkerThread() {
    }

    /** Submits {@code task} to {@code workerTaskScheduler}; use {@link #await} for the result. */
    public static <T> Future<T> submit(ThreadPoolTaskScheduler workerTaskScheduler, Callable<T> task) {
        return workerTaskScheduler.submit(task);
    }

    /** Runs {@code task} on a worker thread and returns its result; a failure of the task is rethrown. */
    public static <T> T call(ThreadPoolTaskScheduler workerTaskScheduler, Callable<T> task) {
        return await(submit(workerTaskScheduler, task), TIMEOUT_SECONDS);
    }

    public static <T> T await(Future<T> result, long timeoutSeconds) {
        try {
            return result.get(timeoutSeconds, TimeUnit.SECONDS);
        } catch (ExecutionException failure) {
            if (failure.getCause() instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException(failure.getCause());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        } catch (java.util.concurrent.TimeoutException timeout) {
            throw new AssertionError("Worker round did not finish within " + timeoutSeconds + " s", timeout);
        }
    }
}
