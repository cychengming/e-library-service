package com.elibrary.application.service;

import com.elibrary.application.port.out.BookInventoryPort;
import com.elibrary.application.port.out.LoanRepositoryPort;
import com.elibrary.domain.exception.DomainException;
import com.elibrary.domain.exception.ErrorCode;
import com.elibrary.domain.model.Book;
import com.elibrary.domain.model.Loan;
import com.elibrary.domain.model.LoanDetails;
import com.elibrary.domain.model.LoanSortField;
import com.elibrary.domain.model.LoanStatus;
import com.elibrary.domain.model.LoanStatusFilter;
import com.elibrary.domain.model.PageResult;
import com.elibrary.domain.model.SortDirection;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
public class LoanQueryService {

    private final LoanRepositoryPort loanRepository;
    private final BookInventoryPort bookInventory;
    private final Clock clock;

    public LoanQueryService(LoanRepositoryPort loanRepository, BookInventoryPort bookInventory, Clock clock) {
        this.loanRepository = loanRepository;
        this.bookInventory = bookInventory;
        this.clock = clock;
    }

    public PageResult<Loan> listUserLoans(
            UUID userId,
            LoanStatusFilter statusFilter,
            int page,
            int size,
            LoanSortField sortField,
            SortDirection sortDirection
    ) {
        CatalogQueryService.validatePagination(page, size);
        Instant now = clock.instant();
        PageResult<Loan> loans = loanRepository.findByUser(userId, statusFilter, now, page, size, sortField, sortDirection);
        return loans.map(loan -> projectEffectiveStatus(loan, now));
    }

    public PageResult<LoanDetails> listUserLoanDetails(
            UUID userId,
            LoanStatusFilter statusFilter,
            int page,
            int size,
            LoanSortField sortField,
            SortDirection sortDirection
    ) {
        PageResult<Loan> loans = listUserLoans(userId, statusFilter, page, size, sortField, sortDirection);
        Set<UUID> bookIds = loans.items().stream().map(Loan::bookId).collect(Collectors.toSet());
        Map<UUID, Book> booksById = bookIds.isEmpty()
                ? Map.of()
                : bookInventory.findAllByIds(bookIds).stream()
                .collect(Collectors.toMap(Book::id, Function.identity()));

        return loans.map(loan -> new LoanDetails(loan, booksById.get(loan.bookId())));
    }

    public LoanDetails getLoanDetails(UUID userId, UUID loanId) {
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

        return new LoanDetails(projectEffectiveStatus(loan, now), book);
    }

    private Loan projectEffectiveStatus(Loan loan, Instant now) {
        if (loan.status() == LoanStatus.ACTIVE && !loan.dueAt().isAfter(now)) {
            return new Loan(
                    loan.id(),
                    loan.userId(),
                    loan.bookId(),
                    LoanStatus.EXPIRED,
                    loan.borrowedAt(),
                    loan.dueAt(),
                    loan.returnedAt(),
                    loan.expiredAt() != null ? loan.expiredAt() : loan.dueAt()
            );
        }
        return loan;
    }
}
