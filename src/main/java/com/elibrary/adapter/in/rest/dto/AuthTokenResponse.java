package com.elibrary.adapter.in.rest.dto;

import java.util.UUID;

public record AuthTokenResponse(
        String accessToken,
        String tokenType,
        long expiresIn,
        UUID userId,
        String username
) {
}
