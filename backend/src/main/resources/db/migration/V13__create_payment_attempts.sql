-- DB-007: payment attempts (DatabaseDesign.md §3.9; status set from Architecture.md §6.0; dispatch columns from
-- §6.3 and §6.5; reconciliation and lease columns from §6.6 and ADR-010).
-- Written through JDBC only. Timestamps come from the database clock (ADR-009).

CREATE TABLE payment_attempts (
    id                       UUID          NOT NULL,
    order_id                 UUID          NOT NULL,
    attempt_number           INTEGER       NOT NULL,
    provider                 VARCHAR(32)   NOT NULL,
    status                   VARCHAR(16)   NOT NULL,
    amount                   NUMERIC(12,2) NOT NULL,
    currency                 CHAR(3)       NOT NULL,
    failure_code             VARCHAR(64),
    next_reconcile_at        TIMESTAMPTZ,
    reconcile_deadline_at    TIMESTAMPTZ,
    reconcile_attempts       INTEGER       NOT NULL DEFAULT 0,
    last_reconcile_error     VARCHAR(500),
    authorization_started_at TIMESTAMPTZ,
    authorize_request_count  INTEGER       NOT NULL DEFAULT 0,
    locked_by                VARCHAR(100),
    locked_at                TIMESTAMPTZ,
    locked_until             TIMESTAMPTZ,
    correlation_id           VARCHAR(64),
    created_at               TIMESTAMPTZ   NOT NULL DEFAULT clock_timestamp(),
    updated_at               TIMESTAMPTZ   NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT pk_payment_attempts PRIMARY KEY (id),
    -- MVP: exactly one attempt per order (attempt_number = 1); its ID is never regenerated (Architecture.md §6.0).
    CONSTRAINT uq_payment_attempts_order_attempt UNIQUE (order_id, attempt_number),
    CONSTRAINT fk_payment_attempts_order FOREIGN KEY (order_id) REFERENCES orders (id) ON DELETE RESTRICT,
    CONSTRAINT ck_payment_attempts_attempt_number_positive CHECK (attempt_number >= 1),
    -- A new provider is added by a new migration, like the outbox event types.
    CONSTRAINT ck_payment_attempts_provider CHECK (provider IN ('SIMULATED')),
    CONSTRAINT ck_payment_attempts_status
        CHECK (status IN ('PENDING', 'UNKNOWN', 'SUCCEEDED', 'FAILED', 'VOIDED')),
    CONSTRAINT ck_payment_attempts_amount_positive CHECK (amount > 0),
    CONSTRAINT ck_payment_attempts_currency_iso4217 CHECK (currency ~ '^[A-Z]{3}$'),
    -- A failure code exists exactly when the attempt FAILED; VOIDED has none.
    CONSTRAINT ck_payment_attempts_failure_code CHECK ((status = 'FAILED') = (failure_code IS NOT NULL)),
    CONSTRAINT ck_payment_attempts_unknown_is_scheduled CHECK (
        status <> 'UNKNOWN' OR (next_reconcile_at IS NOT NULL AND reconcile_deadline_at IS NOT NULL)),
    CONSTRAINT ck_payment_attempts_lease_complete CHECK (
        (locked_by IS NULL) = (locked_until IS NULL) AND (locked_by IS NULL) = (locked_at IS NULL)),
    -- Only reconciliation (worker or manual trigger) leases an attempt, and only while it is UNKNOWN;
    -- terminal transitions clear the lease in the same statement.
    CONSTRAINT ck_payment_attempts_lease_only_unknown CHECK (locked_by IS NULL OR status = 'UNKNOWN'),
    -- An attempt that was never dispatched (A0) cannot leave PENDING.
    CONSTRAINT ck_payment_attempts_dispatched_before_outcome
        CHECK (status = 'PENDING' OR authorization_started_at IS NOT NULL),
    CONSTRAINT ck_payment_attempts_dispatch_count
        CHECK ((authorization_started_at IS NULL) = (authorize_request_count = 0)),
    CONSTRAINT ck_payment_attempts_authorize_request_count_non_negative CHECK (authorize_request_count >= 0),
    CONSTRAINT ck_payment_attempts_reconcile_attempts_non_negative CHECK (reconcile_attempts >= 0)
);

COMMENT ON COLUMN payment_attempts.id IS 'Also the idempotency key at the payment provider; every authorize for this attempt carries it.';
COMMENT ON COLUMN payment_attempts.authorization_started_at IS 'First dispatch (D0). NULL = never sent to the provider (A0). Written once, never changed.';
COMMENT ON COLUMN payment_attempts.authorize_request_count IS 'Number of authorize requests sent with this ID (handler, redelivery, reconciliation).';
COMMENT ON COLUMN payment_attempts.reconcile_deadline_at IS 'Start of UNKNOWN + 15 minutes; after it, reconciliation voids instead of querying.';
COMMENT ON COLUMN payment_attempts.locked_by IS 'Lease token <instanceId>:<uuid>, new for every claim (ADR-010).';
COMMENT ON COLUMN payment_attempts.last_reconcile_error IS 'Must not contain secrets.';

-- Reconciliation claim (Architecture.md §6.6).
CREATE INDEX ix_payment_attempts_unknown_next_reconcile ON payment_attempts (next_reconcile_at)
    WHERE status = 'UNKNOWN';
-- Overdue query and metric (Architecture.md §6.10).
CREATE INDEX ix_payment_attempts_unknown_deadline ON payment_attempts (reconcile_deadline_at)
    WHERE status = 'UNKNOWN';
-- Stale PENDING recovery, T6' (Architecture.md §6.5.2): only attempts whose dispatch has started.
CREATE INDEX ix_payment_attempts_stale_pending ON payment_attempts (authorization_started_at)
    WHERE status = 'PENDING' AND authorization_started_at IS NOT NULL;
-- Oldest never-dispatched attempt (flashforge_payment_not_dispatched_oldest_age_seconds, §6.5.3).
CREATE INDEX ix_payment_attempts_not_dispatched ON payment_attempts (created_at)
    WHERE status = 'PENDING' AND authorization_started_at IS NULL;

CREATE TRIGGER payment_attempts_set_updated_at
    BEFORE UPDATE ON payment_attempts
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
