package com.elibrary.domain.exception;

import java.util.Collections;
import java.util.List;

public class DomainException extends RuntimeException {

    private final ErrorCode errorCode;
    private final List<FieldViolation> fieldViolations;

    public DomainException(ErrorCode errorCode, String message) {
        this(errorCode, message, List.of());
    }

    public DomainException(ErrorCode errorCode, String message, List<FieldViolation> fieldViolations) {
        super(message);
        this.errorCode = errorCode;
        this.fieldViolations = fieldViolations == null ? List.of() : List.copyOf(fieldViolations);
    }

    public ErrorCode errorCode() {
        return errorCode;
    }

    public List<FieldViolation> fieldViolations() {
        return Collections.unmodifiableList(fieldViolations);
    }

    public record FieldViolation(String field, String message, Object rejectedValue) {
    }
}
