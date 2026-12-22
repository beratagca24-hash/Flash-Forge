-- DB-010: audit log (DatabaseDesign.md §3.12). actor_user_id is NULL for the system and workers.
-- The action list is open ("INVENTORY_ADJUSTED ... etc."), so it is not limited by a CHECK.

CREATE TABLE audit_logs (
    id             UUID        NOT NULL,
    actor_user_id  UUID,
    action         VARCHAR(64) NOT NULL,
    entity_type    VARCHAR(32) NOT NULL,
    entity_id      UUID        NOT NULL,
    reason         TEXT,
    metadata       JSONB,
    correlation_id VARCHAR(64),
    created_at     TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT pk_audit_logs PRIMARY KEY (id),
    CONSTRAINT fk_audit_logs_actor FOREIGN KEY (actor_user_id) REFERENCES users (id) ON DELETE RESTRICT
);
