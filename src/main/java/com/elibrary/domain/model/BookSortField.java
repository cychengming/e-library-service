package com.elibrary.domain.model;

import com.elibrary.domain.exception.DomainException;
import com.elibrary.domain.exception.ErrorCode;

public enum BookSortField {
    TITLE("title"),
    PUBLISHED_DATE("publishedDate"),
    AVAILABLE_COPIES("availableCopies"),
    CREATED_AT("createdAt");

    private final String restName;

    BookSortField(String restName) {
        this.restName = restName;
    }

    public String restName() {
        return restName;
    }

    public static BookSortField fromRestName(String name) {
        for (BookSortField field : values()) {
            if (field.restName.equals(name)) {
                return field;
            }
        }
        throw new DomainException(ErrorCode.VALIDATION_FAILED, "Unsupported sort field: " + name);
    }
}
