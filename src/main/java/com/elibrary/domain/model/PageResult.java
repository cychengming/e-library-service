package com.elibrary.domain.model;

import java.util.List;
import java.util.function.Function;

public record PageResult<T>(
        List<T> items,
        int number,
        int size,
        long totalElements,
        int totalPages,
        boolean hasNext,
        boolean hasPrevious
) {
    public <U> PageResult<U> map(Function<T, U> mapper) {
        return new PageResult<>(
                items.stream().map(mapper).toList(),
                number,
                size,
                totalElements,
                totalPages,
                hasNext,
                hasPrevious
        );
    }
}
