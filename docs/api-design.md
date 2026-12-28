# E-Library Service — API & Backend Architecture Design

> **Target Stack:** Java 21 · Spring Boot 3 (Spring MVC, Spring Security, Spring Data JPA, Spring for GraphQL) · PostgreSQL 16  
> **Deliverables in this package:**  
> - OpenAPI 3.1 Specification: [openapi.yaml](../api/openapi.yaml)  
> - GraphQL SDL Schema: [schema.graphqls](../api/schema.graphqls)  
> - Architecture & Engineering Design Spec (this document): [api-design.md](./api-design.md)

---

## 1. Executive Summary & Requirement Traceability

This API design translates the **Backend Take-Home – E-Library Service** requirements into a production-minded Spring Boot 3 architecture tailored for high concurrency, clean domain modeling, and crisp error semantics.

| Assignment / Engineering Goal | Concrete Design Choice |
| :--- | :--- |
| **Browse books** | `GET /api/v1/books` + GraphQL `Query.books` with keyword search (`q`), `contentType`, `category`, `availableOnly`, offset pagination (max `size=100`), and allowlisted sorting. |
| **Query book details** | `GET /api/v1/books/{bookId}` + GraphQL `Query.book` returning unified E-Book / Periodical metadata, description, and live license availability. |
| **Borrow books** | `POST /api/v1/loans` (single-book loan) with finite digital licenses, per-user quota (`5`), duplicate active-loan guard, lazy expired-license reclamation, and optional `Idempotency-Key`. |
| **Return books** | `POST /api/v1/loans/{loanId}/return` with atomic `ACTIVE -> RETURNED` transition and natural idempotency (`200 OK` on retry; `409 LOAN_ALREADY_EXPIRED` if already expired). |
| **View currently borrowed books** | `GET /api/v1/loans?status=ACTIVE` (default) + GraphQL `Query.myLoans` (using `@BatchMapping` DataLoader for `Loan.book` N+1 prevention). |
| **Read digital content (overview)** | `GET /api/v1/loans/{loanId}/access` issuing a short-lived signed `readerUrl` only when `loan.userId == sub`, `status == ACTIVE`, and `now < dueAt`. |
| **Security & Identity** | Stateless JWT Bearer authentication via Spring Security (`POST /api/v1/auth/token` for pre-seeded demo users); `userId` is always extracted from the verified JWT `sub` claim. |
| **Error Handling** | RFC 9457 Problem Details (`application/problem+json`) with canonical `errorCode`, `traceId`, `timestamp`, and `fieldErrors[]`; mirrored in GraphQL `errors[].extensions`. |

---

## 2. Application Architecture & Package Organization

The service follows **Clean / Hexagonal Architecture**: domain invariants and application use cases have zero dependency on HTTP, GraphQL, or JPA annotations. Both the **REST Controller** (primary) and **GraphQL Controller** (secondary) call the exact same Application Services.

```mermaid
flowchart LR
    REST["REST Adapter<br/>(/api/v1/**)<br/>Spring MVC + OpenAPI"]
    GQL["GraphQL Adapter<br/>(/graphql)<br/>Spring for GraphQL + @BatchMapping"]
    SEC["Spring Security Filter<br/>Stateless JWT Bearer"]
    APP["Application Services<br/>CatalogQueryService · LoanService<br/>ReadingAccessService · AuthService"]
    DOM["Domain Model<br/>Book · Loan · LoanStatus<br/>IdempotencyRecord · Rules"]
    SCHED["@Scheduled Expiry Worker<br/>Periodic Batch Reclamation"]
    DB[("PostgreSQL 16<br/>users · books · loans<br/>idempotency_keys")]

    REST --> SEC --> APP
    GQL --> SEC
    APP --> DOM
    APP --> DB
    SCHED --> APP
```

### Recommended Spring Boot 3 Package Layout

