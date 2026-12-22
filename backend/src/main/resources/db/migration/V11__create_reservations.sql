-- DB-005: reservations and reservation items (DatabaseDesign.md §3.5, §3.6; status set from Architecture.md §6.0).
-- Written through JDBC only. Timestamps come from the database clock (ADR-009).

CREATE TABLE reservations (
    id             UUID        NOT NULL,
    customer_id    UUID        NOT NULL,
    campaign_id    UUID        NOT NULL,
    status         VARCHAR(20) NOT NULL,
    expires_at     TIMESTAMPTZ NOT NULL,
    correlation_id VARCHAR(64) NULL,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT pk_reservations PRIMARY KEY (id),
    CONSTRAINT fk_reservations_customer FOREIGN KEY (customer_id) REFERENCES users (id) ON DELETE RESTRICT,
    CONSTRAINT fk_reservations_campaign FOREIGN KEY (campaign_id) REFERENCES campaigns (id) ON DELETE RESTRICT,
    CONSTRAINT ck_reservations_status
        CHECK (status IN ('ACTIVE', 'PAYMENT_PENDING', 'CONFIRMED', 'EXPIRED', 'RELEASED'))
);

COMMENT ON COLUMN reservations.expires_at IS 'clock_timestamp() + ttl at creation. Meaningful only while the status is ACTIVE.';

-- Expiry scan (transition T3) reads only ACTIVE rows.
CREATE INDEX ix_reservations_active_expires_at ON reservations (expires_at) WHERE status = 'ACTIVE';
-- Customer reservation list.
CREATE INDEX ix_reservations_customer_created_at ON reservations (customer_id, created_at DESC);
-- Foreign key lookups from the campaign side (RESTRICT checks, per-customer quota).
CREATE INDEX ix_reservations_campaign ON reservations (campaign_id);

CREATE TRIGGER reservations_set_updated_at
    BEFORE UPDATE ON reservations
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TABLE reservation_items (
    id             UUID          NOT NULL,
    reservation_id UUID          NOT NULL,
    product_id     UUID          NOT NULL,
    quantity       INTEGER       NOT NULL,
    unit_price     NUMERIC(12,2) NOT NULL,
    currency       CHAR(3)       NOT NULL,
    CONSTRAINT pk_reservation_items PRIMARY KEY (id),
    -- MVP: one product per reservation. Drop this constraint to allow multi-product reservations.
    CONSTRAINT uq_reservation_items_reservation UNIQUE (reservation_id),
    CONSTRAINT fk_reservation_items_reservation FOREIGN KEY (reservation_id) REFERENCES reservations (id) ON DELETE RESTRICT,
    CONSTRAINT fk_reservation_items_product FOREIGN KEY (product_id) REFERENCES products (id) ON DELETE RESTRICT,
    -- The upper bound is configurable (flashforge.reservation.max-quantity) and checked by the application.
    CONSTRAINT ck_reservation_items_quantity_positive CHECK (quantity >= 1),
    CONSTRAINT ck_reservation_items_unit_price_positive CHECK (unit_price > 0),
    CONSTRAINT ck_reservation_items_currency_iso4217 CHECK (currency ~ '^[A-Z]{3}$')
);

COMMENT ON COLUMN reservation_items.unit_price IS 'Snapshot of the campaign sale price at reservation time; never updated afterwards.';

CREATE INDEX ix_reservation_items_product ON reservation_items (product_id);
