-- DB-013: payment simulator (DatabaseDesign.md §3.16, ADR-008; operations in Architecture.md §6.7).
-- The simulator stands in for an external payment provider: it has its own schema, is written only through its
-- own connection pool (search_path = payment_simulator) and has no foreign key to, or object shared with, the
-- core "flashforge" schema. The schema is created here rather than through spring.flyway.schemas, because Flyway
-- creates the schemas of that list only on a database without a schema history table.
-- Timestamps come from the database clock (ADR-009).

CREATE SCHEMA IF NOT EXISTS payment_simulator;

CREATE TABLE payment_simulator.simulated_payments (
    payment_attempt_id UUID          NOT NULL,
    status             VARCHAR(16)   NOT NULL,
    amount             NUMERIC(12,2),
    currency           CHAR(3),
    failure_code       VARCHAR(64),
    authorize_calls    INTEGER       NOT NULL DEFAULT 0,
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT clock_timestamp(),
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT clock_timestamp(),
    -- One row per payment attempt: authorize is INSERT ... ON CONFLICT (payment_attempt_id), never a second row.
    CONSTRAINT pk_simulated_payments PRIMARY KEY (payment_attempt_id),
    -- NOT_FOUND is a query result, never a stored status.
    CONSTRAINT ck_simulated_payments_status CHECK (status IN ('PENDING', 'SUCCEEDED', 'FAILED', 'VOIDED')),
    -- Amount and currency are either both present (created by authorize) or both absent (void tombstone).
    CONSTRAINT ck_simulated_payments_amount_currency_together CHECK ((amount IS NULL) = (currency IS NULL)),
    CONSTRAINT ck_simulated_payments_tombstone_is_voided CHECK (amount IS NOT NULL OR status = 'VOIDED'),
    CONSTRAINT ck_simulated_payments_amount_positive CHECK (amount > 0),
    CONSTRAINT ck_simulated_payments_currency_iso4217 CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT ck_simulated_payments_failure_code CHECK ((status = 'FAILED') = (failure_code IS NOT NULL)),
    CONSTRAINT ck_simulated_payments_authorize_calls_non_negative CHECK (authorize_calls >= 0)
);

COMMENT ON TABLE payment_simulator.simulated_payments IS 'Payment simulator state (ADR-008). payment_attempt_id deliberately has no foreign key to the core schema.';
COMMENT ON COLUMN payment_simulator.simulated_payments.amount IS 'NULL only in a void tombstone (void before any authorize).';
COMMENT ON COLUMN payment_simulator.simulated_payments.authorize_calls IS 'Authorize requests received for this ID; observation only, never used in a decision (ADR-008 §5a). Starts at 0 in a tombstone.';

-- Own copy of the core set_updated_at(): the simulator schema does not depend on the core schema.
CREATE FUNCTION payment_simulator.set_updated_at() RETURNS TRIGGER
    LANGUAGE plpgsql
AS $$
BEGIN
    NEW.updated_at := clock_timestamp();
    RETURN NEW;
END;
$$;

CREATE TRIGGER simulated_payments_set_updated_at
    BEFORE UPDATE ON payment_simulator.simulated_payments
    FOR EACH ROW EXECUTE FUNCTION payment_simulator.set_updated_at();

-- Test and demo only: the scenario chosen for one attempt. Read only by the authorize request that creates the
-- simulated_payments row; later requests do not re-evaluate it (ADR-008 §5a, §7).
CREATE TABLE payment_simulator.scenario_overrides (
    payment_attempt_id UUID        NOT NULL,
    outcome            VARCHAR(16) NOT NULL,
    failure_code       VARCHAR(64),
    CONSTRAINT pk_scenario_overrides PRIMARY KEY (payment_attempt_id),
    CONSTRAINT ck_scenario_overrides_outcome CHECK (outcome IN ('SUCCEED', 'FAIL', 'HOLD')),
    -- The design allows FAIL with a NULL code; which code is then recorded is decided by PAY-001.
    CONSTRAINT ck_scenario_overrides_failure_code CHECK (failure_code IS NULL OR outcome = 'FAIL')
);
