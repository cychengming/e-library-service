package com.elibrary.adapter.out.persistence.adapter;

import com.elibrary.application.port.out.IdempotencyPort;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Component
public class JdbcIdempotencyAdapter implements IdempotencyPort {

    private final NamedParameterJdbcTemplate jdbcTemplate;

    public JdbcIdempotencyAdapter(NamedParameterJdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Optional<IdempotencyRecord> tryAcquire(
            UUID userId,
            String key,
            String requestHash,
            Instant now,
            Instant expiresAt
    ) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("userId", userId)
                .addValue("key", key)
                .addValue("requestHash", requestHash)
                .addValue("now", Timestamp.from(now))
                .addValue("createdAt", Timestamp.from(now))
                .addValue("expiresAt", Timestamp.from(expiresAt));

        // Allow reuse of an idempotency key once its 24h TTL has elapsed
        jdbcTemplate.update(
                "DELETE FROM idempotency_keys WHERE user_id = :userId AND idempotency_key = :key AND expires_at <= :now",
                params
        );

        String insertSql = """
                INSERT INTO idempotency_keys (user_id, idempotency_key, request_hash, status, created_at, expires_at)
                VALUES (:userId, :key, :requestHash, 'IN_PROGRESS', :createdAt, :expiresAt)
                ON CONFLICT (user_id, idempotency_key) DO NOTHING
                """;

        int inserted = jdbcTemplate.update(insertSql, params);
        if (inserted == 1) {
            return Optional.empty();
        }

        String selectSql = """
                SELECT user_id, idempotency_key, request_hash, status, response_status, response_body::text AS response_body
                FROM idempotency_keys
                WHERE user_id = :userId AND idempotency_key = :key
                """;
        return jdbcTemplate.query(selectSql, params, (rs, rowNum) -> new IdempotencyRecord(
                rs.getObject("user_id", UUID.class),
                rs.getString("idempotency_key"),
                rs.getString("request_hash"),
                IdempotencyRecord.Status.valueOf(rs.getString("status")),
                (Integer) rs.getObject("response_status"),
                rs.getString("response_body")
        )).stream().findFirst();
    }

    @Override
    public void markCompleted(UUID userId, String key, int responseStatus, String responseBodyJson) {
        String updateSql = """
                UPDATE idempotency_keys
                SET status = 'COMPLETED',
                    response_status = :responseStatus,
                    response_body = CAST(:responseBody AS jsonb)
                WHERE user_id = :userId AND idempotency_key = :key
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("userId", userId)
                .addValue("key", key)
                .addValue("responseStatus", responseStatus)
                .addValue("responseBody", responseBodyJson);
        jdbcTemplate.update(updateSql, params);
    }
}