```text
com.elibrary
├── adapter
│   ├── in
│   │   ├── rest
│   │   │   ├── AuthController.java
│   │   │   ├── BookController.java
│   │   │   ├── LoanController.java
│   │   │   ├── dto/                  # Request/Response records & Bean Validation
│   │   │   └── GlobalExceptionHandler.java  # RFC 9457 ProblemDetail mapper
│   │   ├── graphql
│   │   │   ├── CatalogGraphQlController.java # @QueryMapping & @BatchMapping
│   │   │   └── GraphQlExceptionResolver.java # Maps domain errors -> extensions
│   │   └── scheduler
│   │       └── LoanExpiryScheduler.java      # @Scheduled background sweep
│   └── out
│       └── persistence
│           ├── entity/               # JPA entities (BookEntity, LoanEntity, ...)
│           ├── repository/           # Spring Data JPA + atomic native/JPQL updates
│           └── adapter/              # Persistence port implementations
├── application
│   ├── port
│   │   ├── in/                       # Use-case interfaces & commands
│   │   └── out/                      # Repository & CurrentUser/Clock ports
│   └── service/
│       ├── CatalogQueryService.java
│       ├── LoanCommandService.java
│       ├── LoanQueryService.java
│       ├── LoanReclamationService.java
│       └── ReadingAccessService.java
├── domain
│   ├── model/                        # Pure Java domain types (Book, Loan, ContentType, LoanStatus)
│   ├── exception/                    # Typed DomainException hierarchy with ErrorCode
│   └── policy/                       # LoanPolicy (maxActiveLoans=5, loanDuration=14d)
└── config/
    ├── SecurityConfig.java           # Stateless JWT resource server / filter chain
    ├── OpenApiConfig.java
    └── GraphQlConfig.java            # Custom scalars (UUID, Date, DateTime) & depth limits
```

---

## 3. Domain Model & Database Schema

### Entity-Relationship Diagram

```mermaid
erDiagram
    USERS ||--o{ LOANS : "borrows"
    BOOKS ||--o{ LOANS : "licensed_by"
    USERS ||--o{ IDEMPOTENCY_KEYS : "owns"

    USERS {
        uuid id PK
        string username UK
        string password_hash
        string display_name
        timestamp created_at
    }

    BOOKS {
        uuid id PK
        string title
        jsonb authors
        string content_type "EBOOK | PERIODICAL"
        string category
        string publisher
        date published_date
        text description
        string language
        int page_count
        string isbn
        string issn
        string issue_number
        text search_text "title + authors + isbn + issn"
        int total_copies
        int available_copies
        bigint version
        timestamp created_at
        timestamp updated_at
    }

    LOANS {
        uuid id PK
        uuid user_id FK
        uuid book_id FK
        string status "ACTIVE | RETURNED | EXPIRED"
        timestamp borrowed_at
        timestamp due_at
        timestamp returned_at
        timestamp expired_at
    }

    IDEMPOTENCY_KEYS {
        uuid user_id PK
        string idempotency_key PK
        string request_hash
        int response_status
        jsonb response_body
        timestamp created_at
        timestamp expires_at
    }
```

### Critical Relational Constraints & Indexes

```sql
-- 1. License inventory invariants (never oversell or exceed total licenses)
ALTER TABLE books
  ADD CONSTRAINT chk_books_copies_bounds
  CHECK (total_copies >= 0 AND available_copies >= 0 AND available_copies <= total_copies);

-- 2. Prevent duplicate active loan of the same book by the same user
CREATE UNIQUE INDEX uq_loans_user_book_active
  ON loans (user_id, book_id)
  WHERE status = 'ACTIVE';

-- 3. Fast lookup for "my active loans" and expiry reclamation
CREATE INDEX idx_loans_user_status_borrowed
  ON loans (user_id, status, borrowed_at DESC);

CREATE INDEX idx_loans_active_due_at
  ON loans (due_at)
  WHERE status = 'ACTIVE';

CREATE INDEX idx_loans_book_active_due_at
  ON loans (book_id, due_at)
  WHERE status = 'ACTIVE';

-- 4. Bilingual (English + CJK) substring search via pg_trgm GIN + exact identifier/filter indexes
CREATE EXTENSION IF NOT EXISTS pg_trgm;
CREATE INDEX idx_books_search_trgm
  ON books USING gin (search_text gin_trgm_ops);
CREATE INDEX idx_books_isbn ON books (isbn) WHERE isbn IS NOT NULL;
CREATE INDEX idx_books_issn ON books (issn) WHERE issn IS NOT NULL;
CREATE INDEX idx_books_type_category ON books (content_type, category);
```

---

## 4. Authentication & Security Design

1. **Stateless JWT Bearer Auth:**
   - `POST /api/v1/auth/token` validates pre-seeded demo credentials (`alice@elibrary.dev`, `bob@elibrary.dev`) and returns a signed JWT (`sub = userId`, `exp = now + 3600s`).
   - Spring Security configures `SessionCreationPolicy.STATELESS` and validates `Authorization: Bearer <token>` on protected routes.
2. **Route Authorization Matrix:**

