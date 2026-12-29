package com.elibrary.adapter.in.rest.dto;

public record PageMetadataResponse(
        int number,
        int size,
        long totalElements,
        int totalPages,
        boolean hasNext,
        boolean hasPrevious
) {
}
