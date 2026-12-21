-- DB-003: catalog and campaign tables (DatabaseDesign.md §3.1 – §3.3).
-- Version 1 is reserved for users + Spring Session (DB-012, DatabaseDesign.md §7).
-- Timestamps come from the database clock (ADR-009); now()/CURRENT_TIMESTAMP are not used.

CREATE TABLE products (
    id          UUID          NOT NULL,
    sku         VARCHAR(64)   NOT NULL,
    name        VARCHAR(200)  NOT NULL,
    description TEXT          NULL,
    unit_price  NUMERIC(12,2) NOT NULL,
    currency    CHAR(3)       NOT NULL,
    status      VARCHAR(16)   NOT NULL,
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT clock_timestamp(),
    updated_at  TIMESTAMPTZ   NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT pk_products PRIMARY KEY (id),
    CONSTRAINT uq_products_sku UNIQUE (sku),
    CONSTRAINT ck_products_unit_price_non_negative CHECK (unit_price >= 0),
    -- ISO 4217 alphabetic code: exactly three upper-case letters.
    CONSTRAINT ck_products_currency_iso4217 CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT ck_products_status CHECK (status IN ('ACTIVE', 'INACTIVE', 'ARCHIVED'))
);

COMMENT ON TABLE products IS 'Catalog products. Never physically deleted; deactivated to preserve order history.';

CREATE TABLE campaigns (
    id         UUID         NOT NULL,
    name       VARCHAR(200) NOT NULL,
    starts_at  TIMESTAMPTZ  NOT NULL,
    ends_at    TIMESTAMPTZ  NOT NULL,
    status     VARCHAR(16)  NOT NULL,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ  NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT pk_campaigns PRIMARY KEY (id),
    CONSTRAINT ck_campaigns_time_range CHECK (ends_at > starts_at),
    CONSTRAINT ck_campaigns_status CHECK (status IN ('DRAFT', 'PUBLISHED', 'ENDED'))
);

COMMENT ON TABLE campaigns IS 'Flash-sale campaigns. Effective status (SCHEDULED/ACTIVE/ENDED) is derived from the time range, not stored.';

CREATE TABLE campaign_products (
    campaign_id               UUID          NOT NULL,
    product_id                UUID          NOT NULL,
    sale_price                NUMERIC(12,2) NOT NULL,
    max_quantity_per_customer INTEGER       NULL,
    created_at                TIMESTAMPTZ   NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT pk_campaign_products PRIMARY KEY (campaign_id, product_id),
    CONSTRAINT fk_campaign_products_campaign FOREIGN KEY (campaign_id) REFERENCES campaigns (id) ON DELETE RESTRICT,
    CONSTRAINT fk_campaign_products_product FOREIGN KEY (product_id) REFERENCES products (id) ON DELETE RESTRICT,
    CONSTRAINT ck_campaign_products_sale_price_non_negative CHECK (sale_price >= 0),
    CONSTRAINT ck_campaign_products_max_quantity_positive
        CHECK (max_quantity_per_customer IS NULL OR max_quantity_per_customer > 0)
);

COMMENT ON COLUMN campaign_products.max_quantity_per_customer IS 'NULL means no per-customer limit. Holds no stock of its own: stock is the product inventory balance.';
