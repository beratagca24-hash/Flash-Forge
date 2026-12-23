package com.flashforge.inventory.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.flashforge.inventory.domain.StockLevel;

/**
 * JDBC access to the {@code inventory} table. This table is written only through JDBC (ADR-011);
 * no JPA entity maps it.
 *
 * <p>Methods do not open transactions themselves: they join the caller's transaction, whose boundary
 * is set in the application layer.
 */
@Repository
public class InventoryRepository {

    /*
     * Single conditional UPDATE (DatabaseDesign.md §3.4). The availability check and the increment are
     * one atomic statement, so there is no read-then-write window. Under READ COMMITTED, a concurrent
     * reservation on the same row waits for the row lock and PostgreSQL then re-evaluates the WHERE
     * clause against the newly committed values (EvalPlanQual). An update that would push
     * reserved_quantity above on_hand_quantity therefore matches zero rows instead of overselling.
     * The CHECK constraints on the table are the second line of defence.
     */
    private static final String RESERVE_SQL = """
            UPDATE inventory
               SET reserved_quantity = reserved_quantity + :quantity,
                   updated_at = clock_timestamp()
             WHERE product_id = :productId
               AND on_hand_quantity - reserved_quantity >= :quantity
            """;

    /*
     * The reverse of RESERVE_SQL: one conditional UPDATE. A release never makes stock unavailable, so the
     * only guard is that the row still holds at least the released quantity; the CHECK constraints are
     * again the second line of defence.
     */
    private static final String RELEASE_SQL = """
            UPDATE inventory
               SET reserved_quantity = reserved_quantity - :quantity,
                   updated_at = clock_timestamp()
             WHERE product_id = :productId
               AND reserved_quantity >= :quantity
            """;

    /*
     * The sale of reserved stock (T4, DatabaseDesign.md §3.4): both columns drop by the same quantity in one
     * statement, so the available quantity is unchanged and no other transaction can see half of it. The guard
     * reserved_quantity >= quantity also implies on_hand_quantity >= quantity (CHECK reserved <= on_hand).
     */
    private static final String SELL_SQL = """
            UPDATE inventory
               SET on_hand_quantity = on_hand_quantity - :quantity,
                   reserved_quantity = reserved_quantity - :quantity,
                   updated_at = clock_timestamp()
             WHERE product_id = :productId
               AND reserved_quantity >= :quantity
            """;

    /*
     * The Admin adjustment (INV-003, DatabaseDesign.md §3.4): one conditional UPDATE, so on_hand can never drop below
     * reserved, not even for a moment. A concurrent reservation or sale holding the row makes this statement wait;
     * PostgreSQL then re-evaluates the WHERE clause on the committed row (EvalPlanQual), so a reservation that
     * committed first is taken into account. reserved_quantity >= 0 makes the guard also keep on_hand >= 0.
     */
    private static final String ADJUST_SQL = """
            UPDATE inventory
               SET on_hand_quantity = on_hand_quantity + :delta,
                   updated_at = clock_timestamp()
             WHERE product_id = :productId
               AND on_hand_quantity + :delta >= reserved_quantity
            RETURNING product_id, on_hand_quantity, reserved_quantity, updated_at
            """;

    private static final String EXISTS_SQL = """
            SELECT EXISTS (SELECT 1 FROM inventory WHERE product_id = :productId)
            """;

    private static final String OPEN_SQL = """
            INSERT INTO inventory (product_id, on_hand_quantity, reserved_quantity)
            VALUES (:productId, 0, 0)
            """;

    private final JdbcClient jdbcClient;

    public InventoryRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /**
     * Atomically moves {@code quantity} units from available to reserved.
     *
     * @return {@code true} if the row was updated; {@code false} if the product has no inventory row
     *     or its available quantity is below {@code quantity}
     */
    public boolean tryReserve(UUID productId, int quantity) {
        int updatedRows = jdbcClient.sql(RESERVE_SQL)
                .param("productId", productId)
                .param("quantity", quantity)
                .update();
        if (updatedRows > 1) {
            // product_id is the primary key; more than one row means the schema no longer matches.
            throw new IllegalStateException("Reservation updated " + updatedRows + " inventory rows for " + productId);
        }
        return updatedRows == 1;
    }

    /**
     * Atomically moves {@code quantity} units from reserved back to available.
     *
     * @return {@code true} if the row was updated; {@code false} if the product has no inventory row or
     *     reserves fewer than {@code quantity} units
     */
    public boolean tryRelease(UUID productId, int quantity) {
        int updatedRows = jdbcClient.sql(RELEASE_SQL)
                .param("productId", productId)
                .param("quantity", quantity)
                .update();
        if (updatedRows > 1) {
            throw new IllegalStateException("Release updated " + updatedRows + " inventory rows for " + productId);
        }
        return updatedRows == 1;
    }

    /**
     * Atomically removes {@code quantity} sold units from both on-hand and reserved stock.
     *
     * @return {@code true} if the row was updated; {@code false} if the product has no inventory row or reserves
     *     fewer than {@code quantity} units
     */
    public boolean trySell(UUID productId, int quantity) {
        int updatedRows = jdbcClient.sql(SELL_SQL)
                .param("productId", productId)
                .param("quantity", quantity)
                .update();
        if (updatedRows > 1) {
            throw new IllegalStateException("Sale updated " + updatedRows + " inventory rows for " + productId);
        }
        return updatedRows == 1;
    }

    /**
     * Atomically adds {@code delta} (negative: removes) to the on-hand stock unless that would bring it below the
     * reserved quantity.
     *
     * @return the row after the change; empty if the product has no inventory row or the guard did not hold, in
     *     which case nothing changed
     */
    public Optional<StockLevel> tryAdjust(UUID productId, int delta) {
        List<StockLevel> rows = jdbcClient.sql(ADJUST_SQL)
                .param("productId", productId)
                .param("delta", delta)
                .query(InventoryRepository::stockLevel)
                .list();
        if (rows.size() > 1) {
            throw new IllegalStateException("Adjustment updated " + rows.size() + " inventory rows for " + productId);
        }
        return rows.stream().findFirst();
    }

    /** The empty inventory row of a new product. */
    public void open(UUID productId) {
        jdbcClient.sql(OPEN_SQL).param("productId", productId).update();
    }

    /**
     * Inventory rows are never deleted (FK {@code ON DELETE RESTRICT}, products are deactivated rather
     * than removed), so a negative answer cannot be invalidated by a concurrent transaction.
     */
    public boolean exists(UUID productId) {
        return jdbcClient.sql(EXISTS_SQL)
                .param("productId", productId)
                .query(Boolean.class)
                .single();
    }

    static StockLevel stockLevel(ResultSet rs, int rowNum) throws SQLException {
        return new StockLevel(rs.getObject("product_id", UUID.class), rs.getLong("on_hand_quantity"),
                rs.getLong("reserved_quantity"), rs.getObject("updated_at", OffsetDateTime.class).toInstant());
    }
}
