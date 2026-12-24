package com.flashforge.catalog.api;

import java.util.UUID;

import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.flashforge.catalog.application.ProductDetailsView;
import com.flashforge.catalog.application.ProductListItemView;
import com.flashforge.catalog.application.ProductQueries;
import com.flashforge.shared.error.ErrorCode;
import com.flashforge.shared.openapi.ApiErrors;
import com.flashforge.shared.openapi.ListQuery;
import com.flashforge.shared.query.PageView;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The storefront catalog ({@code ApiSpecification.md} §4.1, §4.2, CAT-002). Public: {@code GET /api/v1/products/**}
 * needs no session (SEC-002). Only active products are listed or shown.
 */
@RestController
@RequestMapping("/api/v1/products")
class ProductController {

    private final ProductQueries queries;

    ProductController(ProductQueries queries) {
        this.queries = queries;
    }

    /** {@code 200} with one page of the active products; filter {@code q}, sort {@code name} (default) etc. */
    @GetMapping
    @ListQuery(definedBy = ProductQueries.class)
    @Parameter(name = "q", in = ParameterIn.QUERY, description = "A case-insensitive substring of the name or the SKU; "
            + "% and _ match only themselves.", schema = @Schema(type = "string", minLength = 1, maxLength = 100))
    PageView<ProductListItemView> list(@RequestParam MultiValueMap<String, String> query) {
        return queries.list(query);
    }

    /** {@code 200}; an unknown, inactive or archived product is {@code 404 PRODUCT_NOT_FOUND}. */
    @GetMapping("/{productId}")
    @ApiErrors(ErrorCode.PRODUCT_NOT_FOUND)
    ProductDetailsView get(@PathVariable UUID productId) {
        return queries.find(productId);
    }
}
