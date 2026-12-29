CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE TABLE users (
    id            UUID PRIMARY KEY,
    username      VARCHAR(255) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    display_name  VARCHAR(255) NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE TABLE books (
    id               UUID PRIMARY KEY,
    title            VARCHAR(500) NOT NULL,
    authors          JSONB        NOT NULL,
    content_type     VARCHAR(32)  NOT NULL,
    category         VARCHAR(120) NOT NULL,
    publisher        VARCHAR(255) NOT NULL,
    published_date   DATE         NOT NULL,
    description      TEXT         NOT NULL,
    language         VARCHAR(16)  NOT NULL,
    page_count       INTEGER,
    isbn             VARCHAR(32),
    issn             VARCHAR(32),
    issue_number     VARCHAR(120),
    search_text      TEXT         NOT NULL,
    total_copies     INTEGER      NOT NULL,
    available_copies INTEGER      NOT NULL,
    version          BIGINT       NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_books_copies_bounds
        CHECK (total_copies >= 0 AND available_copies >= 0 AND available_copies <= total_copies),
    CONSTRAINT chk_books_content_type
        CHECK (content_type IN ('EBOOK', 'PERIODICAL'))
);

CREATE TABLE loans (
    id          UUID PRIMARY KEY,
    user_id     UUID        NOT NULL REFERENCES users (id),
    book_id     UUID        NOT NULL REFERENCES books (id),
    status      VARCHAR(32) NOT NULL,
    borrowed_at TIMESTAMPTZ NOT NULL,
    due_at      TIMESTAMPTZ NOT NULL,
    returned_at TIMESTAMPTZ,
    expired_at  TIMESTAMPTZ,
    CONSTRAINT chk_loans_status
        CHECK (status IN ('ACTIVE', 'RETURNED', 'EXPIRED'))
);

CREATE TABLE idempotency_keys (
    user_id         UUID         NOT NULL REFERENCES users (id),
    idempotency_key VARCHAR(128) NOT NULL,
    request_hash    VARCHAR(64)  NOT NULL,
    status          VARCHAR(32)  NOT NULL,
    response_status INTEGER,
    response_body   JSONB,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    expires_at      TIMESTAMPTZ  NOT NULL,
    PRIMARY KEY (user_id, idempotency_key),
    CONSTRAINT chk_idempotency_status
        CHECK (status IN ('IN_PROGRESS', 'COMPLETED'))
);

-- Prevent duplicate active loan of the same book by the same user
CREATE UNIQUE INDEX uq_loans_user_book_active
    ON loans (user_id, book_id)
    WHERE status = 'ACTIVE';

-- Fast lookup for user's active/historical loans and expiry reclamation
CREATE INDEX idx_loans_user_status_borrowed
    ON loans (user_id, status, borrowed_at DESC);

CREATE INDEX idx_loans_active_due_at
    ON loans (due_at)
    WHERE status = 'ACTIVE';

CREATE INDEX idx_loans_book_active_due_at
    ON loans (book_id, due_at)
    WHERE status = 'ACTIVE';

-- Bilingual (English + CJK) substring search + exact identifier/filter indexes
CREATE INDEX idx_books_search_trgm
    ON books USING gin (search_text gin_trgm_ops);

CREATE INDEX idx_books_isbn
    ON books (isbn)
    WHERE isbn IS NOT NULL;

CREATE INDEX idx_books_issn
    ON books (issn)
    WHERE issn IS NOT NULL;

CREATE INDEX idx_books_type_category
    ON books (content_type, category);

CREATE INDEX idx_idempotency_expires_at
    ON idempotency_keys (expires_at);
