package com.flashforge.support;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.testcontainers.DockerClientFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.github.dockerjava.api.DockerClient;

/**
 * Freezes the PostgreSQL container ({@code docker pause}): connections stay open and nothing answers, as with a hung
 * host or a silently dropped network path. The outage of {@link DatabaseChaos} is the opposite case, where the server
 * says that it is gone.
 *
 * <p>The container always runs again: {@link #close()} thaws it, and if a test hangs before that or {@code close()}
 * fails, a timer does after {@link #LONGEST}.
 */
public final class DatabaseFreeze implements AutoCloseable {

    /** Longer than any test needs. */
    private static final Duration LONGEST = Duration.ofSeconds(60);

    private final DockerClient docker = DockerClientFactory.instance().client();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
    private final String containerId;

    private DatabaseFreeze(String containerId) {
        this.containerId = containerId;
    }

    public static DatabaseFreeze start(PostgreSQLContainer postgres) {
        DatabaseFreeze freeze = new DatabaseFreeze(postgres.getContainerId());
        freeze.timer.schedule(freeze::thaw, LONGEST.toSeconds(), TimeUnit.SECONDS);
        try {
            freeze.docker.pauseContainerCmd(freeze.containerId).exec();
        } catch (RuntimeException failure) {
            try {
                freeze.close();
            } catch (RuntimeException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            throw failure;
        }
        return freeze;
    }

    public boolean isFrozen() {
        return Boolean.TRUE.equals(docker.inspectContainerCmd(containerId).exec().getState().getPaused());
    }

    /** @throws IllegalStateException if the container is still frozen afterwards */
    @Override
    public void close() {
        try {
            thaw();
            if (isFrozen()) {
                throw new IllegalStateException("The PostgreSQL container is still frozen");
            }
            timer.shutdownNow();
        } finally {
            // After a failure the scheduled thaw still runs; shutdown() keeps it and ends the thread afterwards.
            timer.shutdown();
        }
    }

    private synchronized void thaw() {
        if (isFrozen()) {
            docker.unpauseContainerCmd(containerId).exec();
        }
    }
}
