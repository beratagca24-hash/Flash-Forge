package com.flashforge.inventory.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.flashforge.inventory.domain.InsufficientStockException;
import com.flashforge.inventory.domain.ProductInventoryNotFoundException;
import com.flashforge.support.InvariantAssertions.StockSnapshot;
import com.flashforge.support.PostgresIntegrationTest;

/** INV-002 behaviour against PostgreSQL, single-threaded. Concurrency: {@link InventoryConcurrencyIT}. */
class InventoryServiceIT extends PostgresIntegrationTest {

    @Autowired
    private InventoryService inventoryService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void reservesStockForAnExistingProduct() {
        UUID productId = testData.createProductWithStock(10);

        inventoryService.reserve(productId, 3);

        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(10, 3));
    }

    @Test
    void reservesExactlyTheRemainingAvailableQuantity() {
        UUID productId = testData.createProductWithStock(5, 3);

        inventoryService.reserve(productId, 2);

        StockSnapshot stock = invariantAssertions.stockOf(productId);
        assertThat(stock).isEqualTo(new StockSnapshot(5, 5));
        assertThat(stock.available()).isZero();
    }

    @Test
    void rejectsReservationAboveAvailableQuantityAndLeavesStockUnchanged() {
        UUID productId = testData.createProductWithStock(5, 3);

        assertThatThrownBy(() -> inventoryService.reserve(productId, 3))
                .isInstanceOf(InsufficientStockException.class);

        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(5, 3));
    }

    @Test
    void rejectsReservationWhenNothingIsOnHand() {
        UUID productId = testData.createProductWithStock(0);

        assertThatThrownBy(() -> inventoryService.reserve(productId, 1))
                .isInstanceOf(InsufficientStockException.class);

        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(0, 0));
    }

    @Test
    void reportsUnknownProductAndCreatesNothing() {
        UUID unknownProductId = UUID.randomUUID();

        assertThatThrownBy(() -> inventoryService.reserve(unknownProductId, 1))
                .isInstanceOfSatisfying(ProductInventoryNotFoundException.class,
                        e -> assertThat(e.productId()).isEqualTo(unknownProductId));

        assertThat(jdbcClient.sql("SELECT count(*) FROM inventory").query(Long.class).single()).isZero();
    }

    @Test
    void reportsProductWithoutInventoryRowAsNotFound() {
        UUID productWithoutInventory = testData.createProduct();

        assertThatThrownBy(() -> inventoryService.reserve(productWithoutInventory, 1))
                .isInstanceOf(ProductInventoryNotFoundException.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void rejectsNonPositiveQuantityAndLeavesStockUnchanged(int quantity) {
        UUID productId = testData.createProductWithStock(10, 4);

        assertThatThrownBy(() -> inventoryService.reserve(productId, quantity))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(10, 4));
    }

    @Test
    void sequentialReservationsStopExactlyAtOnHandQuantity() {
        long onHand = 7;
        UUID productId = testData.createProductWithStock(onHand);

        int successfulReservations = 0;
        int rejectedReservations = 0;
        for (int attempt = 0; attempt < onHand + 3; attempt++) {
            try {
                inventoryService.reserve(productId, 1);
                successfulReservations++;
            } catch (InsufficientStockException expectedOnceExhausted) {
                rejectedReservations++;
            }
        }

        assertThat(successfulReservations).isEqualTo(onHand);
        assertThat(rejectedReservations).isEqualTo(3);
        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(onHand, onHand));
        invariantAssertions.assertNoInventoryRowViolatesStockBounds();
    }

    /** The release used by T3 (RES-004) gives reserved units back; on-hand stock does not change. */
    @Test
    void releasesReservedStock() {
        UUID productId = testData.createProductWithStock(10, 4);

        inventoryService.release(productId, 3);

        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(10, 1));
    }

    /** A release larger than the reserved quantity, or of an unknown product, matches no row and changes nothing. */
    @Test
    void refusesToReleaseMoreThanIsReservedAndLeavesStockUnchanged() {
        UUID productId = testData.createProductWithStock(10, 2);

        assertThatThrownBy(() -> inventoryService.release(productId, 3)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> inventoryService.release(UUID.randomUUID(), 1))
                .isInstanceOf(IllegalStateException.class);

        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(10, 2));
        invariantAssertions.assertNoInventoryRowViolatesStockBounds();
    }

    /** The sale of T4 (PAY-002): on-hand and reserved stock drop together; the available quantity is unchanged. */
    @Test
    void sellsReservedStock() {
        UUID productId = testData.createProductWithStock(10, 4);

        inventoryService.sell(productId, 3);

        StockSnapshot stock = invariantAssertions.stockOf(productId);
        assertThat(stock).isEqualTo(new StockSnapshot(7, 1));
        assertThat(stock.available()).isEqualTo(6);
    }

    /** A sale larger than the reserved quantity, or of an unknown product, matches no row and changes nothing. */
    @Test
    void refusesToSellMoreThanIsReservedAndLeavesStockUnchanged() {
        UUID productId = testData.createProductWithStock(10, 2);

        assertThatThrownBy(() -> inventoryService.sell(productId, 3)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> inventoryService.sell(UUID.randomUUID(), 1))
                .isInstanceOf(IllegalStateException.class);

        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(10, 2));
        invariantAssertions.assertNoInventoryRowViolatesStockBounds();
    }

    /**
     * The reservation joins an enclosing transaction (as the reservation use case will do in T1), so a
     * later failure in that transaction also undoes the stock change.
     */
    @Test
    void reservationIsRolledBackWithTheEnclosingTransaction() {
        UUID productId = testData.createProductWithStock(10);
        TransactionTemplate outer = new TransactionTemplate(transactionManager);
        outer.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);

        assertThatThrownBy(() -> outer.executeWithoutResult(status -> {
            inventoryService.reserve(productId, 4);
            throw new IllegalStateException("later step of the use case failed");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(invariantAssertions.stockOf(productId)).isEqualTo(new StockSnapshot(10, 0));
    }
}
