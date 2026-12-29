package com.elibrary.domain.policy;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "elibrary")
public record LibraryProperties(
        JwtProperties jwt,
        LoanProperties loan,
        IdempotencyProperties idempotency,
        ReaderProperties reader
) {
    public record JwtProperties(
            String secret,
            long expirationSeconds,
            String issuer
    ) {
    }

    public record LoanProperties(
            int maxActiveLoans,
            int durationDays,
            long expirySweepFixedDelayMs,
            int expiryBatchSize,
            boolean schedulerEnabled
    ) {
    }

    public record IdempotencyProperties(
            int ttlHours
    ) {
    }

    public record ReaderProperties(
            String baseUrl,
            int accessTtlMinutes,
            String signingSecret
    ) {
    }
}
