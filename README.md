# E-Library Service

A clean-architecture **Java 21 · Spring Boot 3.5 · PostgreSQL 16** backend service for browsing, borrowing, returning, and reading digital publications (**E-Books** and **Periodicals**), featuring a complete **RESTful Primary API** and a read-focused **GraphQL Secondary Adapter**.

---

## Documentation & API Contracts

- **Architecture & Engineering Spec:** [docs/api-design.md](docs/api-design.md)
- **OpenAPI 3.1.0 Specification (REST):** [api/openapi.yaml](api/openapi.yaml)
- **GraphQL SDL Schema:** [api/schema.graphqls](api/schema.graphqls)
- **Interactive Swagger UI (when running):** `http://localhost:8080/swagger-ui.html`
- **Interactive GraphiQL (when running):** `http://localhost:8080/graphiql`

---

## Quick Start

### Prerequisites
- **Java 21 LTS**
- **Docker** (for PostgreSQL 16 via Docker Compose and Testcontainers integration tests)

### 1. Start PostgreSQL 16

```bash
docker compose up -d
```

### 2. Run the Application

```bash
./mvnw spring-boot:run
# Windows PowerShell:
.\mvnw.cmd spring-boot:run
```

Flyway automatically creates the schema (`V1__init_schema.sql` with `pg_trgm` GIN & partial unique indexes) and seeds demo users and 8 catalog titles (`V2__seed_demo_data.sql`).

### 3. Run Unit, Integration & Concurrency Tests

```bash
./mvnw test
# Windows PowerShell:
.\mvnw.cmd test
```

> Integration and multi-threaded concurrency tests spin up a real `postgres:16-alpine` instance via **Testcontainers** (ensure Docker is running).

---

## Pre-Seeded Demo Accounts

| Username | Password | Role / Scope |
| :--- | :--- | :--- |
| `alice@elibrary.dev` | `Password123!` | Authenticated reader |
| `bob@elibrary.dev` | `Password123!` | Authenticated reader |
| `charlie@elibrary.dev` | `Password123!` | Authenticated reader |

---

## Sample API Usage

### 1. Authenticate (JWT Bearer)

```bash
TOKEN=$(curl -s -X POST http://localhost:8080/api/v1/auth/token \
  -H "Content-Type: application/json" \
  -d '{"username":"alice@elibrary.dev","password":"Password123!"}' | jq -r .accessToken)
```

### 2. Browse & Search Catalog (Public)

```bash
# Search English or Traditional Chinese titles (PostgreSQL pg_trgm GIN index)
curl "http://localhost:8080/api/v1/books?q=klepp&page=0&size=10&sort=publishedDate,desc"
curl "http://localhost:8080/api/v1/books?q=%E7%B3%BB%E7%B5%B1%E8%A8%AD%E8%A8%88"

# Filter Periodicals with available licenses
curl "http://localhost:8080/api/v1/books?contentType=PERIODICAL&availableOnly=true"

# Book details
curl "http://localhost:8080/api/v1/books/01944a2b-1111-7000-8000-000000000101"
```

### 3. Borrow, Read, View Active Loans & Return (Authenticated)

```bash
# Borrow with Idempotency-Key (replaying the same key + payload returns the original 201 loan)
curl -X POST http://localhost:8080/api/v1/loans \
  -H "Authorization: Bearer $TOKEN" \
  -H "Idempotency-Key: 7c9e6679-7425-40de-944b-e07fc1f90ae7" \
  -H "Content-Type: application/json" \
  -d '{"bookId":"01944a2b-1111-7000-8000-000000000101"}'

# View currently borrowed books (default status=ACTIVE)
curl -H "Authorization: Bearer $TOKEN" "http://localhost:8080/api/v1/loans"

# Obtain short-lived signed reading URL
curl -H "Authorization: Bearer $TOKEN" "http://localhost:8080/api/v1/loans/<LOAN_ID>/access"

# Return early (naturally idempotent)
curl -X POST -H "Authorization: Bearer $TOKEN" "http://localhost:8080/api/v1/loans/<LOAN_ID>/return"
```

### 4. GraphQL Secondary Adapter (`/graphql`)

```graphql
query ReaderDashboard {
  books(filter: { availableOnly: true }, page: { number: 0, size: 5 }) {
    items { id title contentType availableCopies }
    page { totalElements }
  }
  myLoans(status: ACTIVE) {
    items {
      id
      dueAt
      book { id title isbn issn } # Resolved via @BatchMapping DataLoader (zero N+1)
    }
  }
}
```

---

## Architecture & Engineering Trade-offs

1. **Clean / Hexagonal Architecture:** Domain models and application services (`com.elibrary.domain`, `com.elibrary.application`) have zero dependency on HTTP, GraphQL, or JPA. REST and GraphQL share the exact same application services.
2. **Unified Catalog Model (`EBOOK` | `PERIODICAL`):** Single `books` table and `/api/v1/books` resource with `contentType` and nullable `isbn` / `issn` / `issueNumber`—avoiding premature polymorphic table joins.
3. **Finite Digital Licenses & Concurrency Safety:**
   - **Last-copy oversell:** Atomic `UPDATE books SET available_copies = available_copies - 1 WHERE id = :bookId AND available_copies > 0` + DB `CHECK` constraint.
   - **Duplicate active borrow:** Partial unique index `UNIQUE (user_id, book_id) WHERE status = 'ACTIVE'`.
   - **Quota race (max 5 loans):** Per-user row lock `SELECT ... FOR UPDATE` on `users`.
   - **Return vs. auto-expiry race:** Atomic `UPDATE loans SET status = ... WHERE id = :loanId AND status = 'ACTIVE'` transitions before releasing copies.
4. **Hybrid Digital Expiration (`ACTIVE -> RETURNED | EXPIRED`):** 14-day automatic digital revocation enforced via lazy reclamation during `borrowBook` (zero false-`409` lag) plus a `@Scheduled` `FOR UPDATE SKIP LOCKED` sweep.
5. **DB-Backed Idempotency:** Optional `Idempotency-Key` stored in `idempotency_keys` inside the same `@Transactional` boundary (`201` replay on retry, `422 IDEMPOTENCY_KEY_MISMATCH` on payload mismatch).
6. **Bilingual Search (`CatalogSearchPort`):** Stage 1 uses PostgreSQL 16 `pg_trgm` GIN index on `search_text` for English & Traditional Chinese substring matching; swappable to Elasticsearch/OpenSearch without touching domain or controller code.
7. **RFC 9457 Error Contract:** `application/problem+json` with canonical `errorCode`, `traceId`, `timestamp`, and `fieldErrors[]`, mirrored in GraphQL `errors[].extensions`.

For detailed sequence diagrams, throughput baselines, Redis/distributed-lock scaling thresholds, and HA design, see [docs/api-design.md](docs/api-design.md).
