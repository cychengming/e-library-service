package com.elibrary.adapter.in.rest.dto;

import java.time.Instant;
import java.util.UUID;

public record ReadingAccessResponse(
        UUID loanId,
        UUID bookId,
        String readerUrl,
        Instant expiresAt
) {
}
