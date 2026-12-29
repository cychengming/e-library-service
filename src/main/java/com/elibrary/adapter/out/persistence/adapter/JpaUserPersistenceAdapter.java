package com.elibrary.adapter.out.persistence.adapter;

import com.elibrary.adapter.out.persistence.entity.UserEntity;
import com.elibrary.adapter.out.persistence.repository.SpringDataUserRepository;
import com.elibrary.application.port.out.UserRepositoryPort;
import com.elibrary.domain.model.User;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

@Component
public class JpaUserPersistenceAdapter implements UserRepositoryPort {

    private final SpringDataUserRepository repository;

    public JpaUserPersistenceAdapter(SpringDataUserRepository repository) {
        this.repository = repository;
    }

    @Override
    public Optional<User> findByUsername(String username) {
        return repository.findByUsernameIgnoreCase(username).map(this::toDomain);
    }

    @Override
    public boolean lockUserForBorrow(UUID userId) {
        return repository.lockById(userId).isPresent();
    }

    private User toDomain(UserEntity entity) {
        return new User(
                entity.getId(),
                entity.getUsername(),
                entity.getPasswordHash(),
                entity.getDisplayName()
        );
    }
}
