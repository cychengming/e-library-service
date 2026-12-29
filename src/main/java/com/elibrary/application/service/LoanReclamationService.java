package com.elibrary.application.service;

import com.elibrary.application.port.out.BookInventoryPort;
import com.elibrary.application.port.out.LoanRepositoryPort;
import com.elibrary.domain.model.Loan;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Reclaims expired ACTIVE loans atomically (`WHERE status = 'ACTIVE'`) before releasing
 * book licenses, ensuring concurrent /return and background sweeps never double-release copies.
 */
@Service
public class LoanReclamationService {

    private final LoanRepositoryPort loanRepository;
    private final BookInventoryPort bookInventory;
    private final Clock clock;

    public LoanReclamationService(
            LoanRepositoryPort loanRepository,
            BookInventoryPort bookInventory,
            Clock clock
    ) {
        this.loanRepository = loanRepository;
        this.bookInventory = bookInventory;
        this.clock = clock;
    }

    @Transactional
    public int reclaimExpiredLoansForUser(UUID userId, Instant now) {
        return transitionAndRelease(loanRepository.findExpiredActiveLoansForUserForUpdate(userId, now), now);
    }

    @Transactional
    public int reclaimExpiredLoansForBook(UUID bookId, Instant now) {
        return transitionAndRelease(loanRepository.findExpiredActiveLoansForBookForUpdate(bookId, now), now);
    }

    /** Runs in its own transaction so throwing 409 LOAN_ALREADY_EXPIRED in returnLoan does not roll back expiry. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void expireSingleLoanIfActive(UUID loanId, UUID bookId, Instant now) {
        if (loanRepository.markExpiredIfActive(loanId, now)) {
            bookInventory.releaseCopies(bookId, 1);
        }
    }

    @Transactional
    public int reclaimExpiredLoansBatch(int batchSize) {
        Instant now = clock.instant();
        List<Loan> candidates = loanRepository.findExpiredActiveLoansBatchSkipLocked(now, batchSize);
        return transitionAndRelease(candidates, now);
    }

    private int transitionAndRelease(List<Loan> expiredCandidates, Instant now) {
        if (expiredCandidates.isEmpty()) {
            return 0;
        }
        // TreeMap guarantees canonical ascending UUID lock order on `books` rows, preventing AB-BA deadlocks.
        Map<UUID, Integer> releasedPerBook = new TreeMap<>();
        int reclaimedTotal = 0;
        for (Loan candidate : expiredCandidates) {
            if (loanRepository.markExpiredIfActive(candidate.id(), now)) {
                releasedPerBook.merge(candidate.bookId(), 1, Integer::sum);
                reclaimedTotal++;
            }
        }
        for (Map.Entry<UUID, Integer> entry : releasedPerBook.entrySet()) {
            bookInventory.releaseCopies(entry.getKey(), entry.getValue());
        }
        return reclaimedTotal;
    }
}
