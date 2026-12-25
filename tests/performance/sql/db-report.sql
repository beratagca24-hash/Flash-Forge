-- TEST-008: informational state of the perf database after a run (not pass/fail). psql variable: campaign_id.
SET search_path = flashforge;
\echo '--- inventory of the measured campaign'
SELECT cp.product_id, cp.max_quantity_per_customer AS max_per_customer, i.on_hand_quantity AS on_hand,
       i.reserved_quantity AS reserved, i.on_hand_quantity - i.reserved_quantity AS available
  FROM campaign_products cp JOIN inventory i ON i.product_id = cp.product_id
 WHERE cp.campaign_id = :'campaign_id';
\echo '--- reservations of the measured campaign by status'
SELECT r.status, count(*) AS reservations, sum(ri.quantity) AS units
  FROM reservations r JOIN reservation_items ri ON ri.reservation_id = r.id
 WHERE r.campaign_id = :'campaign_id' GROUP BY r.status ORDER BY r.status;
\echo '--- outbox events by type and status (whole database)'
SELECT event_type, status, count(*) FROM outbox_events GROUP BY event_type, status ORDER BY 1, 2;
\echo '--- sessions and idempotency records'
SELECT (SELECT count(*) FROM spring_session) AS sessions,
       (SELECT count(*) FROM idempotency_records) AS idempotency_records;
