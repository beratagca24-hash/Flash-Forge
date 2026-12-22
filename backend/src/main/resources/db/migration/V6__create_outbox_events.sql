-- DB-009: transactional outbox (DatabaseDesign.md §3.11, ADR-004, ADR-010).
-- aggregate_id is polymorphic and therefore has no foreign key. The event types are those of the catalog in
-- Architecture.md §6.9; a new type is added there first and then by a new migration.

CREATE TABLE outbox_events (
    id              UUID          NOT NULL,
    aggregate_type  VARCHAR(32)   NOT NULL,
    aggregate_id    UUID          NOT NULL,
    event_type      VARCHAR(64)   NOT NULL,
    schema_version  INTEGER       NOT NULL,
    payload         JSONB         NOT NULL,
    correlation_id  VARCHAR(64),
    status          VARCHAR(20)   NOT NULL,
    attempt_count   INTEGER       NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ   NOT NULL DEFAULT clock_timestamp(),
    locked_by       VARCHAR(100),
    locked_at       TIMESTAMPTZ,
    locked_until    TIMESTAMPTZ,
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT clock_timestamp(),
    updated_at      TIMESTAMPTZ   NOT NULL DEFAULT clock_timestamp(),
    processed_at    TIMESTAMPTZ,
    last_error      VARCHAR(1000),
    CONSTRAINT pk_outbox_events PRIMARY KEY (id),
    CONSTRAINT ck_outbox_events_aggregate_type
        CHECK (aggregate_type IN ('RESERVATION', 'ORDER', 'PAYMENT', 'INVENTORY')),
    CONSTRAINT ck_outbox_events_event_type CHECK (event_type IN (
        'ReservationCreated', 'ReservationExpired', 'OrderCreated', 'PaymentSucceeded', 'PaymentFailed',
        'PaymentVoided', 'PaymentOutcomeUnknown', 'InventoryAdjusted')),
    CONSTRAINT ck_outbox_events_status
        CHECK (status IN ('PENDING', 'PROCESSING', 'PROCESSED', 'RETRY_SCHEDULED', 'DEAD_LETTER')),
    CONSTRAINT ck_outbox_events_processing_is_leased CHECK (
        status <> 'PROCESSING' OR (locked_by IS NOT NULL AND locked_at IS NOT NULL AND locked_until IS NOT NULL)),
    CONSTRAINT ck_outbox_events_lease_complete CHECK (
        (locked_by IS NULL) = (locked_until IS NULL) AND (locked_by IS NULL) = (locked_at IS NULL)),
    CONSTRAINT ck_outbox_events_processed_at CHECK (status <> 'PROCESSED' OR processed_at IS NOT NULL)
);

CREATE INDEX ix_outbox_events_due ON outbox_events (next_attempt_at)
    WHERE status IN ('PENDING', 'RETRY_SCHEDULED');
CREATE INDEX ix_outbox_events_leased ON outbox_events (locked_until) WHERE status = 'PROCESSING';
CREATE INDEX ix_outbox_events_aggregate ON outbox_events (aggregate_type, aggregate_id);
