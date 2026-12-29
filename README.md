# E-Library Service

A clean-architecture **Java 21 · Spring Boot 3.5 · PostgreSQL 16** backend service for browsing, borrowing, returning, and reading digital publications (**E-Books** and **Periodicals**), featuring a complete **RESTful Primary API** and a read-focused **GraphQL Secondary Adapter**.

---

## Requirements-to-Endpoints Mapping

| Requirement | Endpoint / Operation | Auth |
| :--- | :--- | :--- |
| **Browse books & periodicals** | `GET /api/v1/books` · GraphQL `Query.books` | Public |
| **Query book details** | `GET /api/v1/books/{bookId}` · GraphQL `Query.book` | Public |
| **Borrow a book** | `POST /api/v1/loans` *(optional `Idempotency-Key`)* | JWT Bearer |
| **Return a book** | `POST /api/v1/loans/{loanId}/return` | JWT Bearer |
| **View currently borrowed books** | `GET /api/v1/loans` *(default `status=ACTIVE`)* · GraphQL `Query.myLoans` | JWT Bearer |
| **Read digital content (Overview)** | `GET /api/v1/loans/{loanId}/access` *(short-lived signed `readerUrl`)* | JWT Bearer |

- **Architecture & Engineering Spec:** [docs/api-design.md](docs/api-design.md)
- **OpenAPI 3.1.0 Specification:** [api/openapi.yaml](api/openapi.yaml)
- **GraphQL SDL Schema:** [api/schema.graphqls](api/schema.graphqls)
- **Interactive UIs (when running):** Swagger UI at `http://localhost:8080/swagger-ui.html` · GraphiQL at `http://localhost:8080/graphiql`

---

## Quick Start

### Prerequisites
- **Java 21 LTS**
- **Docker** (for PostgreSQL 16 via Docker Compose and Testcontainers integration tests)

### 1. Start PostgreSQL 16 & Run the Service

```bash
docker compose up -d
./mvnw spring-boot:run        # Windows PowerShell: .\mvnw.cmd spring-boot:run
```

Flyway creates the schema (`V1__init_schema.sql` with `pg_trgm` GIN and partial unique indexes) and seeds demo users + 8 catalog titles (`V2__seed_demo_data.sql`).

### 2. Test in Swagger UI (3 Steps)

1. Open `http://localhost:8080/swagger-ui.html` → expand **`POST /api/v1/auth/token`** and execute with `alice@elibrary.dev` / `Password123!`.
2. Copy `accessToken` (`eyJ...`), click **Authorize**, and paste **only the token** (without typing `Bearer `).
3. Call `POST /api/v1/loans`—leave `Idempotency-Key` blank for a normal borrow, or enter any client-generated string (e.g. `demo-001`) to test retry replay (`201`) and payload mismatch (`422`).

> **GraphiQL Tip:** Open `http://localhost:8080/graphiql`. Public `books` / `book` queries work without auth; for `myLoans`, add `{"Authorization": "Bearer <TOKEN>"}` in the **Headers** panel. Write mutations stay on REST so HTTP status codes, `Location` headers, and `Idempotency-Key` semantics remain idiomatic.

---

## Pre-Seeded Demo Accounts & Seed Catalog

- **Demo Users** (password for all: `Password123!`): `alice@elibrary.dev`, `bob@elibrary.dev`, `charlie@elibrary.dev`

| Book ID | Title | Type | Copies (`Avail / Total`) | Good Test Case |
| :--- | :--- | :--- | :---: | :--- |
| `01944a2b-1111-7000-8000-000000000101` | Designing Data-Intensive Applications | `EBOOK` | `5 / 5` | Standard borrow, English `q=klepp` |
| `01944a2b-1111-7000-8000-000000000103` | Clean Architecture | `EBOOK` | **`1 / 1`** | Last-copy race & `BOOK_UNAVAILABLE` |
| `01944a2b-1111-7000-8000-000000000105` | 高併發系統設計實戰 | `EBOOK` | `3 / 3` | Traditional Chinese `q=系統設計` (`pg_trgm`) |
| `01944a2b-2222-7000-8000-000000000201` | Communications of the ACM | `PERIODICAL` | **`0 / 10`** | Unavailable item (`available: false`) |
| `01944a2b-2222-7000-8000-000000000202` | IEEE Software — Cloud Native Architecture | `PERIODICAL` | `6 / 6` | `contentType=PERIODICAL&availableOnly=true` |

