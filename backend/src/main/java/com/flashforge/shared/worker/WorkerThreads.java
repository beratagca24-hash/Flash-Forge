package com.flashforge.shared.worker;

import java.util.concurrent.ThreadFactory;

import org.springframework.scheduling.concurrent.CustomizableThreadFactory;

/**
 * Marks the threads of the worker scheduler, so that their database work uses the worker pool.
 *
 * <p>The mark belongs to the thread for its whole life. Work that a worker hands to another thread runs
 * there without it, on the HTTP pool.
 */
public final class WorkerThreads {

    /** The number of worker scheduler threads (ADR-010 §4); worker settings are checked against it. */
    public static final int SCHEDULER_THREADS = 4;

    private static final ThreadLocal<Boolean> WORKER = new ThreadLocal<>();

    private WorkerThreads() {
    }

    /** Whether the current thread is a worker scheduler thread. */
    public static boolean isCurrent() {
        return Boolean.TRUE.equals(WORKER.get());
    }

    static ThreadFactory factory(String namePrefix) {
        CustomizableThreadFactory threads = new CustomizableThreadFactory(namePrefix);
        return task -> threads.newThread(() -> {
            WORKER.set(Boolean.TRUE);
            task.run();
        });
    }
}
