package com.flashforge.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.dao.DataIntegrityViolationException;

import com.flashforge.support.PostgresIntegrationTest;

/** DB-010: the operations that have to be auditable can be recorded. */
class AuditLogSchemaIT extends PostgresIntegrationTest {

    @ParameterizedTest
    @CsvSource({
            "INVENTORY_ADJUSTED, INVENTORY",
            "PAYMENT_RECONCILE_TRIGGERED, PAYMENT",
            "OUTBOX_EVENT_REPLAYED, OUTBOX_EVENT",
            "CAMPAIGN_ENDED, CAMPAIGN"})
    void recordsAnOperationOfAUser(String action, String entityType) {
        insert(testData.createUser(), action, entityType);

        assertThat(count()).isEqualTo(1);
    }

    @Test
    void recordsAnOperationOfTheSystemWithoutAnActor() {
        insert(null, "CAMPAIGN_ENDED", "CAMPAIGN");

        assertThat(count()).isEqualTo(1);
    }

    @Test
    void rejectsAnUnknownActor() {
        assertThatThrownBy(() -> insert(UUID.randomUUID(), "CAMPAIGN_ENDED", "CAMPAIGN"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("fk_audit_logs_actor");
    }

    private void insert(UUID actor, String action, String entityType) {
        jdbcClient.sql("""
                        INSERT INTO audit_logs (id, actor_user_id, action, entity_type, entity_id, reason, metadata)
                        VALUES (:id, :actor, :action, :entityType, :entityId, 'test', CAST('{}' AS jsonb))
                        """)
                .param("id", UUID.randomUUID())
                .param("actor", actor)
                .param("action", action)
                .param("entityType", entityType)
                .param("entityId", UUID.randomUUID())
                .update();
    }

    private long count() {
        return jdbcClient.sql("SELECT count(*) FROM audit_logs").query(Long.class).single();
    }
}
