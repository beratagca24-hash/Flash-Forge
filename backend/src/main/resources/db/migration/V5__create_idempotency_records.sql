-- DB-008: idempotency records (DatabaseDesign.md §3.10, ADR-007).
-- There is no state column: a committed row means the command succeeded. The response columns are empty
-- only inside the transaction that claims the key; the deferred trigger below rejects a commit without them.

CREATE TABLE idempotency_records (
    id              UUID         NOT NULL,
    scope           VARCHAR(64)  NOT NULL,
    principal_id    UUID         NOT NULL,
    idempotency_key VARCHAR(255) NOT NULL,
    request_hash    CHAR(64)     NOT NULL,
    response_status SMALLINT,
    response_body   JSONB,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT clock_timestamp(),
    expires_at      TIMESTAMPTZ  NOT NULL DEFAULT clock_timestamp() + INTERVAL '24 hours',
    CONSTRAINT pk_idempotency_records PRIMARY KEY (id),
    CONSTRAINT uq_idempotency_records_key UNIQUE (scope, principal_id, idempotency_key),
    CONSTRAINT fk_idempotency_records_principal FOREIGN KEY (principal_id) REFERENCES users (id) ON DELETE RESTRICT,
    CONSTRAINT ck_idempotency_records_key_length CHECK (char_length(idempotency_key) BETWEEN 1 AND 255)
);

CREATE INDEX ix_idempotency_records_expires_at ON idempotency_records (expires_at);

-- Reads the row again by primary key, because NEW holds the values of the INSERT, not those at commit.
CREATE FUNCTION assert_idempotency_response_present() RETURNS TRIGGER
    LANGUAGE plpgsql
    SET search_path FROM CURRENT
AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM idempotency_records
                WHERE id = NEW.id AND (response_status IS NULL OR response_body IS NULL)) THEN
        RAISE EXCEPTION 'idempotency record % committed without a response', NEW.id
            USING ERRCODE = 'check_violation', CONSTRAINT = 'idempotency_response_required';
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER idempotency_response_required
    AFTER INSERT ON idempotency_records
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION assert_idempotency_response_present();
