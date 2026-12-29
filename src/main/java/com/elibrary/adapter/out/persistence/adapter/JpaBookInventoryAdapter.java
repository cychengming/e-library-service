package com.elibrary.adapter.out.persistence.adapter;

import com.elibrary.adapter.out.persistence.entity.BookEntity;
import com.elibrary.adapter.out.persistence.repository.SpringDataBookRepository;
import com.elibrary.application.port.out.BookInventoryPort;
import com.elibrary.domain.model.Book;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Component
public class JpaBookInventoryAdapter implements BookInventoryPort {

    private final SpringDataBookRepository repository;

    public JpaBookInventoryAdapter(SpringDataBookRepository repository) {
        this.repository = repository;
    }

    @Override
    public Optional<Book> findById(UUID bookId) {
        return repository.findById(bookId).map(JpaBookInventoryAdapter::toDomain);
    }

    @Override
    public List<Book> findAllByIds(Collection<UUID> bookIds) {
        return repository.findAllByIdIn(bookIds).stream()
                .map(JpaBookInventoryAdapter::toDomain)
                .toList();
    }

    @Override
    public boolean existsById(UUID bookId) {
        return repository.existsById(bookId);
    }

    @Override
    public boolean tryDecrementAvailableCopies(UUID bookId) {
        return repository.decrementAvailableCopiesIfPositive(bookId) > 0;
    }

    @Override
    public int releaseCopies(UUID bookId, int count) {
        return repository.releaseCopies(bookId, count);
    }

    public static Book toDomain(BookEntity entity) {
        return new Book(
                entity.getId(),
                entity.getTitle(),
                entity.getAuthors(),
                entity.getContentType(),
                entity.getCategory(),
                entity.getPublisher(),
                entity.getPublishedDate(),
                entity.getDescription(),
                entity.getLanguage(),
                entity.getPageCount(),
                entity.getIsbn(),
                entity.getIssn(),
                entity.getIssueNumber(),
                entity.getTotalCopies(),
                entity.getAvailableCopies(),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }
}
