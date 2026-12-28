package com.flashforge.catalog.infrastructure;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.flashforge.catalog.domain.Product;
import com.flashforge.catalog.domain.ProductLabel;
import com.flashforge.catalog.domain.ProductStatus;
import com.flashforge.catalog.domain.ProductSummary;
import com.flashforge.catalog.domain.SkuAlreadyExistsException;
import com.flashforge.shared.query.SqlStatusCounts;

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

    /** The labels of the given products, without a lock; unknown IDs are left out. */
    public List<ProductLabel> findLabels(Collection<UUID> productIds) {
        if (productIds.isEmpty()) {
            return List.of();
        }
        return jdbcClient.sql("SELECT id, sku, name, status FROM products WHERE id IN (:ids)")
                .param("ids", List.copyOf(productIds))
                .query((rs, rowNum) -> new ProductLabel(rs.getObject("id", UUID.class), rs.getString("sku"),
                        rs.getString("name"), ProductStatus.valueOf(rs.getString("status"))))
                .list();
    }

    /** How many products are in each status, without a lock. */
    public Map<ProductStatus, Long> countByStatus() {
        return SqlStatusCounts.of(jdbcClient, "products", ProductStatus.class);
    }
}
