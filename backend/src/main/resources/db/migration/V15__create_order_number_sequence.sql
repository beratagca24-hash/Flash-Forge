-- ORD-001: source of the customer-facing order number (DatabaseDesign.md §3.7, ApiSpecification.md §4.7).
-- The order insert formats it as 'FF-' || <year of the database clock in UTC> || '-' || <value, zero-padded to at
-- least six digits>, e.g. FF-2026-000001. One sequence for all years: the value alone keeps numbers unique
-- (uq_orders_order_number stays the last safeguard), and nextval never waits for another transaction.
-- Values taken by rolled-back transactions are not reused, so the numbers may have gaps.

CREATE SEQUENCE order_number_seq AS BIGINT START WITH 1 INCREMENT BY 1 NO CYCLE OWNED BY orders.order_number;

COMMENT ON SEQUENCE order_number_seq IS
    'Numeric part of orders.order_number (FF-<year>-<at least six digits>); shared by all years, may have gaps.';
