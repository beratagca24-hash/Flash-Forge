package com.flashforge.shared.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.flashforge.support.PostgresIntegrationTest;

/**
 * The idempotency template itself (ADR-007), independent of any command: what it stores, when it replays, and
 * that it refuses to join a transaction somebody else opened.
 */
class IdempotentCommandExecutorIT extends PostgresIntegrationTest {

    @Autowired
    private IdempotentCommandExecutor executor;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final AtomicInteger runs = new AtomicInteger();
    private UUID principalId;

    @BeforeEach
    void createPrincipal() {
        principalId = testData.createUser();
        runs.set(0);
    }

    @Test
    void storesTheResponseAndReplaysItWithoutRunningTheCommandAgain() {
        IdempotentResult<Probe> first = executor.execute(request("key-1", "content"), HttpStatus.CREATED,
                Probe.class, this::command);
        IdempotentResult<Probe> second = executor.execute(request("key-1", "content"), HttpStatus.CREATED,
                Probe.class, this::command);

        assertThat(first).isEqualTo(new IdempotentResult<>(HttpStatus.CREATED, new Probe("done", 1), false));
        assertThat(second).isEqualTo(new IdempotentResult<>(HttpStatus.CREATED, new Probe("done", 1), true));
        assertThat(runs).hasValue(1);
        assertThat(jdbcClient.sql("""
                        SELECT response_status = 201 AND response_body = '{"name":"done","run":1}'::jsonb
                          FROM idempotency_records WHERE principal_id = :principalId AND idempotency_key = 'key-1'
                        """).param("principalId", principalId).query(Boolean.class).single()).isTrue();
    }

    @Test
    void differentContentUnderTheSameKeyIsRefused() {
        executor.execute(request("key-2", "content"), HttpStatus.CREATED, Probe.class, this::command);

        assertThatThrownBy(() -> executor.execute(request("key-2", "other content"), HttpStatus.CREATED, Probe.class,
                this::command)).isInstanceOf(IdempotencyKeyReusedException.class);
        assertThat(runs).hasValue(1);
    }

    @Test
    void aFailingCommandLeavesNoRecord() {
        assertThatThrownBy(() -> executor.execute(request("key-3", "content"), HttpStatus.CREATED, Probe.class,
                () -> {
                    throw new IllegalStateException("command failed");
                })).hasMessage("command failed");

        assertThat(jdbcClient.sql("SELECT count(*) FROM idempotency_records").query(Long.class).single()).isZero();
        assertThat(executor.execute(request("key-3", "content"), HttpStatus.CREATED, Probe.class, this::command)
                .replayed()).isFalse();
    }

    /** The claim must be the first write and lock of the transaction, so joining an open one is a bug. */
    @Test
    void refusesToJoinAnOpenTransaction() {
        TransactionTemplate outer = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> outer.executeWithoutResult(status -> executor.execute(request("key-4", "content"),
                HttpStatus.CREATED, Probe.class, this::command)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("must start its own transaction");
        assertThat(runs).hasValue(0);
    }

    private Probe command() {
        return new Probe("done", runs.incrementAndGet());
    }

    private IdempotentRequest request(String key, String content) {
        return new IdempotentRequest(IdempotencyScope.CREATE_RESERVATION, principalId, IdempotencyKey.parse(key),
                content);
    }

    record Probe(String name, int run) {
    }
}
