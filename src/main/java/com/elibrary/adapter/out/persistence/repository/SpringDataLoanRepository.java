package com.elibrary.adapter.out.persistence.repository;

import com.elibrary.adapter.out.persistence.entity.LoanEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface SpringDataLoanRepository extends JpaRepository<LoanEntity, UUID> {

    @Query(
            value = "SELECT COUNT(*) FROM loans " +
                    "WHERE user_id = :userId AND status = 'ACTIVE' AND due_at > :now",
            nativeQuery = true
    )
    long countUnexpiredActiveLoans(@Param("userId") UUID userId, @Param("now") Instant now);

    @Query(
            value = "SELECT EXISTS (" +
                    "SELECT 1 FROM loans " +
                    "WHERE user_id = :userId AND book_id = :bookId AND status = 'ACTIVE' AND due_at > :now" +
                    ")",
            nativeQuery = true
    )
    boolean existsUnexpiredActiveLoan(
            @Param("userId") UUID userId,
            @Param("bookId") UUID bookId,
            @Param("now") Instant now
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value = "UPDATE loans SET status = 'RETURNED', returned_at = :returnedAt " +
                    "WHERE id = :loanId AND status = 'ACTIVE'",
            nativeQuery = true
    )
    int markReturnedIfActive(@Param("loanId") UUID loanId, @Param("returnedAt") Instant returnedAt);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value = "UPDATE loans SET status = 'EXPIRED', expired_at = :expiredAt " +
                    "WHERE id = :loanId AND status = 'ACTIVE'",
            nativeQuery = true
    )
    int markExpiredIfActive(@Param("loanId") UUID loanId, @Param("expiredAt") Instant expiredAt);

    @Query(
            value = "SELECT * FROM loans " +
                    "WHERE user_id = :userId AND status = 'ACTIVE' AND due_at <= :now " +
                    "ORDER BY due_at ASC, id ASC FOR UPDATE",
            nativeQuery = true
    )
    List<LoanEntity> findExpiredActiveLoansForUserForUpdate(
            @Param("userId") UUID userId,
            @Param("now") Instant now
    );

    @Query(
            value = "SELECT * FROM loans " +
                    "WHERE book_id = :bookId AND status = 'ACTIVE' AND due_at <= :now " +
                    "ORDER BY due_at ASC, id ASC FOR UPDATE",
            nativeQuery = true
    )
    List<LoanEntity> findExpiredActiveLoansForBookForUpdate(
            @Param("bookId") UUID bookId,
            @Param("now") Instant now
    );

    @Query(
            value = "SELECT * FROM loans " +
                    "WHERE status = 'ACTIVE' AND due_at <= :now " +
                    "ORDER BY due_at ASC, id ASC LIMIT :batchSize FOR UPDATE SKIP LOCKED",
            nativeQuery = true
    )
    List<LoanEntity> findExpiredActiveLoansBatchSkipLocked(
            @Param("now") Instant now,
            @Param("batchSize") int batchSize
    );
}
