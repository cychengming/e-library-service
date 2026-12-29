package com.elibrary.adapter.in.rest.dto;

import com.elibrary.domain.model.ContentType;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record BookSummaryResponse(
        UUID id,
        String title,
        List<String> authors,
        ContentType contentType,
        String category,
        String publisher,
        LocalDate publishedDate,
        String isbn,
        String issn,
        String issueNumber,
        int totalCopies,
        int availableCopies,
        boolean available
) {
}