| Route / Operation | Access Level | Identity & Ownership Rule |
| :--- | :--- | :--- |
| `POST /api/v1/auth/token` | Public | Validates username & password |
| `GET /api/v1/books`, `GET /api/v1/books/{bookId}` | Public | Catalog browsing & details |
| GraphQL `Query.books`, `Query.book` | Public | Same read-only catalog visibility |
| `POST /api/v1/loans`, `GET /api/v1/loans` | Authenticated | `userId` derived strictly from JWT `sub` |
| `GET /api/v1/loans/{loanId}`, `/return`, `/access` | Authenticated | Enforces `loan.userId == sub` (else `403 FORBIDDEN`) |
| GraphQL `Query.myLoans` | Authenticated | `@PreAuthorize("isAuthenticated()")`, `userId` from JWT `sub` |

> **Security Design Principle:** `userId` is **never** accepted in request bodies or query parameters—eliminating IDOR / privilege escalation at the contract level.

---

## 5. REST API Contract Overview

Complete schemas, headers, and examples are defined in [openapi.yaml](../api/openapi.yaml).

| Method & Path | Summary | Success | Primary Error Codes |
| :--- | :--- | :--- | :--- |
| `POST /api/v1/auth/token` | Issue JWT token for demo users | `200 OK` | `400 VALIDATION_FAILED`, `401 UNAUTHORIZED` |
| `GET /api/v1/books` | Browse & filter books/periodicals | `200 OK` | `400 VALIDATION_FAILED` |
| `GET /api/v1/books/{bookId}` | Get full book/periodical details | `200 OK` | `400 VALIDATION_FAILED`, `404 RESOURCE_NOT_FOUND` |
| `POST /api/v1/loans` | Borrow a single book (optional `Idempotency-Key`) | `201 Created` | `401`, `404`, `409 BOOK_UNAVAILABLE` / `ALREADY_BORROWED` / `LOAN_LIMIT_EXCEEDED` / `REQUEST_IN_PROGRESS`, `422 IDEMPOTENCY_KEY_MISMATCH` |
| `GET /api/v1/loans` | View currently borrowed (`status=ACTIVE` default) or history | `200 OK` | `400 VALIDATION_FAILED`, `401 UNAUTHORIZED` |
| `GET /api/v1/loans/{loanId}` | Get specific loan details | `200 OK` | `401`, `403 FORBIDDEN`, `404 RESOURCE_NOT_FOUND` |
| `POST /api/v1/loans/{loanId}/return` | Return an active loan early (naturally idempotent) | `200 OK` | `401`, `403 FORBIDDEN`, `404`, `409 LOAN_ALREADY_EXPIRED` |
| `GET /api/v1/loans/{loanId}/access` | Get short-lived signed `readerUrl` | `200 OK` | `401`, `403 FORBIDDEN` / `LOAN_NOT_ACTIVE` / `LOAN_EXPIRED`, `404` |

### Pagination, Filtering & Allowlisted Sorting

- **Offset Pagination:** `page` (0-indexed, default `0`), `size` (default `20`, max `100`).
- **Allowlisted Sort Keys:** Only explicit fields (`title`, `publishedDate`, `availableCopies`, `createdAt` for books; `borrowedAt`, `dueAt` for loans) are accepted, preventing invalid-property errors or sort-based SQL issues.
- **Paginated Envelope:**
  ```json
  {
    "items": [ ... ],
    "page": {
      "number": 0,
      "size": 20,
      "totalElements": 42,
      "totalPages": 3,
      "hasNext": true,
      "hasPrevious": false
    }
  }
  ```

### Unified Catalog Representation (`EBOOK` vs `PERIODICAL`)

- `contentType: "EBOOK"` populates `isbn` (and `issn: null`, `issueNumber: null`).
- `contentType: "PERIODICAL"` populates `issn` and `issueNumber` (and `isbn: null`).
- Unavailable items remain in `GET /api/v1/books` with `availableCopies: 0, available: false` unless `?availableOnly=true` is passed.

---

## 6. GraphQL Secondary Adapter & Performance Design

Defined in [schema.graphqls](../api/schema.graphqls) at `/graphql`, sharing the exact same Application Services (`CatalogQueryService`, `LoanQueryService`) as REST.

### Example Combined Read Query

```graphql
query ReaderDashboard {
  books(
    filter: { contentType: EBOOK, availableOnly: true }
    page: { number: 0, size: 10 }
    sort: { field: PUBLISHED_DATE, direction: DESC }
  ) {
    items {
      id
      title
      authors
      availableCopies
      isbn
    }
    page {
      totalElements
      hasNext
    }
  }

  myLoans(status: ACTIVE, page: { number: 0, size: 5 }) {
    items {
      id
      status
      dueAt
      book {
        id
        title
        contentType
      }
    }
  }
}
```

