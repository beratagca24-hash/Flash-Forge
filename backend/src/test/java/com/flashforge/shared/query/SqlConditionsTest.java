package com.flashforge.shared.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/** SQL clauses of the admin lists are built only from code fragments; values are bound (OPS-001). */
class SqlConditionsTest {

    private enum Status {
        OPEN
    }

    private static final Map<String, String> COLUMNS = Map.of("createdAt", "r.created_at");

    @Test
    void noConditionsMeansNoWhereClause() {
        SqlConditions conditions = new SqlConditions();

        assertThat(conditions.where()).isEmpty();
        assertThat(conditions.parameters()).isEmpty();
    }

    @Test
    void conditionsAreJoinedWithAndAndTheirValuesBound() {
        UUID id = UUID.randomUUID();
        Instant from = Instant.parse("2026-12-23T09:00:00Z");
        SqlConditions conditions = new SqlConditions()
                .add("r.status = :status", "status", Status.OPEN)
                .add("r.id = :id", "id", id)
                .add("r.created_at >= :from", "from", from);

        assertThat(conditions.where()).isEqualTo(" WHERE r.status = :status AND r.id = :id AND r.created_at >= :from");
        assertThat(conditions.parameters()).containsExactly(Map.entry("status", "OPEN"), Map.entry("id", id),
                Map.entry("from", OffsetDateTime.of(2026, 12, 23, 9, 0, 0, 0, ZoneOffset.UTC)));
    }

    @Test
    void aParameterIsBoundOnce() {
        SqlConditions conditions = new SqlConditions().add("a = :x", "x", 1);

        assertThatThrownBy(() -> conditions.add("b = :x", "x", 2)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theOrderUsesTheAllowlistedColumnAndAUniqueTieBreaker() {
        assertThat(SqlConditions.orderBy(SortOrder.descending("createdAt"), COLUMNS, "r.id"))
                .isEqualTo(" ORDER BY r.created_at DESC, r.id ASC");
        assertThat(SqlConditions.orderBy(SortOrder.ascending("createdAt"), COLUMNS, "r.id"))
                .isEqualTo(" ORDER BY r.created_at ASC, r.id ASC");
    }

    @Test
    void aSortFieldWithoutColumnIsRefused() {
        assertThatThrownBy(() -> SqlConditions.orderBy(SortOrder.ascending("r.created_at; DROP TABLE x"), COLUMNS,
                "r.id")).isInstanceOf(IllegalArgumentException.class);
    }
}
