package com.elibrary.domain.exception;

import org.springframework.graphql.execution.ErrorType;
import org.springframework.http.HttpStatus;

/** Canonical error codes shared across REST (RFC 9457 Problem Details) and GraphQL extensions. */
public enum ErrorCode {
    VALIDATION_FAILED(HttpStatus.BAD_REQUEST, "validation-failed", "Validation Failed", ErrorType.BAD_REQUEST),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "unauthorized", "Unauthorized", ErrorType.UNAUTHORIZED),
    FORBIDDEN(HttpStatus.FORBIDDEN, "forbidden", "Forbidden", ErrorType.FORBIDDEN),
    LOAN_NOT_ACTIVE(HttpStatus.FORBIDDEN, "loan-not-active", "Loan Not Active", ErrorType.FORBIDDEN),
    LOAN_EXPIRED(HttpStatus.FORBIDDEN, "loan-expired", "Loan Expired", ErrorType.FORBIDDEN),
    RESOURCE_NOT_FOUND(HttpStatus.NOT_FOUND, "resource-not-found", "Resource Not Found", ErrorType.NOT_FOUND),
    BOOK_UNAVAILABLE(HttpStatus.CONFLICT, "book-unavailable", "Book Unavailable", ErrorType.BAD_REQUEST),
    ALREADY_BORROWED(HttpStatus.CONFLICT, "already-borrowed", "Already Borrowed", ErrorType.BAD_REQUEST),
    LOAN_LIMIT_EXCEEDED(HttpStatus.CONFLICT, "loan-limit-exceeded", "Loan Limit Exceeded", ErrorType.BAD_REQUEST),
    LOAN_ALREADY_EXPIRED(HttpStatus.CONFLICT, "loan-already-expired", "Loan Already Expired", ErrorType.BAD_REQUEST),
    REQUEST_IN_PROGRESS(HttpStatus.CONFLICT, "request-in-progress", "Request In Progress", ErrorType.BAD_REQUEST),
    IDEMPOTENCY_KEY_MISMATCH(HttpStatus.UNPROCESSABLE_ENTITY, "idempotency-key-mismatch", "Idempotency Key Mismatch", ErrorType.BAD_REQUEST),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "internal-error", "Internal Server Error", ErrorType.INTERNAL_ERROR);

    private static final String ERROR_TYPE_BASE = "https://api.elibrary.dev/errors/";

    private final HttpStatus httpStatus;
    private final String typeSlug;
    private final String title;
    private final ErrorType graphQlErrorType;

    ErrorCode(HttpStatus httpStatus, String typeSlug, String title, ErrorType graphQlErrorType) {
        this.httpStatus = httpStatus;
        this.typeSlug = typeSlug;
        this.title = title;
        this.graphQlErrorType = graphQlErrorType;
    }

    public HttpStatus httpStatus() {
        return httpStatus;
    }

    public String typeUri() {
        return ERROR_TYPE_BASE + typeSlug;
    }

    public String title() {
        return title;
    }

    public ErrorType graphQlErrorType() {
        return graphQlErrorType;
    }

    /** Classification string aligned with docs/api-design.md Section 8. */
    public String graphQlClassification() {
        return httpStatus == HttpStatus.CONFLICT ? "CONFLICT" : graphQlErrorType.name();
    }
}
