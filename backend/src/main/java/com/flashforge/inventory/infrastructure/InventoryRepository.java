package com.flashforge.inventory.infrastructure;

import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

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
}
