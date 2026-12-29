package com.elibrary.adapter.in.rest.dto;

import com.elibrary.domain.model.ContentType;

import java.util.List;
import java.util.UUID;

public record LoanBookSummaryResponse(
        UUID id,
        String title,
        List<String> authors,
        ContentType contentType,
        String isbn,
        String issn,
        String issueNumber
) {
}
