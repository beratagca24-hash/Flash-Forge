package com.flashforge.inventory.application;

import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.flashforge.inventory.domain.InsufficientStockException;
import com.flashforge.inventory.domain.ProductInventoryNotFoundException;
import com.flashforge.inventory.infrastructure.InventoryRepository;
import com.flashforge.shared.transaction.CommandTransaction;

/**
 * Inventory use cases exposed to other modules (ProjectRules §2: modules talk through application
 * services, not through each other's repositories).
 */
@Service
public class InventoryService {

    private final InventoryRepository inventoryRepository;

    public InventoryService(InventoryRepository inventoryRepository) {
        this.inventoryRepository = inventoryRepository;
    }

    /**
     * Creates the product's inventory row with no stock (CAT-001). Stock is added by adjustment (INV-003).
     * Joins the caller's transaction, so the product and its row are committed together.
     */
    @CommandTransaction
    public void openInventory(UUID productId) {
        inventoryRepository.open(Objects.requireNonNull(productId, "productId"));
    }

    /**
     * Reserves {@code quantity} units of the product's available stock (INV-002).
     *
     * <p>Runs in its own READ COMMITTED transaction when called directly. A caller that already has a
     * command transaction (the reservation use case, T1) joins it, so the stock change commits or
     * rolls back together with the rest of that use case.
     *
     * @throws IllegalArgumentException if {@code quantity} is not positive (caller bug; the API layer
     *     validates request input before reaching this point)
     * @throws ProductInventoryNotFoundException if the product has no inventory row
     * @throws InsufficientStockException if the available quantity is below {@code quantity}
     */
    @CommandTransaction
    public void reserve(UUID productId, int quantity) {
        Objects.requireNonNull(productId, "productId");
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive, was " + quantity);
        }
        if (inventoryRepository.tryReserve(productId, quantity)) {
            return;
        }
        // Zero rows updated: tell an unknown product apart from a real stock shortage.
        if (!inventoryRepository.exists(productId)) {
            throw new ProductInventoryNotFoundException(productId);
        }
        throw new InsufficientStockException(productId, quantity);
    }

    /**
     * Gives {@code quantity} reserved units of the product back to available stock: the inventory part of a
     * transition that ends a stock hold without a sale (T3, T5 and T7, {@code Architecture.md} §6.0).
     *
     * <p>Joins the caller's transaction, like {@link #reserve}. The caller has already passed its state gate,
     * so the release must hit exactly one row (§6.0, implementation rule 3). If it does not, the reserved
     * quantity no longer matches the reservations (invariant 5): this method throws and the caller's whole
     * transaction rolls back, the state change included.
     *
     * @throws IllegalArgumentException if {@code quantity} is not positive (caller bug)
     * @throws IllegalStateException if the product has no inventory row or reserves fewer than {@code quantity}
     *     units
     */
    @CommandTransaction
    public void release(UUID productId, int quantity) {
        Objects.requireNonNull(productId, "productId");
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive, was " + quantity);
        }
        if (!inventoryRepository.tryRelease(productId, quantity)) {
            throw new IllegalStateException("Releasing " + quantity + " units of product " + productId
                    + " matched no inventory row: the reserved quantity does not cover the reservation");
        }
    }

    /**
     * Sells {@code quantity} reserved units of the product: the inventory part of T4 ({@code Architecture.md} §6.0,
     * DatabaseDesign.md §3.4): {@code on_hand -= q} and {@code reserved -= q} in one conditional UPDATE; the
     * available quantity does not change.
     *
     * <p>Joins the caller's transaction, like {@link #release}. The caller has already passed its state gate, so
     * the sale must hit exactly one row (§6.0, implementation rule 3); otherwise this method throws and the caller's
     * whole transaction rolls back, the state change included.
     *
     * @throws IllegalArgumentException if {@code quantity} is not positive (caller bug)
     * @throws IllegalStateException if the product has no inventory row or reserves fewer than {@code quantity}
     *     units
     */
    @CommandTransaction
    public void sell(UUID productId, int quantity) {
        Objects.requireNonNull(productId, "productId");
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive, was " + quantity);
        }
        if (!inventoryRepository.trySell(productId, quantity)) {
            throw new IllegalStateException("Selling " + quantity + " units of product " + productId
                    + " matched no inventory row: the reserved quantity does not cover the reservation");
        }
    }
}
