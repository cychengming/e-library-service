package com.elibrary.application.port.out;

import com.elibrary.domain.model.Loan;
import com.elibrary.domain.model.LoanSortField;
import com.elibrary.domain.model.LoanStatusFilter;
import com.elibrary.domain.model.PageResult;
import com.elibrary.domain.model.SortDirection;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LoanRepositoryPort {

    Optional<Loan> findById(UUID loanId);

    Loan insert(Loan loan);

    long countUnexpiredActiveLoans(UUID userId, Instant now);

    boolean existsUnexpiredActiveLoan(UUID userId, UUID bookId, Instant now);

    /** Atomically transitions an ACTIVE loan to RETURNED; returns true if this call won the transition. */
    boolean markReturnedIfActive(UUID loanId, Instant returnedAt);

    /** Atomically marks a single ACTIVE loan EXPIRED; returns true if this call won the transition. */
    boolean markExpiredIfActive(UUID loanId, Instant expiredAt);

    /** Finds and locks expired ACTIVE loans for a specific user (before quota/duplicate checks). */
    List<Loan> findExpiredActiveLoansForUserForUpdate(UUID userId, Instant now);

    /** Finds and locks expired ACTIVE loans for a specific book (lazy reclamation on borrow). */
    List<Loan> findExpiredActiveLoansForBookForUpdate(UUID bookId, Instant now);

    /** Locks a bounded batch of expired ACTIVE loans using FOR UPDATE SKIP LOCKED. */
    List<Loan> findExpiredActiveLoansBatchSkipLocked(Instant now, int batchSize);

    PageResult<Loan> findByUser(
            UUID userId,
            LoanStatusFilter statusFilter,
            Instant now,
            int page,
            int size,
            LoanSortField sortField,
            SortDirection sortDirection
    );
}
