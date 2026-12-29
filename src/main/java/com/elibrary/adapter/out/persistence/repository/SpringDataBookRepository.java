package com.elibrary.adapter.out.persistence.repository;

import com.elibrary.adapter.out.persistence.entity.BookEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface SpringDataBookRepository extends JpaRepository<BookEntity, UUID> {

    List<BookEntity> findAllByIdIn(Collection<UUID> ids);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value = "UPDATE books SET available_copies = available_copies - 1, updated_at = NOW() " +
                    "WHERE id = :bookId AND available_copies > 0",
            nativeQuery = true
    )
    int decrementAvailableCopiesIfPositive(@Param("bookId") UUID bookId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value = "UPDATE books SET available_copies = available_copies + :count, " +
                    "updated_at = NOW() WHERE id = :bookId",
            nativeQuery = true
    )
    int releaseCopies(@Param("bookId") UUID bookId, @Param("count") int count);
}
