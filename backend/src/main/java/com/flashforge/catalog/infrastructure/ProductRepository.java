package com.flashforge.catalog.infrastructure;

import java.util.Optional;
import java.util.UUID;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.flashforge.catalog.domain.Product;
import com.flashforge.catalog.domain.ProductStatus;
import com.flashforge.catalog.domain.ProductSummary;
import com.flashforge.catalog.domain.SkuAlreadyExistsException;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;

/** JPA access to {@code products}; joins the caller's transaction. */
@Repository
public class ProductRepository {

    @PersistenceContext
    private EntityManager entityManager;

    private final JdbcClient jdbcClient;

    public ProductRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /**
     * Inserts the product at once (flush), so that JDBC statements later in the same transaction, such as
     * the inventory row with its foreign key, see it (ADR-011 §3).
     */
    public void add(Product product) {
        entityManager.persist(product);
        try {
            entityManager.flush();
        } catch (ConstraintViolationException violation) {
            if ("uq_products_sku".equals(violation.getConstraintName())) {
                throw new SkuAlreadyExistsException(product.sku());
            }
            throw violation;
        }
    }

    /** Reads and locks the row ({@code FOR UPDATE}) for the rest of the transaction. */
    public Optional<Product> findForUpdate(UUID productId) {
        return Optional.ofNullable(entityManager.find(Product.class, productId, LockModeType.PESSIMISTIC_WRITE));
    }

    /**
     * The fields a sale needs, without a lock. A plain SQL read: the hot reservation path does not need a
     * managed entity.
     */
    public Optional<ProductSummary> findSummary(UUID productId) {
        return jdbcClient.sql("SELECT currency, status FROM products WHERE id = :id")
                .param("id", productId)
                .query((rs, rowNum) -> new ProductSummary(productId, rs.getString("currency"),
                        ProductStatus.valueOf(rs.getString("status"))))
                .optional();
    }
}
