package com.flashforge.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.flashforge.support.PostgresIntegrationTest;

/** DB-008: I-08, I-11 and I-12 at database level, with plain SQL. */
class IdempotencySchemaIT extends PostgresIntegrationTest {

    @Autowired
    private PlatformTransactionManager transactionManager;

    private UUID principalId;

    @BeforeEach
    void createPrincipal() {
        principalId = testData.createUser();
    }

    @Test
    void i08ThereIsNoStateColumn() {
        assertThat(jdbcClient.sql("""
                        SELECT column_name FROM information_schema.columns
                         WHERE table_schema = 'flashforge' AND table_name = 'idempotency_records'
                        """).query(String.class).list())
                .containsExactlyInAnyOrder("id", "scope", "principal_id", "idempotency_key", "request_hash",
                        "response_status", "response_body", "created_at", "expires_at");
    }

    @Test
    void i08AKeyIsUniquePerScopeAndPrincipal() {
        insertCompleted("CREATE_RESERVATION", principalId, "key-1");

        assertThatThrownBy(() -> insertCompleted("CREATE_RESERVATION", principalId, "key-1"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_idempotency_records_key");

        insertCompleted("CREATE_ORDER", principalId, "key-1");
        insertCompleted("CREATE_RESERVATION", testData.createUser(), "key-1");
    }

    @Test
    void i11CommittingARecordWithoutAResponseIsRejected() {
        assertThatThrownBy(() -> inTransaction(() -> insertClaim(UUID.randomUUID(), "key-1")))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("committed without a response");

        assertThat(count()).isZero();
    }

    @Test
    void i11AStatusWithoutABodyIsRejectedToo() {
        UUID id = UUID.randomUUID();

        assertThatThrownBy(() -> inTransaction(() -> {
            insertClaim(id, "key-1");
            jdbcClient.sql("UPDATE idempotency_records SET response_status = 201 WHERE id = :id")
                    .param("id", id).update();
        })).isInstanceOf(DataIntegrityViolationException.class);

        assertThat(count()).isZero();
    }

    /** The trigger sees the row as it is at commit, not as it was inserted. */
    @Test
    void i12CompletingTheRecordInTheSameTransactionCommits() {
        UUID id = UUID.randomUUID();

        inTransaction(() -> {
            insertClaim(id, "key-1");
            jdbcClient.sql("""
                            UPDATE idempotency_records
                               SET response_status = 201, response_body = CAST('{"ok":true}' AS jsonb)
                             WHERE id = :id
                            """)
                    .param("id", id).update();
        });

        assertThat(count()).isEqualTo(1);
    }

    @Test
    void anEmptyKeyAndAnUnknownPrincipalAreRejected() {
        assertThatThrownBy(() -> insertCompleted("CREATE_ORDER", principalId, ""))
                .hasMessageContaining("ck_idempotency_records_key_length");
        assertThatThrownBy(() -> insertCompleted("CREATE_ORDER", UUID.randomUUID(), "key-1"))
                .hasMessageContaining("fk_idempotency_records_principal");
    }

    private void inTransaction(Runnable work) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> work.run());
    }

    private void insertClaim(UUID id, String key) {
        jdbcClient.sql("""
                        INSERT INTO idempotency_records (id, scope, principal_id, idempotency_key, request_hash)
                        VALUES (:id, 'CREATE_RESERVATION', :principalId, :key, :hash)
                        """)
                .param("id", id)
                .param("principalId", principalId)
                .param("key", key)
                .param("hash", "a".repeat(64))
                .update();
    }

    private void insertCompleted(String scope, UUID principal, String key) {
        jdbcClient.sql("""
                        INSERT INTO idempotency_records (id, scope, principal_id, idempotency_key, request_hash,
                                                         response_status, response_body)
                        VALUES (:id, :scope, :principalId, :key, :hash, 201, CAST('{}' AS jsonb))
                        """)
                .param("id", UUID.randomUUID())
                .param("scope", scope)
                .param("principalId", principal)
                .param("key", key)
                .param("hash", "a".repeat(64))
                .update();
    }

    private long count() {
        return jdbcClient.sql("SELECT count(*) FROM idempotency_records").query(Long.class).single();
    }
}
