package com.flashforge.catalog.api;

import java.math.BigDecimal;
import java.net.URI;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.flashforge.catalog.application.ProductAdministration;
import com.flashforge.catalog.application.ProductAdministration.NewProduct;
import com.flashforge.catalog.application.ProductAdministration.ProductChanges;
import com.flashforge.catalog.application.ProductAdministration.ProductView;
import com.flashforge.catalog.domain.ProductStatus;
import com.flashforge.shared.transaction.TransientDbRetryExecutor;

/** {@code POST /admin/products} and {@code PATCH /admin/products/{id}} ({@code ApiSpecification.md} §5). */
@RestController
@RequestMapping("/api/v1/admin/products")
class AdminProductController {

    private final ProductAdministration administration;
    private final TransientDbRetryExecutor retryExecutor;

    AdminProductController(ProductAdministration administration, TransientDbRetryExecutor retryExecutor) {
        this.administration = administration;
        this.retryExecutor = retryExecutor;
    }

    @PostMapping
    ResponseEntity<ProductResponse> create(@RequestBody CreateProductRequest request) {
        ProductView product = retryExecutor.call(() -> administration.create(new NewProduct(request.sku(),
                request.name(), request.description(), request.unitPrice(), request.currency())));
        return ResponseEntity.created(URI.create("/api/v1/products/" + product.id()))
                .body(ProductResponse.of(product));
    }

    @PatchMapping("/{productId}")
    ProductResponse update(@PathVariable UUID productId, @RequestBody UpdateProductRequest request) {
        return ProductResponse.of(retryExecutor.call(() -> administration.update(productId,
                new ProductChanges(request.name(), request.description(), request.unitPrice(), request.status()))));
    }

    record CreateProductRequest(String sku, String name, String description, BigDecimal unitPrice,
            String currency) {
    }

    record UpdateProductRequest(String name, String description, BigDecimal unitPrice, ProductStatus status) {
    }

    /** Money as a string, so that no client turns it into a binary floating-point number. */
    record ProductResponse(UUID id, String sku, String name, String description,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal unitPrice, String currency,
            ProductStatus status) {

        static ProductResponse of(ProductView product) {
            return new ProductResponse(product.id(), product.sku(), product.name(), product.description(),
                    product.unitPrice(), product.currency(), product.status());
        }
    }
}
