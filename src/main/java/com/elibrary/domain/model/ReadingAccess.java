package com.elibrary.domain.model;

import java.time.Instant;
import java.util.UUID;

public record ReadingAccess(
        UUID loanId,
        UUID bookId,
        String readerUrl,
        Instant expiresAt
) {
}
