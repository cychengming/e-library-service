package com.elibrary.adapter.in.rest.dto;

import java.util.List;

public record BookPageResponse(
        List<BookSummaryResponse> items,
        PageMetadataResponse page
) {
}