*(Plus 3 more seeded `EBOOK` titles in `V2__seed_demo_data.sql` for pagination and 5-loan quota testing.)*

---

## Sample API Usage

```bash
# 1. Authenticate
TOKEN=$(curl -s -X POST http://localhost:8080/api/v1/auth/token \
  -H "Content-Type: application/json" \
  -d '{"username":"alice@elibrary.dev","password":"Password123!"}' | jq -r .accessToken)

# 2. Browse & search (English / Traditional Chinese / Periodicals)
curl "http://localhost:8080/api/v1/books?q=klepp&page=0&size=10&sort=publishedDate,desc"
curl "http://localhost:8080/api/v1/books?contentType=PERIODICAL&availableOnly=true"

# 3. Borrow (with optional Idempotency-Key), view active loans, access reader, and return
curl -X POST http://localhost:8080/api/v1/loans \
  -H "Authorization: Bearer $TOKEN" -H "Idempotency-Key: demo-borrow-001" \
  -H "Content-Type: application/json" -d '{"bookId":"01944a2b-1111-7000-8000-000000000101"}'
curl -H "Authorization: Bearer $TOKEN" "http://localhost:8080/api/v1/loans"
curl -H "Authorization: Bearer $TOKEN" "http://localhost:8080/api/v1/loans/<LOAN_ID>/access"
curl -X POST -H "Authorization: Bearer $TOKEN" "http://localhost:8080/api/v1/loans/<LOAN_ID>/return"
```

<details>
<summary>Windows PowerShell (Invoke-RestMethod) equivalents</summary>

```powershell
$auth = Invoke-RestMethod -Method Post -Uri "http://localhost:8080/api/v1/auth/token" `
  -ContentType "application/json" -Body '{"username":"alice@elibrary.dev","password":"Password123!"}'
$headers = @{ Authorization = "Bearer $($auth.accessToken)" }
$loan = Invoke-RestMethod -Method Post -Uri "http://localhost:8080/api/v1/loans" `
  -Headers (@{ Authorization = "Bearer $($auth.accessToken)"; "Idempotency-Key" = "demo-borrow-001" }) `
  -ContentType "application/json" -Body '{"bookId":"01944a2b-1111-7000-8000-000000000101"}'
