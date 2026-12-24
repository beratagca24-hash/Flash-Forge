package com.flashforge.inventory.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.flashforge.inventory.domain.InsufficientStockException;
import com.flashforge.inventory.domain.ProductInventoryNotFoundException;
import com.flashforge.inventory.infrastructure.InventoryRepository;
import com.flashforge.support.ObservedMeters;

/**
 * Unit tests for the decision logic around the atomic UPDATE: input validation and how a zero-row
 * result is classified. The UPDATE's concurrency behaviour itself is only meaningful against
 * PostgreSQL and is covered by {@code InventoryServiceIT} and {@code InventoryConcurrencyIT}.
 */
class InventoryServiceTest {

    private static final UUID PRODUCT_ID = UUID.fromString("7d1f2c3a-0000-4000-8000-000000000001");

    private InventoryRepository repository;
    private ObservedMeters observed;
    private InventoryService service;

    @BeforeEach
    void setUp() {
        repository = mock(InventoryRepository.class);
        observed = new ObservedMeters();
        service = new InventoryService(repository, observed.observations());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, Integer.MIN_VALUE})
    void rejectsNonPositiveQuantityWithoutTouchingTheDatabase(int quantity) {
        assertThatThrownBy(() -> service.reserve(PRODUCT_ID, quantity))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("quantity must be positive");
        verifyNoInteractions(repository);
    }

    @Test
    void rejectsNullProductIdWithoutTouchingTheDatabase() {
        assertThatThrownBy(() -> service.reserve(null, 1)).isInstanceOf(NullPointerException.class);
        verifyNoInteractions(repository);
    }

    @Test
    void succeedsWhenTheConditionalUpdateMatchesTheRow() {
        when(repository.tryReserve(PRODUCT_ID, 2)).thenReturn(true);

        assertThatCode(() -> service.reserve(PRODUCT_ID, 2)).doesNotThrowAnyException();
        verify(repository, never()).exists(PRODUCT_ID);
        assertThat(observed.count(InventoryService.RESERVE_OBSERVATION, "outcome", "reserved", "error", "none"))
                .isEqualTo(1);
    }

    @Test
    void reportsInsufficientStockWhenTheProductExists() {
        when(repository.tryReserve(PRODUCT_ID, 3)).thenReturn(false);
        when(repository.exists(PRODUCT_ID)).thenReturn(true);

        assertThatThrownBy(() -> service.reserve(PRODUCT_ID, 3))
                .isInstanceOfSatisfying(InsufficientStockException.class, e -> {
                    assertThat(e.code()).isEqualTo("INSUFFICIENT_STOCK");
                    assertThat(e.productId()).isEqualTo(PRODUCT_ID);
                    assertThat(e.requestedQuantity()).isEqualTo(3);
                });
        // An expected refusal: counted under its own outcome, not as an error of the span.
        assertThat(observed.count(InventoryService.RESERVE_OBSERVATION, "outcome", "insufficient_stock", "error",
                "none")).isEqualTo(1);
        assertThat(observed.count(InventoryService.RESERVE_OBSERVATION, "outcome", "reserved")).isZero();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, Integer.MIN_VALUE})
    void releaseRejectsNonPositiveQuantityWithoutTouchingTheDatabase(int quantity) {
        assertThatThrownBy(() -> service.release(PRODUCT_ID, quantity))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("quantity must be positive");
        verifyNoInteractions(repository);
    }

    @Test
    void releaseSucceedsWhenTheConditionalUpdateMatchesTheRow() {
        when(repository.tryRelease(PRODUCT_ID, 2)).thenReturn(true);

        assertThatCode(() -> service.release(PRODUCT_ID, 2)).doesNotThrowAnyException();
    }

    /** Architecture.md §6.0 rule 3: after the state gate, a release that matches no row is an invariant breach. */
    @Test
    void releaseFailsWhenTheConditionalUpdateMatchesNoRow() {
        when(repository.tryRelease(PRODUCT_ID, 2)).thenReturn(false);

        assertThatThrownBy(() -> service.release(PRODUCT_ID, 2))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(PRODUCT_ID.toString());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, Integer.MIN_VALUE})
    void sellRejectsNonPositiveQuantityWithoutTouchingTheDatabase(int quantity) {
        assertThatThrownBy(() -> service.sell(PRODUCT_ID, quantity))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("quantity must be positive");
        verifyNoInteractions(repository);
    }

    @Test
    void sellSucceedsWhenTheConditionalUpdateMatchesTheRow() {
        when(repository.trySell(PRODUCT_ID, 2)).thenReturn(true);

        assertThatCode(() -> service.sell(PRODUCT_ID, 2)).doesNotThrowAnyException();
    }

    /** Architecture.md §6.0 rule 3: after the state gate (T4), a sale that matches no row is an invariant breach. */
    @Test
    void sellFailsWhenTheConditionalUpdateMatchesNoRow() {
        when(repository.trySell(PRODUCT_ID, 2)).thenReturn(false);

        assertThatThrownBy(() -> service.sell(PRODUCT_ID, 2))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(PRODUCT_ID.toString());
    }

    @Test
    void reportsProductNotFoundWhenNoInventoryRowExists() {
        when(repository.tryReserve(PRODUCT_ID, 1)).thenReturn(false);
        when(repository.exists(PRODUCT_ID)).thenReturn(false);

        assertThatThrownBy(() -> service.reserve(PRODUCT_ID, 1))
                .isInstanceOfSatisfying(ProductInventoryNotFoundException.class, e -> {
                    assertThat(e.code()).isEqualTo("PRODUCT_NOT_FOUND");
                    assertThat(e.productId()).isEqualTo(PRODUCT_ID);
                });
    }
}