### N+1 Prevention via `@BatchMapping` (DataLoader)

- **Naive resolver problem:** Fetching `myLoans` (5 loans) and resolving `Loan.book` per item issues `1` query for `loans` + `5` separate `SELECT * FROM books WHERE id = ?` queries (**N+1**).
- **Spring for GraphQL solution:** `@BatchMapping(typeName = "Loan", field = "book")` collects all `bookId`s across the page and resolves them in **1 single query** (`SELECT * FROM books WHERE id IN (:bookIds)`), returning `Map<Loan, Book>`.
- **Abuse Guardrails:** Configure `MaxQueryDepthInstrumentation` (e.g. max depth `6`) and `MaxQueryComplexityInstrumentation` to protect the backend from deeply nested or wide queries.

---

## 7. Concurrency, Hybrid Reclamation & Idempotency Flows

### How All 4 Race Conditions Are Neutralized

| Race Condition | Failure Mode Without Guard | Atomic Guard in This Design |
| :--- | :--- | :--- |
| **1. Last-copy oversell** | Two users read `availableCopies = 1` and both borrow (`availableCopies = -1`) | Atomic conditional update: `UPDATE books SET available_copies = available_copies - 1 WHERE id = :bookId AND available_copies > 0` + DB `CHECK` constraint. |
| **2. Double-click duplicate borrow** | User sends 2 concurrent `POST /api/v1/loans` for the same book | Partial unique index `UNIQUE (user_id, book_id) WHERE status = 'ACTIVE'` rejects the second insert with `409 ALREADY_BORROWED` (or replays if `Idempotency-Key` matches). |
| **3. Max-quota bypass (5 loans)** | User with 4 active loans borrows 2 different books concurrently -> 6 active loans | Acquire row lock `SELECT id FROM users WHERE id = :userId FOR UPDATE` at the start of the borrow transaction before counting `ACTIVE` loans. |
| **4. Return vs. Auto-Expiry race** | User calls `/return` at the exact millisecond the expiry worker marks the loan `EXPIRED` | Conditional state transition: `UPDATE loans SET status = :targetStatus, ... WHERE id = :loanId AND status = 'ACTIVE'`. Only the caller whose `UPDATE` affects `1` row increments `available_copies`. |

### Hybrid Automatic Digital Revocation

1. **Zero-Lag Lazy Reclamation (on Borrow):** Inside `POST /api/v1/loans`, if `UPDATE books ... WHERE available_copies > 0` affects `0` rows, `LoanCommandService` checks for any `ACTIVE` loans on `bookId` with `due_at <= now`, atomically marks them `EXPIRED` (`WHERE status = 'ACTIVE'`), releases their copies, and retries the atomic decrement before returning `409 BOOK_UNAVAILABLE`.
2. **Background `@Scheduled` Sweep:** Runs periodically (e.g., every 60s) in bounded batches to mark `ACTIVE` loans with `due_at <= now` as `EXPIRED` and release `availableCopies` so catalog counts stay fresh. *(In multi-instance deployments: use `FOR UPDATE SKIP LOCKED` + ShedLock.)*
3. **Read-Time Enforcement:** `GET /api/v1/loans?status=ACTIVE`, GraphQL `myLoans(status: ACTIVE)`, and `GET /api/v1/loans/{loanId}/access` always check `dueAt > now`, preventing reading past expiration even during the sweep interval.

### Concurrent Borrow + `Idempotency-Key` Sequence

```mermaid
sequenceDiagram
    autonumber
    actor Client
    participant Ctrl as LoanController
    participant Svc as LoanCommandService
    participant DB as PostgreSQL (Single @Transactional)

    Client->>Ctrl: POST /api/v1/loans {bookId}<br/>Header: Idempotency-Key: k1
    Ctrl->>Svc: borrowBook(userId, bookId, k1, payloadHash)
    Svc->>DB: BEGIN TRANSACTION
    Svc->>DB: INSERT INTO idempotency_keys (user_id, k1, IN_PROGRESS) ON CONFLICT DO NOTHING
    alt Key already exists
        Svc->>DB: SELECT * FROM idempotency_keys WHERE user_id = ? AND idempotency_key = k1
        alt Different request_hash
            Svc-->>Client: 422 IDEMPOTENCY_KEY_MISMATCH
        else Still IN_PROGRESS
            Svc-->>Client: 409 REQUEST_IN_PROGRESS
        else Completed
            Svc-->>Client: Replay stored 201 Created + response_body
        end
    else New Idempotency-Key (or header omitted)
        Svc->>DB: SELECT id FROM users WHERE id = :userId FOR UPDATE
        Svc->>DB: Check active loans < 5 (ACTIVE AND due_at > now)
        Svc->>DB: UPDATE books SET available_copies = available_copies - 1 WHERE id = :bookId AND available_copies > 0
        opt 0 rows updated (try lazy reclamation)
            Svc->>DB: Reclaim expired ACTIVE loans for :bookId (due_at <= now) & retry decrement
        end
        Svc->>DB: INSERT INTO loans (id, user_id, book_id, ACTIVE, now, now+14d)
        Svc->>DB: UPDATE idempotency_keys SET response_status=201, response_body=...
        Svc->>DB: COMMIT
        Svc-->>Client: 201 Created + Location + LoanResponse
    end
```

