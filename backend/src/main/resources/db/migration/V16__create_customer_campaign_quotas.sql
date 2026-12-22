-- CAM-003: per-customer campaign limit (DatabaseDesign.md §3.13, Architecture.md §6.0 invariant 6).
-- Written through JDBC only. Timestamps come from the database clock (ADR-009).
--
-- held_quantity is the quantity of the customer's ACTIVE, PAYMENT_PENDING and CONFIRMED reservations of the product
-- in the campaign. T1 adds to it with a conditional upsert (refused above campaign_products.max_quantity_per_customer),
-- T3, T5 and T7 subtract from it in the transaction that releases the stock, T4 leaves it unchanged (a purchase keeps
-- counting). Rows are kept for offers without a limit as well, so that a limit set or removed later starts from the
-- real holdings (CAM-003 decision, DatabaseDesign.md §3.13).

CREATE TABLE customer_campaign_quotas (
    campaign_id   UUID        NOT NULL,
    product_id    UUID        NOT NULL,
    customer_id   UUID        NOT NULL,
    held_quantity BIGINT      NOT NULL,
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT pk_customer_campaign_quotas PRIMARY KEY (campaign_id, product_id, customer_id),
    CONSTRAINT fk_customer_campaign_quotas_campaign FOREIGN KEY (campaign_id) REFERENCES campaigns (id) ON DELETE RESTRICT,
    CONSTRAINT fk_customer_campaign_quotas_product FOREIGN KEY (product_id) REFERENCES products (id) ON DELETE RESTRICT,
    CONSTRAINT fk_customer_campaign_quotas_customer FOREIGN KEY (customer_id) REFERENCES users (id) ON DELETE RESTRICT,
    CONSTRAINT ck_customer_campaign_quotas_held_quantity_non_negative CHECK (held_quantity >= 0)
);

COMMENT ON COLUMN customer_campaign_quotas.held_quantity IS
    'Sum of the quantities of the customer''s ACTIVE, PAYMENT_PENDING and CONFIRMED reservations of the product in the campaign.';

-- Reservations that exist before this migration (a database that already took reservations) count from the start,
-- so the first release of one of them finds its quantity here (Architecture.md §6.0, implementation rule 3).
INSERT INTO customer_campaign_quotas (campaign_id, product_id, customer_id, held_quantity)
SELECT r.campaign_id, ri.product_id, r.customer_id, sum(ri.quantity)
  FROM reservations r
  JOIN reservation_items ri ON ri.reservation_id = r.id
 WHERE r.status IN ('ACTIVE', 'PAYMENT_PENDING', 'CONFIRMED')
 GROUP BY r.campaign_id, ri.product_id, r.customer_id;
