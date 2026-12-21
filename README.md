# Flash-Forge

FlashForge is the backend of a flash-sale commerce engine. Its core requirement is to never sell more stock than exists, even when many requests arrive at the same moment. It is built as a Java / Spring Boot modular monolith, and PostgreSQL is the single source of truth for stock.

Design documents (Turkish) are in [`documents/`](documents/). Start with [`documents/README.md`](documents/README.md).

## Current state

Phase 1 is done: the backend foundation and the inventory concurrency engine.

| Area | Status |
|---|---|
| Spring Boot application skeleton, health endpoint | Done |
| Flyway migrations: `products`, `campaigns`, `campaign_products`, `inventory` | Done |
| Atomic stock reservation (inventory level, internal service) | Done |
| Reservation, order, payment, security, public REST API | Not started |
| Frontend | Not started |

There is no public business API yet. The only HTTP endpoint is `GET /actuator/health`.

## Requirements

- JDK 25. The Maven Wrapper downloads Maven itself, so no global Maven install is needed.
- Docker with Docker Compose v2. It runs the local database and the Testcontainers-based tests.

## Run locally

```bash
cp .env.example .env              # then set FLASHFORGE_DB_PASSWORD in .env
docker compose up -d --wait       # PostgreSQL 18.7, waits until the healthcheck passes
cd backend
./mvnw spring-boot:run            # Windows: mvnw.cmd spring-boot:run
curl http://localhost:8080/actuator/health
```

Docker Compose and the backend both read the same `.env` file. `.env` is git-ignored; never commit it.

To stop the database, run `docker compose down`. To also delete its data volume, run `docker compose down -v`.

## Build and test

```bash
cd backend
./mvnw verify
```

- Unit tests are `*Test` classes, run by Surefire.
- Integration tests are `*IT` classes, run by Failsafe. They start a real `postgres:18.7` container through Testcontainers. Docker must be running; the Compose database is not used.
- No H2 and no mocked database is used for persistence or concurrency tests.

## How stock reservation stays correct

A reservation is a single conditional statement inside a READ COMMITTED transaction:

```sql
UPDATE inventory
   SET reserved_quantity = reserved_quantity + :quantity,
       updated_at = clock_timestamp()
 WHERE product_id = :productId
   AND on_hand_quantity - reserved_quantity >= :quantity
```

- **No read-then-write gap.** The availability check and the increment happen in the same statement.
- **Concurrent writers.** When two transactions update the same row, the second one waits for the row lock. PostgreSQL then re-checks the `WHERE` clause against the newly committed values. A request that no longer fits updates zero rows and is rejected as insufficient stock.
- **Database constraints.** As a second line of defence, the `inventory` table rejects negative quantities and `reserved_quantity > on_hand_quantity`.

`InventoryConcurrencyIT` checks this against a real database. It starts 1,000 simultaneous single-unit reservations against a stock of 100, then checks that exactly 100 succeed, 900 are rejected, and the stored `reserved_quantity` is 100. This is a correctness test, not a performance benchmark. No performance measurements have been made yet.

## Repository layout

```
backend/     Spring Boot application (Maven, Java 25)
documents/   Architecture, database, API and testing design; ADRs; task list and log
compose.yaml Local PostgreSQL
.env.example Template for local configuration
```

## License

See [LICENSE](LICENSE).
