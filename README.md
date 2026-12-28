# E-Library Service

API & Backend Architecture Design Package for the **E-Library Service** (Java 21 · Spring Boot 3 · PostgreSQL 16), featuring a complete RESTful primary API, a read-focused GraphQL secondary adapter, stateless JWT security, concurrency-safe digital licensing, hybrid auto-expiration, and RFC 9457 error handling.

## Documentation & Specifications

- **Architecture & Engineering Design Spec:** [docs/api-design.md](docs/api-design.md)
- **OpenAPI 3.1.0 Specification (REST Primary Adapter):** [api/openapi.yaml](api/openapi.yaml)
- **GraphQL SDL Schema (Read-Only Secondary Adapter):** [api/schema.graphqls](api/schema.graphqls)

## Key Architectural Highlights

- **Clean / Hexagonal Architecture:** Protocol-agnostic Application Services sit behind two inbound adapters:
  - **REST (`/api/v1/**`):** Complete CRUD/command contract for auth, catalog browsing, single-book borrowing, early returns, active/historical loans, and signed reading access URLs.
  - **GraphQL (`/graphql`):** Read-focused queries (`books`, `book`, `myLoans`) using Spring for GraphQL `@BatchMapping` (DataLoader) to eliminate N+1 SQL queries.
- **Stateless JWT Authentication:** Spring Security Bearer auth via `POST /api/v1/auth/token` for pre-seeded demo users; `userId` is always derived from the verified JWT `sub` claim.
- **Unified Catalog Domain:** `EBOOK` (`isbn`) and `PERIODICAL` (`issn`, `issueNumber`) modeled cleanly under `/api/v1/books` with finite concurrent digital licenses (`totalCopies`, `availableCopies`).
- **Concurrency & Hybrid Auto-Revocation (`ACTIVE -> RETURNED | EXPIRED`):**
  - Atomic conditional license decrements (`WHERE available_copies > 0`), partial unique index on active user+book loans, row-locked per-user quota checks (max 5 active loans), and atomic `WHERE status = 'ACTIVE'` transitions on return vs. expiry.
  - Lazy on-demand reclamation on borrow (zero false-409 lag) paired with a `@Scheduled` background sweep.
  - Optional `Idempotency-Key` header on `POST /api/v1/loans` persisted in `idempotency_keys` within the same `@Transactional` boundary, plus naturally idempotent `POST /api/v1/loans/{loanId}/return`.
- **Bilingual Catalog Search (`CatalogSearchPort`):** PostgreSQL 16 `pg_trgm` GIN index on `search_text` (`title + authors + isbn + issn`) for fast indexed English & CJK substring matching, cleanly swappable to Elasticsearch/OpenSearch at Stage 2/3 scale.
- **Standardized Error Contract:** RFC 9457 Problem Details (`application/problem+json`) with canonical `errorCode`, `traceId`, `timestamp`, and `fieldErrors[]`, mirrored in GraphQL `errors[].extensions`.
- **Production HA & Throughput Blueprint:** Documented baseline throughput ceilings, exact Redis Lua / distributed-lock triggers, and multi-AZ resilience in [docs/api-design.md](docs/api-design.md).

## Repository Structure

```text
.
├── api/
│   ├── openapi.yaml        # OpenAPI 3.1.0 specification (8 operations across 7 paths)
│   └── schema.graphqls     # GraphQL SDL schema (read-only adapter + DataLoader notes)
├── docs/
│   └── api-design.md       # Full architecture, ERD, sequence flows, error catalog & trade-offs
├── .gitignore
└── README.md
```

## Planned Spring Boot 3 Implementation Layout

Once implemented, the Java 21 / Spring Boot 3 service maps directly onto the hexagonal package structure documented in [docs/api-design.md](docs/api-design.md):
- `com.elibrary.adapter.in.rest` (Spring MVC + `ProblemDetail` exception handler)
- `com.elibrary.adapter.in.graphql` (`@QueryMapping` + `@BatchMapping`)
- `com.elibrary.adapter.in.scheduler` (`@Scheduled` loan expiry reclamation)
- `com.elibrary.application` (use-case ports & transactional services)
- `com.elibrary.domain` (pure domain models, rules & typed exceptions)
- `com.elibrary.adapter.out.persistence` (Spring Data JPA + PostgreSQL 16)
