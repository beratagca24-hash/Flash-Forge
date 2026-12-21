-- DB-004: inventory and its stock invariants (DatabaseDesign.md §3.4).
-- Available quantity = on_hand_quantity - reserved_quantity; it is derived, never stored.
-- No version column: the table is written only through JDBC with conditional atomic UPDATEs (ADR-011).

CREATE TABLE inventory (
    product_id        UUID        NOT NULL,
    on_hand_quantity  BIGINT      NOT NULL,
    reserved_quantity BIGINT      NOT NULL DEFAULT 0,
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT pk_inventory PRIMARY KEY (product_id),
    CONSTRAINT fk_inventory_product FOREIGN KEY (product_id) REFERENCES products (id) ON DELETE RESTRICT,
    CONSTRAINT ck_inventory_on_hand_non_negative CHECK (on_hand_quantity >= 0),
    CONSTRAINT ck_inventory_reserved_non_negative CHECK (reserved_quantity >= 0),
    CONSTRAINT ck_inventory_reserved_within_on_hand CHECK (reserved_quantity <= on_hand_quantity)
);

COMMENT ON TABLE inventory IS 'Single source of truth for stock (ADR-003). Reservations move units from available to reserved_quantity.';