---

## 8. Error Handling Contract (RFC 9457 + GraphQL Extensions)

All REST errors return `Content-Type: application/problem+json` using Spring Boot 3's `ProblemDetail` with consistent extension properties (`errorCode`, `timestamp`, `traceId`, and `fieldErrors` when applicable).

### Canonical Error Code Catalog

| `errorCode` | HTTP | GraphQL `classification` | Trigger Condition |
| :--- | :---: | :--- | :--- |
| `VALIDATION_FAILED` | `400` | `BAD_REQUEST` | Malformed UUID, invalid `page`/`size`/`sort`, missing required field |
| `UNAUTHORIZED` | `401` | `UNAUTHORIZED` | Missing, expired, or invalid JWT / bad login credentials |
| `FORBIDDEN` | `403` | `FORBIDDEN` | Attempting to view, return, or read another user's loan |
| `LOAN_NOT_ACTIVE` | `403` | `FORBIDDEN` | Requesting `/access` on a loan that is already `RETURNED` |
| `LOAN_EXPIRED` | `403` | `FORBIDDEN` | Requesting `/access` on an `ACTIVE` loan past `dueAt` or an `EXPIRED` loan |
| `RESOURCE_NOT_FOUND` | `404` | `NOT_FOUND` | `bookId` or `loanId` does not exist |
| `BOOK_UNAVAILABLE` | `409` | `CONFLICT` | `availableCopies == 0` even after lazy reclamation |
| `ALREADY_BORROWED` | `409` | `CONFLICT` | User already holds an active loan for this `bookId` |
| `LOAN_LIMIT_EXCEEDED` | `409` | `CONFLICT` | User already holds the maximum of 5 concurrent active loans |
| `LOAN_ALREADY_EXPIRED` | `409` | `CONFLICT` | Calling `/return` after the loan expired (`EXPIRED` or `dueAt <= now`) |
| `REQUEST_IN_PROGRESS` | `409` | `CONFLICT` | Concurrent retry of an in-flight `Idempotency-Key` |
| `IDEMPOTENCY_KEY_MISMATCH` | `422` | `BAD_REQUEST` | Reusing an `Idempotency-Key` with a different `bookId` payload |
| `INTERNAL_ERROR` | `500` | `INTERNAL_ERROR` | Unhandled server exception (stack trace suppressed; `traceId` logged) |

### Error Payload Examples

**REST `409 Conflict` (`application/problem+json`):**

```json
{
  "type": "https://api.elibrary.dev/errors/book-unavailable",
  "title": "Book Unavailable",
  "status": 409,
  "detail": "No available digital licenses remain for book 01944a2b-1111-7000-8000-000000000101.",
  "instance": "/api/v1/loans",
  "errorCode": "BOOK_UNAVAILABLE",
  "timestamp": "2026-12-28T07:00:00Z",
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736"
}
```

**GraphQL Error (`errors[].extensions`):**

```json
{
  "errors": [
    {
      "message": "Book with id 01944a2b-0000-7000-8000-000000000000 was not found.",
      "path": ["book"],
      "extensions": {
        "errorCode": "RESOURCE_NOT_FOUND",
        "classification": "NOT_FOUND",
        "timestamp": "2026-12-28T07:00:00Z",
        "traceId": "f1a2b3c4d5e67890f1a2b3c4d5e67890"
      }
    }
  ],
  "data": null
}
```

---

## 9. Design Decisions & Trade-offs (README-Ready Summary)

