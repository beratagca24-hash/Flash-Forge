-- TEST-008: database invariants after a benchmark run (TestingStrategy.md §3.1, Architecture.md §6.0).
-- Same definitions as backend/src/test/java/com/flashforge/support/InvariantAssertions.java, plus the comparison
-- with what k6 counted. psql variables (set by run.sh): campaign_id, created_count, created_quantity,
-- unknown_count. Output: one line per check, "name|ok|detail"; run.sh fails the run on any "f".
\set ON_ERROR_STOP on
SET search_path = flashforge;

-- Stock bounds on every inventory row (no oversell).
SELECT 'stock_bounds', count(*) = 0, count(*) || ' inventory rows with negative stock or reserved > on hand'
  FROM inventory
 WHERE on_hand_quantity < 0 OR reserved_quantity < 0 OR reserved_quantity > on_hand_quantity;

-- Invariant 5: reserved_quantity = quantity of the ACTIVE and PAYMENT_PENDING reservations of the product.
SELECT 'reserved_equals_holding_reservations', count(*) = 0, count(*) || ' products differ'
  FROM inventory i
  LEFT JOIN (SELECT ri.product_id, sum(ri.quantity) AS held
               FROM reservation_items ri JOIN reservations r ON r.id = ri.reservation_id
              WHERE r.status IN ('ACTIVE', 'PAYMENT_PENDING')
              GROUP BY ri.product_id) h ON h.product_id = i.product_id
 WHERE i.reserved_quantity <> coalesce(h.held, 0);

-- Invariant 6: per-customer quota = the customer's holding reservations of the product in the campaign.
SELECT 'quota_equals_holding_reservations', count(*) = 0, count(*) || ' campaign/product/customer rows differ'
  FROM customer_campaign_quotas q
  FULL JOIN (SELECT r.campaign_id, ri.product_id, r.customer_id, sum(ri.quantity) AS held
               FROM reservations r JOIN reservation_items ri ON ri.reservation_id = r.id
              WHERE r.status IN ('ACTIVE', 'PAYMENT_PENDING', 'CONFIRMED')
              GROUP BY r.campaign_id, ri.product_id, r.customer_id) h
    ON h.campaign_id = q.campaign_id AND h.product_id = q.product_id AND h.customer_id = q.customer_id
 WHERE coalesce(q.held_quantity, 0) <> coalesce(h.held, 0);

-- Per-customer limit never exceeded (holding quantity <= max_quantity_per_customer).
SELECT 'customer_limit_respected', count(*) = 0, count(*) || ' customers above the offer limit'
  FROM customer_campaign_quotas q
  JOIN campaign_products cp ON cp.campaign_id = q.campaign_id AND cp.product_id = q.product_id
 WHERE cp.max_quantity_per_customer IS NOT NULL AND q.held_quantity > cp.max_quantity_per_customer;

-- Idempotency: one record per reservation, each record names a distinct, existing reservation of its principal.
SELECT 'idempotency_one_record_per_reservation',
       (SELECT count(*) FROM idempotency_records WHERE scope = 'CREATE_RESERVATION') = (SELECT count(*) FROM reservations)
       AND count(*) = count(DISTINCT ir.response_body ->> 'reservationId')
       AND count(*) = count(r.id),
       (SELECT count(*) FROM idempotency_records WHERE scope = 'CREATE_RESERVATION') || ' records, '
       || (SELECT count(*) FROM reservations) || ' reservations, '
       || count(DISTINCT ir.response_body ->> 'reservationId') || ' distinct reservation ids in records, '
       || count(r.id) || ' matching reservations of the same customer'
  FROM idempotency_records ir
  LEFT JOIN reservations r ON r.id = (ir.response_body ->> 'reservationId')::uuid AND r.customer_id = ir.principal_id
 WHERE ir.scope = 'CREATE_RESERVATION';

-- Outbox atomicity of T1 and T3: exactly one ReservationCreated per reservation, one ReservationExpired per expiry.
SELECT 'one_created_event_per_reservation', count(*) = 0, count(*) || ' mismatches'
  FROM reservations r
  FULL JOIN (SELECT aggregate_id, count(*) AS events FROM outbox_events
              WHERE event_type = 'ReservationCreated' AND aggregate_type = 'RESERVATION'
              GROUP BY aggregate_id) e ON e.aggregate_id = r.id
 WHERE r.id IS NULL OR e.aggregate_id IS NULL OR e.events <> 1;

SELECT 'one_expired_event_per_expiry', count(*) = 0, count(*) || ' mismatches'
  FROM (SELECT id FROM reservations WHERE status = 'EXPIRED') r
  FULL JOIN (SELECT aggregate_id, count(*) AS events FROM outbox_events
              WHERE event_type = 'ReservationExpired' AND aggregate_type = 'RESERVATION'
              GROUP BY aggregate_id) e ON e.aggregate_id = r.id
 WHERE r.id IS NULL OR e.aggregate_id IS NULL OR e.events <> 1;

-- k6 view vs database for the measured campaign: every 201 that k6 saw is one reservation; only requests whose
-- answer k6 never got (timeouts) may add reservations on top.
SELECT 'k6_created_matches_database',
       count(*) BETWEEN :created_count AND :created_count + :unknown_count
       AND coalesce(sum(ri.quantity), 0) BETWEEN :created_quantity AND :created_quantity + 5 * :unknown_count,
       count(*) || ' reservations / ' || coalesce(sum(ri.quantity), 0) || ' units in the database; k6 counted '
       || :created_count || ' created / ' || :created_quantity || ' units, ' || :unknown_count || ' unknown'
  FROM reservations r JOIN reservation_items ri ON ri.reservation_id = r.id
 WHERE r.campaign_id = :'campaign_id';
