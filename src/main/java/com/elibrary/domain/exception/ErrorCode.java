package com.elibrary.domain.exception;

/** Canonical domain error codes shared across all inbound adapters (REST and GraphQL). */
public enum ErrorCode {
    VALIDATION_FAILED("validation-failed", "Validation Failed"),
    UNAUTHORIZED("unauthorized", "Unauthorized"),
    FORBIDDEN("forbidden", "Forbidden"),
    LOAN_NOT_ACTIVE("loan-not-active", "Loan Not Active"),
    LOAN_EXPIRED("loan-expired", "Loan Expired"),
    RESOURCE_NOT_FOUND("resource-not-found", "Resource Not Found"),
    BOOK_UNAVAILABLE("book-unavailable", "Book Unavailable"),
    ALREADY_BORROWED("already-borrowed", "Already Borrowed"),
    LOAN_LIMIT_EXCEEDED("loan-limit-exceeded", "Loan Limit Exceeded"),
    LOAN_ALREADY_EXPIRED("loan-already-expired", "Loan Already Expired"),
    REQUEST_IN_PROGRESS("request-in-progress", "Request In Progress"),
    IDEMPOTENCY_KEY_MISMATCH("idempotency-key-mismatch", "Idempotency Key Mismatch"),
    INTERNAL_ERROR("internal-error", "Internal Server Error");

    private static final String ERROR_TYPE_BASE = "https://api.elibrary.dev/errors/";

    private final String typeSlug;
    private final String title;

    ErrorCode(String typeSlug, String title) {
        this.typeSlug = typeSlug;
        this.title = title;
    }

    public String typeUri() {
        return ERROR_TYPE_BASE + typeSlug;
    }

    public String title() {
        return title;
    }
}