1. **REST Primary + Read-Focused GraphQL Secondary Adapter:**
   - *Decision:* Keep all write commands (`borrow`, `return`) on REST while exposing GraphQL for catalog reads and `myLoans`.
   - *Trade-off:* Avoids duplicating idempotency/HTTP-status semantics in GraphQL mutations while proving protocol-agnostic Application Services and `@BatchMapping` N+1 optimization. *Extension:* GraphQL mutations can be added later over the same `LoanCommandService`.
2. **Unified `Book` Resource (`contentType: EBOOK | PERIODICAL`) vs. Polymorphic Subtypes:**
   - *Decision:* Single `/api/v1/books` endpoint and `books` table with `contentType` and nullable `isbn` / `issn` / `issueNumber`.
   - *Trade-off:* Eliminates JPA inheritance joins and `oneOf` DTO complexity within a 4–6h scope while supporting both content types cleanly. *Extension:* Split into `publication_metadata` subtype tables if periodicals later gain complex issue hierarchies.
3. **Finite Concurrent Digital Licenses vs. Unlimited Copies / Per-Copy Entities:**
   - *Decision:* Counter-based license pool (`totalCopies`, `availableCopies`) on `Book`.
   - *Trade-off:* Directly enables high-concurrency atomic decrement/increment testing without adding an extra `DigitalCopy` join table.
4. **Single-Book `Loan` vs. Multi-Book Checkout Cart:**
   - *Decision:* One `Loan` per borrowed title (`POST /api/v1/loans { bookId }`).
   - *Trade-off:* Matches e-library UX (independent 14-day clocks and early returns) and avoids multi-row lock ordering deadlocks and partial-failure semantics.
5. **Automatic Digital Revocation (`EXPIRED`) vs. Explicit Return Only (`overdue`):**
   - *Decision:* Model real e-library DRM revocation (`ACTIVE -> RETURNED | EXPIRED`) using hybrid lazy + `@Scheduled` reclamation.
   - *Trade-off:* Slightly more state-machine surface than explicit-only return, but prevents inactive users from locking scarce licenses indefinitely and showcases atomic `WHERE status = 'ACTIVE'` transitions.
6. **DB-Backed `idempotency_keys` Table vs. Redis-Only:**
   - *Decision:* Store `idempotency_keys` in the same RDBMS transaction as `loans` and `books`.
   - *Trade-off:* Guarantees atomicity without dual-write failure or requiring Redis locally. *Production path:* Put Redis `SET NX` in front as a low-latency fast path while keeping the DB constraint as the source of truth.
7. **Offset Pagination (`page`, `size`) vs. Cursor/Keyset Pagination:**
   - *Decision:* Offset pagination on a low-churn catalog so users can jump by page number (`totalPages`).
   - *Trade-off:* `OFFSET` degrades at very high page numbers (`O(offset)`), so `size` is capped at `100`. *Production path:* Switch loan history or multi-million-row catalogs to keyset pagination (`WHERE (created_at, id) < (?, ?)`).
8. **Production Evolution Beyond Take-Home Scope:**
   - Multi-instance scheduler safety via **ShedLock** + `FOR UPDATE SKIP LOCKED`.
   - **Redis** read-through caching for hot catalog items (`GET /api/v1/books/{id}`) with event-driven or short-TTL invalidation.
   - **Kafka** domain events (`LoanCreatedEvent`, `LoanReturnedEvent`, `LoanExpiredEvent`) via the **Transactional Outbox** pattern for notifications, analytics, and search indexing.
   - Real **OAuth2 / OIDC** IdP integration replacing the demo `/auth/token` issuer, and **CloudFront/S3 signed URLs** behind `/loans/{loanId}/access`.

---

## 10. High Availability, Scalability, Performance & Throughput Thresholds

### 10.1 Current-State Throughput Baseline (Pure RDBMS, Multi-Pod Safe)

Even without Redis, the current design is **safe across `N` stateless Spring Boot pods** because correctness is anchored in a single ACID PostgreSQL/MySQL primary:
- `SELECT ... FOR UPDATE` on `users` serializes concurrent borrows **only per user** (Alice and Bob never contend on each other).
- `UPDATE books SET available_copies = available_copies - 1 WHERE id = :bookId AND available_copies > 0` holds a row lock on the target book only for the brief transaction window (~2–10 ms).
- The partial unique index `uq_loans_user_book_active` and `idempotency_keys` primary key enforce strict invariants across all app replicas.

