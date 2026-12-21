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
     * Reserves {@code quantity} units of the product's available stock (INV-002).
     *
     * <p>Runs in its own READ COMMITTED transaction when called directly. A caller that already has a
     * command transaction (later: the reservation use case, T1) joins it, so the stock change commits or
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
}