Invoke-RestMethod -Uri "http://localhost:8080/api/v1/loans" -Headers $headers
Invoke-RestMethod -Uri "http://localhost:8080/api/v1/loans/$($loan.id)/access" -Headers $headers
Invoke-RestMethod -Method Post -Uri "http://localhost:8080/api/v1/loans/$($loan.id)/return" -Headers $headers
```
</details>

---

## Key Domain Assumptions

- **Finite simultaneous digital licenses:** Each title has a fixed `totalCopies` / `availableCopies` pool (`availableCopies == 0` stays visible in catalog reads unless `availableOnly=true`).
- **Single-book `Loan`:** `POST /api/v1/loans` borrows one title per loan for independent early returns and deadlock-free locking.
- **14-day automatic digital expiration (`ACTIVE -> RETURNED | EXPIRED`):** Loans expire automatically after 14 days (configurable), revoking reading access and returning licenses via hybrid lazy reclamation on borrow + `@Scheduled` background sweep.
- **Borrowing quotas & identity:** Max `5` concurrent active loans per user, no duplicate active borrow of the same title, and pre-seeded demo users with `userId` derived strictly from the JWT `sub` claim.

## Out of Scope / Future Enhancements

Deliberately deferred to keep the take-home scope focused (see [docs/api-design.md](docs/api-design.md) Sections 9–11 for production designs):
- Admin catalog management (`POST`/`PATCH /api/v1/books` with RBAC `ROLE_ADMIN`), user registration, and refresh tokens.
- Redis metadata caching and a Redis Lua atomic counter gate for extreme hot-title spikes (`> 100–200 TPS` on a single book).
- Kafka domain events via Transactional Outbox, Elasticsearch/OpenSearch swap behind `CatalogSearchPort`, and cursor/keyset pagination for high-churn ledgers.

---

## Project Structure

```text
src/main/java/com/elibrary/
├── domain/          # Pure Java models (Book, Loan, User), policies, and ErrorCode/DomainException
├── application/     # Outbound ports & @Service/@Transactional use cases (Auth, Catalog, Loan, Access)
├── adapter/
│   ├── in/          # REST controllers + RFC 9457 handler, GraphQL @BatchMapping, @Scheduled sweep
│   └── out/         # JPA entities/repos, pg_trgm search adapter, JDBC idempotency adapter
└── config/          # Stateless JWT SecurityConfig, GraphQL scalars/depth limit, OpenAPI, Clock
```

## Architecture & Engineering Trade-offs

1. **Layered Clean Architecture:** Pure Java domain models and exceptions (`com.elibrary.domain`) have zero web, GraphQL, or JPA imports; thin Spring `@Service`/`@Transactional` orchestration in `com.elibrary.application` powers both REST and GraphQL adapters.
2. **Unified Catalog Model (`EBOOK` | `PERIODICAL`):** Single `books` table and `/api/v1/books` resource with `contentType` and nullable `isbn` / `issn` / `issueNumber`—avoiding premature polymorphic table joins.
3. **Concurrency Safety (4 Neutralized Races):** Atomic `UPDATE books ... WHERE available_copies > 0` + DB `CHECK` bounds (last-copy oversell), partial unique index `WHERE status = 'ACTIVE'` (double-click borrow), `SELECT ... FOR UPDATE` on `users` (5-loan quota race), and atomic `WHERE status = 'ACTIVE'` transitions (return vs. auto-expiry race).
4. **DB-Backed Idempotency:** Optional `Idempotency-Key` persisted in `idempotency_keys` within the same `@Transactional` boundary (`201` replay on retry, `422 IDEMPOTENCY_KEY_MISMATCH` on payload mismatch).
5. **Bilingual Search (`CatalogSearchPort`):** PostgreSQL 16 `pg_trgm` GIN index on `search_text` handles English and CJK substrings cleanly; swappable to Elasticsearch without touching controllers or domain code.
6. **RFC 9457 Error Contract:** `application/problem+json` with canonical `errorCode`, `traceId`, `timestamp`, and `fieldErrors[]`, mirrored in GraphQL `errors[].extensions`.

---

## Testing Summary

Run all **27 automated tests** (unit + real `postgres:16-alpine` **Testcontainers** integration tests):

```bash
./mvnw test                   # Windows PowerShell: .\mvnw.cmd test
```

- **Unit Tests (13):** `LoanCommandServiceTest` (9) and `ReadingAccessServiceTest` (4).
- **Catalog & GraphQL Integration (7):** Bilingual `pg_trgm` search, allowlisted sorting, RFC 9457 errors, JWT GraphQL auth, and `@BatchMapping` N+1 prevention (verified `findAllByIds` invoked once per page).
- **End-to-End Lifecycle & Multi-Threaded Concurrency (7):** Idempotency replay/`422` mismatch, hybrid lazy + `REQUIRES_NEW` past-due expiry via `MutableClock`, plus multi-threaded `CountDownLatch` tests for **last-copy oversell**, **duplicate active borrow**, **concurrent identical `Idempotency-Key` replay**, **5-loan quota race**, and **concurrent return / `SKIP LOCKED` expiry**.

---

## Configuration & Troubleshooting

| Env Variable | Default (Dev Only) | Purpose |
| :--- | :--- | :--- |
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | `jdbc:postgresql://localhost:5432/elibrary` (`elibrary`) | PostgreSQL 16 datasource |
| `JWT_SECRET` | Dev HS256 fallback (`>= 32` bytes) | Override in production |
| `READER_SIGNING_SECRET` | Dev HMAC fallback | Signs temporary `readerUrl` tokens |

- **Reset local seed data:** Run `docker compose down -v` and `docker compose up -d`.
- **Docker Engine 29+ & Testcontainers:** [src/test/resources/docker-java.properties](src/test/resources/docker-java.properties) sets `api.version=1.44` so Testcontainers works seamlessly on newer Docker Desktop releases.