| Workload Profile | Estimated Current Capacity (Single Tuned Primary + NVMe + HikariCP) | Primary Bottleneck |
| :--- | :--- | :--- |
| **Catalog Reads** (`GET /books`, `GET /books/{id}`) | **~2,000 – 5,000 QPS** *(lower for `q=` substring search)* | DB CPU / I/O; full-text `ILIKE` scans |
| **Distributed Borrows** (`POST /loans` across many titles) | **~500 – 2,000 TPS** | Primary write IOPS / WAL fsync throughput |
| **Hot-Book Spike** (concurrent borrows targeting the **same** 1 title) | **~100 – 200 TPS on that single title** | Row-lock contention on `books.id` causing **HikariCP connection-pool starvation** across unrelated endpoints |

### 10.2 When Redis & Distributed Locks Are Actually Needed

A Redis distributed lock (`SET NX` / Redisson) should **never replace database ACID constraints** as the source of truth—JVM GC pauses, lock TTL expiration, or asynchronous Redis replication failover can still violate mutual exclusion if the database lacks atomic checks. Instead, introduce Redis only at concrete workload thresholds:

| Trigger / Threshold | Problem in Current State | Right Redis / DB Pattern |
| :--- | :--- | :--- |
| **1. Hot-Book Spikes** *(> ~100–200 TPS on 1 title, or HikariCP pool wait > 70%)* | Thousands of requests for a scarce bestseller pile up behind 1 DB row lock and exhaust HikariCP connections. | **Redis Lua Atomic Counter (Admission Gate)** — not a mutex lock. Lua decrements cached stock in `<1 ms`: excess requests fail fast with `409 BOOK_UNAVAILABLE`, and only license winners hit Postgres (**20,000+ QPS** on 1 hot title). |
| **2. Multi-Instance `@Scheduled` Expiry** *(`>= 2` app pods)* | Multiple replicas scan and compete for the same expired `ACTIVE` loans at the same tick. | **ShedLock** (Redis or JDBC lock table) for single-leader sweeps, *or* stay DB-only with **`SELECT ... FOR UPDATE SKIP LOCKED LIMIT 100`** so pods partition work safely in parallel. |
| **3. High Read Traffic** *(> ~3,000–5,000 read QPS or p99 > 50 ms)* | Repeated catalog reads consume primary DB CPU. | **Redis Read-Through Cache** (separating immutable book metadata from volatile `availableCopies`) + **DB Read Replicas** (keeping post-write user reads like `GET /loans` on primary / read-your-own-writes). |
| **4. Cross-Service / Sharded DB** *(> ~2,000–5,000 write TPS)* or **Cross-Pod Rate Limiting** | `users` and `books`/`loans` reside in separate databases/services (no single-DB transaction), or API abuse requires shared throttling. | **Redis Distributed Lock (`SET NX PX` / Redisson)** or **Token-Bucket Rate Limiter**, still backed by DB unique constraints and Transactional Outbox idempotency. |

### 10.3 High Availability & Resilience Blueprint

- **Stateless Multi-AZ App Tier:** Stateless JWT enables horizontal autoscaling (Kubernetes HPA) across Availability Zones with `PodDisruptionBudget`, Actuator `/actuator/health/liveness` & `/readiness` probes, and `server.shutdown=graceful` so in-flight DB transactions drain cleanly during deploys.
- **Database HA & Safe Schema Evolution:** Primary + Standby RDBMS across AZs with automated failover, paired with expand-and-contract **Flyway** migrations that avoid table-locking DDL.
- **Cache Failure Isolation:** Redis Sentinel/Cluster fronted by **Resilience4j** (Circuit Breaker + Bulkhead + TimeLimiter) so a Redis outage degrades gracefully to the DB without cascading failures.
- **Async Decoupling & Media Offload:** Non-critical side effects (notifications, audit analytics, search index updates) emit `outbox_events` inside the borrow/return transaction and relay to **Kafka** asynchronously. Digital book streams are served via **CDN/S3 signed URLs** from `/loans/{loanId}/access` rather than flowing through Spring Boot pods.
- **Observability:** End-to-end `X-Trace-Id` propagation (Micrometer + OpenTelemetry) in logs and RFC 9457 error responses, tracking p95/p99 latency, `409` conflict ratios, HikariCP pending threads, and expiry sweep lag.

### 10.4 Evolution Ladder & Take-Home Boundary

