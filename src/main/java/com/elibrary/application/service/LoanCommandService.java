package com.elibrary.application.service;

import com.elibrary.application.port.out.BookInventoryPort;
import com.elibrary.application.port.out.IdempotencyPort;
import com.elibrary.application.port.out.LoanRepositoryPort;
import com.elibrary.application.port.out.UserRepositoryPort;
import com.elibrary.domain.exception.DomainException;
import com.elibrary.domain.exception.ErrorCode;
import com.elibrary.domain.model.Book;
import com.elibrary.domain.model.Loan;
import com.elibrary.domain.model.LoanDetails;
import com.elibrary.domain.model.LoanStatus;
import com.elibrary.domain.policy.LibraryProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

@Service
public class LoanCommandService {

    private final UserRepositoryPort userRepository;
    private final BookInventoryPort bookInventory;
    private final LoanRepositoryPort loanRepository;
    private final IdempotencyPort idempotencyPort;
    private final LoanReclamationService reclamationService;
    private final LibraryProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public LoanCommandService(
            UserRepositoryPort userRepository,
            BookInventoryPort bookInventory,
            LoanRepositoryPort loanRepository,
            IdempotencyPort idempotencyPort,
            LoanReclamationService reclamationService,
            LibraryProperties properties,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.userRepository = userRepository;
        this.bookInventory = bookInventory;
        this.loanRepository = loanRepository;
        this.idempotencyPort = idempotencyPort;
        this.reclamationService = reclamationService;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Transactional
    public LoanDetails borrowBook(UUID userId, UUID bookId, String idempotencyKey) {
        Instant now = clock.instant();
        String normalizedKey = normalizeKey(idempotencyKey);
        String requestHash = normalizedKey != null ? sha256("POST:/api/v1/loans:" + bookId) : null;

        if (normalizedKey != null) {
            Instant keyExpiresAt = now.plus(properties.idempotency().ttlHours(), ChronoUnit.HOURS);
            Optional<IdempotencyPort.IdempotencyRecord> existing =
                    idempotencyPort.tryAcquire(userId, normalizedKey, requestHash, now, keyExpiresAt);
            if (existing.isPresent()) {
                return handleExistingIdempotencyRecord(existing.get(), requestHash);
            }
        }

        if (!userRepository.lockUserForBorrow(userId)) {
            throw new DomainException(ErrorCode.UNAUTHORIZED, "Authenticated user account was not found.");
        }

        Book book = bookInventory.findById(bookId)
                .orElseThrow(() -> new DomainException(
                        ErrorCode.RESOURCE_NOT_FOUND,
                        "Book with id " + bookId + " was not found."
                ));

        // Reclaim any expired ACTIVE loans for this user first so quota & unique index stay accurate
        reclamationService.reclaimExpiredLoansForUser(userId, now);

        if (loanRepository.existsUnexpiredActiveLoan(userId, bookId, now)) {
            throw new DomainException(ErrorCode.ALREADY_BORROWED, "You already hold an active loan for this title.");
        }

        int maxLoans = properties.loan().maxActiveLoans();
        if (loanRepository.countUnexpiredActiveLoans(userId, now) >= maxLoans) {
            throw new DomainException(
                    ErrorCode.LOAN_LIMIT_EXCEEDED,
                    "Active loan limit of " + maxLoans + " reached. Return a book before borrowing another."
            );
        }

        boolean decremented = bookInventory.tryDecrementAvailableCopies(bookId);
        if (!decremented) {
            // Hybrid lazy reclamation: eliminate any lag between dueAt and the background @Scheduled sweep
            int reclaimed = reclamationService.reclaimExpiredLoansForBook(bookId, now);
            if (reclaimed > 0) {
                decremented = bookInventory.tryDecrementAvailableCopies(bookId);
            }
        }
        if (!decremented) {
            throw new DomainException(
                    ErrorCode.BOOK_UNAVAILABLE,
                    "No available digital licenses remain for book " + bookId + "."
            );
        }

        Instant dueAt = now.plus(properties.loan().durationDays(), ChronoUnit.DAYS);
        Loan newLoan = new Loan(
                UUID.randomUUID(),
                userId,
                bookId,
                LoanStatus.ACTIVE,
                now,
                dueAt,
                null,
                null
        );

        Loan savedLoan;
        try {
            savedLoan = loanRepository.insert(newLoan);
        } catch (DataIntegrityViolationException ex) {
            throw new DomainException(ErrorCode.ALREADY_BORROWED, "You already hold an active loan for this title.");
        }

        LoanDetails details = new LoanDetails(savedLoan, book);
        if (normalizedKey != null) {
            idempotencyPort.markCompleted(userId, normalizedKey, 201, serialize(details));
        }
        return details;
    }

    @Transactional
    public LoanDetails returnLoan(UUID userId, UUID loanId) {
        Instant now = clock.instant();
        Loan loan = loanRepository.findById(loanId)
                .orElseThrow(() -> new DomainException(
                        ErrorCode.RESOURCE_NOT_FOUND,
                        "Loan with id " + loanId + " was not found."
                ));

        if (!loan.userId().equals(userId)) {
            throw new DomainException(ErrorCode.FORBIDDEN, "You do not have permission to access this loan.");
        }

        Book book = bookInventory.findById(loan.bookId())
                .orElseThrow(() -> new DomainException(
                        ErrorCode.RESOURCE_NOT_FOUND,
                        "Book with id " + loan.bookId() + " was not found."
                ));

        if (loan.status() == LoanStatus.RETURNED) {
            return new LoanDetails(loan, book);
        }

        if (loan.isEffectivelyExpired(now)) {
            if (loan.status() == LoanStatus.ACTIVE) {
                reclamationService.expireSingleLoanIfActive(loan.id(), loan.bookId(), now);
            }
            throw new DomainException(
                    ErrorCode.LOAN_ALREADY_EXPIRED,
                    "Loan " + loanId + " has already expired and its license was reclaimed."
            );
        }

        if (loanRepository.markReturnedIfActive(loanId, now)) {
            bookInventory.releaseCopies(loan.bookId(), 1);
        } else {
            // Re-read after concurrent transition (e.g. concurrent /return vs expiry sweep)
            Loan refreshed = loanRepository.findById(loanId)
                    .orElseThrow(() -> new DomainException(
                            ErrorCode.RESOURCE_NOT_FOUND,
                            "Loan with id " + loanId + " was not found."
                    ));
            if (refreshed.status() == LoanStatus.RETURNED) {
                return new LoanDetails(refreshed, book);
            }
            throw new DomainException(
                    ErrorCode.LOAN_ALREADY_EXPIRED,
                    "Loan " + loanId + " has already expired and its license was reclaimed."
            );
        }

        Loan updated = loanRepository.findById(loanId).orElseThrow();
        return new LoanDetails(updated, book);
    }

    private LoanDetails handleExistingIdempotencyRecord(
            IdempotencyPort.IdempotencyRecord record,
            String requestHash
    ) {
        if (!record.requestHash().equals(requestHash)) {
            throw new DomainException(
                    ErrorCode.IDEMPOTENCY_KEY_MISMATCH,
                    "The provided Idempotency-Key was previously used with a different request payload."
            );
        }
        if (record.status() == IdempotencyPort.IdempotencyRecord.Status.IN_PROGRESS) {
            throw new DomainException(
                    ErrorCode.REQUEST_IN_PROGRESS,
                    "A request with this Idempotency-Key is currently being processed. Retry shortly."
            );
        }
        return deserialize(record.responseBodyJson());
    }

    private String normalizeKey(String key) {
        if (key == null) {
            return null;
        }
        String trimmed = key.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > 128) {
            throw new DomainException(ErrorCode.VALIDATION_FAILED, "Idempotency-Key must not exceed 128 characters.");
        }
        return trimmed;
    }

    private String serialize(LoanDetails details) {
        try {
            return objectMapper.writeValueAsString(details);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize idempotency response payload", ex);
        }
    }

    private LoanDetails deserialize(String json) {
        try {
            return objectMapper.readValue(json, LoanDetails.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize idempotency response payload", ex);
        }
    }

    private static String sha256(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
