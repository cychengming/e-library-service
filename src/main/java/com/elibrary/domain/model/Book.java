package com.elibrary.domain.model;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Pure domain representation of a unified E-Book or Periodical catalog title. */
public record Book(
        UUID id,
        String title,
        List<String> authors,
        ContentType contentType,
        String category,
        String publisher,
        LocalDate publishedDate,
        String description,
        String language,
        Integer pageCount,
        String isbn,
        String issn,
        String issueNumber,
        int totalCopies,
        int availableCopies,
        Instant createdAt,
        Instant updatedAt
) {
    public boolean available() {
        return availableCopies > 0;
    }
}
