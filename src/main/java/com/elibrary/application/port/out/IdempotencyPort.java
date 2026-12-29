package com.elibrary.application.port.out;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface IdempotencyPort {

    /**
     * Attempts to claim `(userId, key)` inside the active transaction via INSERT ... ON CONFLICT DO NOTHING.
     * Returns an existing record if already claimed; empty when this transaction acquired the new key.
     */
    Optional<IdempotencyRecord> tryAcquire(UUID userId, String key, String requestHash, Instant now, Instant expiresAt);

    void markCompleted(UUID userId, String key, int responseStatus, String responseBodyJson);

    record IdempotencyRecord(
            UUID userId,
            String idempotencyKey,
            String requestHash,
            Status status,
            Integer responseStatus,
            String responseBodyJson
    ) {
        public enum Status {
            IN_PROGRESS,
            COMPLETED
        }
    }
}
