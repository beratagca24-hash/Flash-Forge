-- DB-011: index of the outbox claim (DatabaseDesign.md §4.1, Architecture.md §6.8, ADR-010).
--
-- The claim takes the first event in next_attempt_at order among the due PENDING / RETRY_SCHEDULED events and the
-- PROCESSING events whose lease expired. ix_outbox_events_due and ix_outbox_events_leased each cover one side of
-- that OR, so the only index plan was a BitmapOr of both followed by a sort of every due event: with a backlog of
-- 100,000 due events one claim took ~80 ms (sort spilled to disk), once per event. One partial index over all three
-- statuses, ordered by next_attempt_at, lets the claim stop at the first matching entry (~0.2 ms with the same
-- backlog). The claim states status IN ('PENDING', 'RETRY_SCHEDULED', 'PROCESSING') explicitly, because the planner
-- cannot derive this predicate from the OR.
--
-- ix_outbox_events_due stays: the oldest-due gauge (OPS-002) reads its first entry. ix_outbox_events_leased stays
-- until pg_stat_user_indexes shows it unused in production.
--
-- Flyway runs this file in a transaction, so the index is built with a plain CREATE INDEX, which blocks writes to
-- outbox_events while it scans the table (~0.1 s for 500,000 rows). On a large production table the index would be
-- built with CREATE INDEX CONCURRENTLY in a separate non-transactional migration instead.

CREATE INDEX ix_outbox_events_claimable ON outbox_events (next_attempt_at)
    WHERE status IN ('PENDING', 'RETRY_SCHEDULED', 'PROCESSING');
