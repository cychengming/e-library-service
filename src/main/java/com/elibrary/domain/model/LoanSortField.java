package com.elibrary.domain.model;

import com.elibrary.domain.exception.DomainException;
import com.elibrary.domain.exception.ErrorCode;

public enum LoanSortField {
    BORROWED_AT("borrowedAt"),
    DUE_AT("dueAt");

    private final String restName;

    LoanSortField(String restName) {
        this.restName = restName;
    }

    public String restName() {
        return restName;
    }

    public static LoanSortField fromRestName(String name) {
        for (LoanSortField field : values()) {
            if (field.restName.equals(name)) {
                return field;
            }
        }
        throw new DomainException(ErrorCode.VALIDATION_FAILED, "Unsupported sort field: " + name);
    }
}
