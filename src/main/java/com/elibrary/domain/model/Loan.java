package com.elibrary.domain.model;

import java.time.Instant;
import java.util.UUID;

/** Pure domain aggregate for a single-book digital loan. */
public record Loan(
        UUID id,
        UUID userId,
        UUID bookId,
        LoanStatus status,
        Instant borrowedAt,
        Instant dueAt,
        Instant returnedAt,
        Instant expiredAt
) {
    public boolean isEffectivelyExpired(Instant now) {
        return status == LoanStatus.EXPIRED || (status == LoanStatus.ACTIVE && !dueAt.isAfter(now));
    }
}
