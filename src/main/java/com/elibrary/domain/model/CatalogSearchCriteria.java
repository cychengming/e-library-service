package com.elibrary.domain.model;

public record CatalogSearchCriteria(
        String query,
        ContentType contentType,
        String category,
        boolean availableOnly,
        int page,
        int size,
        BookSortField sortField,
        SortDirection sortDirection
) {
}
