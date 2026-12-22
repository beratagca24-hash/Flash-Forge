package com.flashforge.catalog.application;

import java.math.BigDecimal;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.flashforge.campaign.application.CampaignOffers;
import com.flashforge.catalog.domain.Product;
import com.flashforge.catalog.domain.ProductNotFoundException;
import com.flashforge.catalog.domain.ProductStatus;
import com.flashforge.catalog.infrastructure.ProductRepository;
import com.flashforge.inventory.application.InventoryService;
import com.flashforge.shared.error.InvalidRequestException;
import com.flashforge.shared.transaction.CommandTransaction;

/** Admin use cases for products (CAT-001). */
@Service
public class ProductAdministration {

    private final ProductRepository products;
    private final InventoryService inventory;
    private final CampaignOffers campaignOffers;

    public ProductAdministration(ProductRepository products, InventoryService inventory,
            CampaignOffers campaignOffers) {
        this.products = products;
        this.inventory = inventory;
        this.campaignOffers = campaignOffers;
    }

    /** The product and its empty inventory row, both or neither. */
    @CommandTransaction
    public ProductView create(NewProduct command) {
        Product product = Product.create(command.sku(), command.name(), command.description(), command.unitPrice(),
                command.currency());
        products.add(product);
        inventory.openInventory(product.id());
        return ProductView.of(product);
    }

    /**
     * Changes the given fields; {@code null} leaves a field as it is. The row stays locked until commit, so
     * the price check below cannot interleave with another change of the same product.
     */
    @CommandTransaction
    public ProductView update(UUID productId, ProductChanges changes) {
        Product product = products.findForUpdate(productId).orElseThrow(() -> new ProductNotFoundException(productId));
        if (changes.name() != null) {
            product.rename(changes.name());
        }
        if (changes.description() != null) {
            product.describe(changes.description());
        }
        if (changes.status() != null) {
            product.changeStatus(changes.status());
        }
        if (changes.unitPrice() != null) {
            product.reprice(changes.unitPrice());
            campaignOffers.highestSalePriceInOpenCampaigns(productId)
                    .filter(salePrice -> product.unitPrice().compareTo(salePrice) < 0)
                    .ifPresent(salePrice -> {
                        throw new InvalidRequestException(
                                "unitPrice must not be below the sale price of a campaign that has not ended");
                    });
        }
        return ProductView.of(product);
    }

    public record NewProduct(String sku, String name, String description, BigDecimal unitPrice, String currency) {
    }

    public record ProductChanges(String name, String description, BigDecimal unitPrice, ProductStatus status) {
    }

    public record ProductView(UUID id, String sku, String name, String description, BigDecimal unitPrice,
            String currency, ProductStatus status) {

        static ProductView of(Product product) {
            return new ProductView(product.id(), product.sku(), product.name(), product.description(),
                    product.unitPrice(), product.currency(), product.status());
        }
    }
}
