package com.elibrary.application.port.out;

import com.elibrary.domain.model.User;

import java.util.Optional;
import java.util.UUID;

public interface UserRepositoryPort {

    Optional<User> findByUsername(String username);

    /** Acquires a row-level lock (SELECT ... FOR UPDATE) to serialize per-user loan quota checks. */
    boolean lockUserForBorrow(UUID userId);
}
