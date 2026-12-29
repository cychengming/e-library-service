package com.elibrary.adapter.in.rest.dto;

import com.elibrary.domain.model.LoanStatus;

import java.time.Instant;
import java.util.UUID;

public record LoanResponse(
        UUID id,
        UUID userId,
        LoanStatus status,
        Instant borrowedAt,
        Instant dueAt,
        Instant returnedAt,
        Instant expiredAt,
        LoanBookSummaryResponse book
) {
}
