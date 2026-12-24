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
import com.flashforge.shared.error.ErrorCode;
import com.flashforge.shared.openapi.ApiCreated;
import com.flashforge.shared.openapi.ApiErrors;
import com.flashforge.shared.transaction.TransientDbRetryExecutor;

import io.swagger.v3.oas.annotations.media.Schema;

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
    @ApiCreated(location = "/api/v1/products/{productId}")
    @ApiErrors(ErrorCode.PRODUCT_SKU_ALREADY_EXISTS)
    ResponseEntity<ProductResponse> create(@RequestBody CreateProductRequest request) {
        ProductView product = retryExecutor.call(() -> administration.create(new NewProduct(request.sku(),
                request.name(), request.description(), request.unitPrice(), request.currency())));
        return ResponseEntity.created(URI.create("/api/v1/products/" + product.id()))
                .body(ProductResponse.of(product));
    }

    @PatchMapping("/{productId}")
    @ApiErrors({ErrorCode.PRODUCT_NOT_FOUND})
    ProductResponse update(@PathVariable UUID productId, @RequestBody UpdateProductRequest request) {
        return ProductResponse.of(retryExecutor.call(() -> administration.update(productId,
                new ProductChanges(request.name(), request.description(), request.unitPrice(), request.status()))));
    }

    /** {@code ApiSpecification.md} §5.1; text is trimmed before the length check. */
    record CreateProductRequest(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minLength = 1, maxLength = 64,
                    description = "Unique; never changes.") String sku,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minLength = 1, maxLength = 200) String name,
            @Schema(description = "Optional; empty means none.") String description,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "Regular price, >= 0, at most 2 decimal places and 10 integer digits.")
            BigDecimal unitPrice,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, pattern = "^[A-Z]{3}$", example = "TRY",
                    description = "ISO 4217 code known to the JDK; never changes.") String currency) {
    }

    /**
     * Fields left out stay as they are; {@code sku} and {@code currency} cannot change. A {@code unitPrice} below the
     * sale price of a campaign that has not ended is {@code 400 VALIDATION_FAILED}.
     */
    record UpdateProductRequest(@Schema(minLength = 1, maxLength = 200) String name,
            @Schema(description = "An empty value removes the description.") String description,
            @Schema(description = ">= 0, at most 2 decimal places and 10 integer digits.") BigDecimal unitPrice,
            ProductStatus status) {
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