| Stage | Architecture Scope | Target Scale & When to Adopt |
| :--- | :--- | :--- |
| **Stage 1 — Current Take-Home Design** | Stateless Spring Boot + PostgreSQL/MySQL ACID (atomic conditional updates, partial unique index, `idempotency_keys`, `SKIP LOCKED`-ready reclamation) | Up to ~1.5k write TPS / ~5k read QPS; zero Redis setup overhead for reviewers. |
| **Stage 2 — Growth & Hot-Title Protection** | Add Redis metadata cache, **Redis Lua atomic counter gate**, ShedLock (or `SKIP LOCKED`), and DB Read Replicas | Hot-title spikes (> 100–200 TPS on 1 book) or read traffic > 3k–5k QPS. |
| **Stage 3 — Distributed / Microservices** | Split Catalog vs. Lending services, shard DBs, **Kafka + Transactional Outbox**, Elasticsearch (`q=`), Redis distributed locks & rate limits | Multi-region / > 5k write TPS or decoupled domain teams. |

---

## 11. Catalog Search Architecture (`CatalogSearchPort`)

### 11.1 Hexagonal Search Port

To keep catalog search fast today and cleanly evolvable at scale, both the REST adapter (`GET /api/v1/books`) and GraphQL adapter (`Query.books`) query through an application-layer **`CatalogSearchPort`** interface:
- **Stage 1 (Current):** `PostgresCatalogSearchAdapter` using PostgreSQL 16 **`pg_trgm` GIN** + exact/filtered B-tree indexes.
- **Stage 2/3 (Production Scale):** Swap in `ElasticsearchCatalogSearchAdapter` (synced asynchronously via Transactional Outbox + Kafka) with zero changes to controllers, GraphQL resolvers, or domain policies.

### 11.2 Stage 1 Implementation — PostgreSQL 16 `pg_trgm` GIN + Exact B-Tree Filters

- **Denormalized `search_text` column:** Combines `title`, `authors`, `isbn`, and `issn` into a single normalized text column updated on write (or generated/trigger-maintained).
- **Indexed Bilingual Substring Matching:** Creating `idx_books_search_trgm USING gin (search_text gin_trgm_ops)` lets PostgreSQL execute `search_text ILIKE '%' || :q || '%'` via an index scan instead of a full table scan. It handles both **English partial substrings** (e.g., `"klepp"` -> `"Martin Kleppmann"`) and **Chinese/CJK substrings** (e.g., `"系統"` -> `"系統設計"`), and optionally supports typo-tolerant `similarity()` ranking.
- **Structured Filters & Exact Identifiers:** `isbn`, `issn`, `content_type`, and `category` use partial/composite B-tree indexes (`idx_books_isbn`, `idx_books_issn`, `idx_books_type_category`), while `availableOnly=true` filters `available_copies > 0` with real-time transactional accuracy (zero search-index staleness).

### 11.3 Why PostgreSQL 16 over MySQL 8 for This Project

| Dimension | PostgreSQL 16 (Chosen) | MySQL 8 (Alternative) |
| :--- | :--- | :--- |
| **Partial Unique / Filtered Indexes** | Native 1-line `WHERE status = 'ACTIVE'` on `uq_loans_user_book_active` and `idx_loans_active_due_at`; historical rows stay unindexed. | Requires a generated column (`IF(status='ACTIVE', book_id, NULL)`) for uniqueness and cannot filter `due_at` index. |
| **English + CJK Search (`q=`)** | `pg_trgm` GIN accelerates standard `ILIKE '%q%'` directly for partial English and CJK substrings. | `FULLTEXT ... WITH PARSER ngram` (`ngram_token_size=2`) has 1-char minimum length and InnoDB stopword quirks. |
| **Concurrency / Deadlock Profile** | `READ COMMITTED` MVCC avoids InnoDB next-key/gap-lock deadlocks under concurrent inserts/updates. | Default `REPEATABLE READ` gap locks increase deadlock risk under high-contention borrows. |
| **Semi-Structured Columns** | Native `JSONB` for `books.authors` and `idempotency_keys.response_body`. | `JSON` type with heavier indexing ergonomics. |
| **Testcontainers DevEx** | Lightweight `postgres:16-alpine` boots quickly in integration tests. | Heavier container footprint and slower cold startup. |

### 11.4 Stage 2/3 Scaling — Elasticsearch / OpenSearch (> ~500k Titles)

Once the catalog exceeds ~500k titles or requires weighted BM25 relevance, synonym expansion, fuzzy typo tolerance, or faceted counts:
1. Book mutations publish `BookUpserted` / `BookRemoved` events through the **Transactional Outbox -> Kafka** to index documents into Elasticsearch / OpenSearch (using English analyzers + `ik_max_word` for CJK).
2. `ElasticsearchCatalogSearchAdapter` resolves matching `bookId` pages, while live `availableCopies` continues to be served authoritatively from PostgreSQL / Redis so users never see stale availability.
