package com.elibrary.domain.model;

import java.util.UUID;

public record User(
        UUID id,
        String username,
        String passwordHash,
        String displayName
) {
}
