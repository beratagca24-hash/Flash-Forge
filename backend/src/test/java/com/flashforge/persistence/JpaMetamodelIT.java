package com.flashforge.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.flashforge.support.PostgresIntegrationTest;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Table;

/** D-08: JPA maps only the tables that ADR-011 §3 allows it to write. */
class JpaMetamodelIT extends PostgresIntegrationTest {

    private static final Set<String> JPA_TABLES = Set.of("products", "campaigns", "campaign_products", "users");

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Test
    void d08NoEntityMapsATableReservedForJdbc() {
        List<String> mappedTables = entityManagerFactory.getMetamodel().getEntities().stream()
                .map(entity -> entity.getJavaType().getAnnotation(Table.class))
                .map(table -> table == null ? "<no @Table>" : table.name())
                .toList();

        assertThat(mappedTables).isNotEmpty().allMatch(JPA_TABLES::contains);
    }
}
