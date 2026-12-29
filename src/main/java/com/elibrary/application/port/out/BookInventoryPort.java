package com.elibrary.application.port.out;

import com.elibrary.domain.model.Book;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BookInventoryPort {

    Optional<Book> findById(UUID bookId);

    List<Book> findAllByIds(Collection<UUID> bookIds);

    boolean existsById(UUID bookId);

    /** Atomically decrements available_copies only when available_copies > 0. */
    boolean tryDecrementAvailableCopies(UUID bookId);

    /** Atomically releases count licenses without exceeding total_copies. */
    int releaseCopies(UUID bookId, int count);
}
