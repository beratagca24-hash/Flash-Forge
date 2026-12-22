package com.flashforge.catalog.domain;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.flashforge.shared.error.InvalidRequestException;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A catalog product ({@code DatabaseDesign.md} §3.1). Written through JPA (ADR-011). The SKU and the currency
 * do not change after creation: campaign sale prices are stored without a currency and use the product's.
 * {@code created_at} and {@code updated_at} are set by the database and not mapped.
 */
@Entity
@Table(name = "products")
public class Product {

    private static final int SKU_MAX = 64;
    private static final int NAME_MAX = 200;
    /** NUMERIC(12,2). */
    private static final int PRICE_INTEGER_DIGITS = 10;
    private static final int PRICE_SCALE = 2;

    @Id
    private UUID id;

    @Column(nullable = false, updatable = false, length = SKU_MAX)
    private String sku;

    @Column(nullable = false, length = NAME_MAX)
    private String name;

    @Column(columnDefinition = "text")
    private String description;

    @Column(name = "unit_price", nullable = false, precision = 12, scale = 2)
    private BigDecimal unitPrice;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, updatable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ProductStatus status;

    protected Product() {
    }

    private Product(UUID id, String sku, String name, String description, BigDecimal unitPrice, String currency) {
        this.id = id;
        this.sku = sku;
        this.name = name;
        this.description = description;
        this.unitPrice = unitPrice;
        this.currency = currency;
        this.status = ProductStatus.ACTIVE;
    }

    /** A new, active product. @throws InvalidRequestException if a value breaks a rule */
    public static Product create(String sku, String name, String description, BigDecimal unitPrice,
            String currency) {
        return new Product(UUID.randomUUID(), requireText("sku", sku, SKU_MAX), requireText("name", name, NAME_MAX),
                normalizeDescription(description), requirePrice(unitPrice), requireCurrency(currency));
    }

    public void rename(String newName) {
        name = requireText("name", newName, NAME_MAX);
    }

    /** An empty description removes it. */
    public void describe(String newDescription) {
        description = normalizeDescription(newDescription);
    }

    public void reprice(BigDecimal newUnitPrice) {
        unitPrice = requirePrice(newUnitPrice);
    }

    public void changeStatus(ProductStatus newStatus) {
        if (newStatus == null) {
            throw new InvalidRequestException("status is required");
        }
        status = newStatus;
    }

    public UUID id() {
        return id;
    }

    public String sku() {
        return sku;
    }

    public String name() {
        return name;
    }

    public String description() {
        return description;
    }

    public BigDecimal unitPrice() {
        return unitPrice;
    }

    public String currency() {
        return currency;
    }

    public ProductStatus status() {
        return status;
    }

    private static String requireText(String field, String value, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new InvalidRequestException(field + " is required");
        }
        String trimmed = value.strip();
        if (trimmed.length() > maxLength) {
            throw new InvalidRequestException(field + " must be at most " + maxLength + " characters");
        }
        return trimmed;
    }

    private static String normalizeDescription(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static BigDecimal requirePrice(BigDecimal value) {
        if (value == null) {
            throw new InvalidRequestException("unitPrice is required");
        }
        if (value.signum() < 0) {
            throw new InvalidRequestException("unitPrice must not be negative");
        }
        BigDecimal stripped = value.stripTrailingZeros();
        if (Math.max(stripped.scale(), 0) > PRICE_SCALE) {
            throw new InvalidRequestException("unitPrice must have at most " + PRICE_SCALE + " decimal places");
        }
        if (stripped.precision() - stripped.scale() > PRICE_INTEGER_DIGITS) {
            throw new InvalidRequestException("unitPrice is too large");
        }
        return value.setScale(PRICE_SCALE);
    }

    /** A three-letter ISO 4217 code that the JDK knows, such as {@code TRY}. */
    private static String requireCurrency(String value) {
        if (value == null || !value.matches("[A-Z]{3}")) {
            throw new InvalidRequestException("currency must be a three-letter ISO 4217 code");
        }
        boolean known = Currency.getAvailableCurrencies().stream()
                .anyMatch(currency -> currency.getCurrencyCode().equals(value));
        if (!known) {
            throw new InvalidRequestException("currency must be a three-letter ISO 4217 code");
        }
        return value;
    }
}
