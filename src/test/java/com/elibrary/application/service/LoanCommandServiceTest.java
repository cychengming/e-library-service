package com.elibrary.application.service;

import com.elibrary.application.port.out.BookInventoryPort;
import com.elibrary.application.port.out.IdempotencyPort;
import com.elibrary.application.port.out.LoanRepositoryPort;
import com.elibrary.application.port.out.UserRepositoryPort;
import com.elibrary.domain.exception.DomainException;
import com.elibrary.domain.exception.ErrorCode;
import com.elibrary.domain.model.Book;
import com.elibrary.domain.model.ContentType;
import com.elibrary.domain.model.Loan;
import com.elibrary.domain.model.LoanDetails;
import com.elibrary.domain.model.LoanStatus;
import com.elibrary.domain.policy.LibraryProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LoanCommandServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-28T07:00:00Z");
    private static final UUID USER_ID = UUID.fromString("01944a2b-8c1d-7000-8000-000000000001");
    private static final UUID BOOK_ID = UUID.fromString("01944a2b-1111-7000-8000-000000000101");

    @Mock
    private UserRepositoryPort userRepository;
    @Mock
    private BookInventoryPort bookInventory;
    @Mock
    private LoanRepositoryPort loanRepository;
    @Mock
    private IdempotencyPort idempotencyPort;
    @Mock
    private LoanReclamationService reclamationService;

    private ObjectMapper objectMapper;
    private LoanCommandService service;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        LibraryProperties properties = new LibraryProperties(
                new LibraryProperties.JwtProperties("secret-secret-secret-secret-32bytes!", 3600, "https://api.elibrary.dev"),
                new LibraryProperties.LoanProperties(5, 14, 60000, 100, false),
                new LibraryProperties.IdempotencyProperties(24),
                new LibraryProperties.ReaderProperties("https://reader.elibrary.dev/view", 15, "reader-secret")
        );
        service = new LoanCommandService(
                userRepository,
                bookInventory,
                loanRepository,
                idempotencyPort,
                reclamationService,
                properties,
                objectMapper,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void borrowBook_succeedsAndSets14DayDueDate() {
        Book book = sampleBook(3);
        when(userRepository.lockUserForBorrow(USER_ID)).thenReturn(true);
        when(bookInventory.findById(BOOK_ID)).thenReturn(Optional.of(book));
        when(loanRepository.existsUnexpiredActiveLoan(USER_ID, BOOK_ID, NOW)).thenReturn(false);
        when(loanRepository.countUnexpiredActiveLoans(USER_ID, NOW)).thenReturn(0L);
        when(bookInventory.tryDecrementAvailableCopies(BOOK_ID)).thenReturn(true);
        when(loanRepository.insert(any())).thenAnswer(inv -> inv.getArgument(0));

        LoanDetails result = service.borrowBook(USER_ID, BOOK_ID, null);

        assertThat(result.loan().status()).isEqualTo(LoanStatus.ACTIVE);
        assertThat(result.loan().borrowedAt()).isEqualTo(NOW);
        assertThat(result.loan().dueAt()).isEqualTo(NOW.plus(14, ChronoUnit.DAYS));
        assertThat(result.book().id()).isEqualTo(BOOK_ID);
    }

    @Test
    void borrowBook_rejectsDuplicateActiveBorrow() {
        when(userRepository.lockUserForBorrow(USER_ID)).thenReturn(true);
        when(bookInventory.findById(BOOK_ID)).thenReturn(Optional.of(sampleBook(2)));
        when(loanRepository.existsUnexpiredActiveLoan(USER_ID, BOOK_ID, NOW)).thenReturn(true);

        assertThatThrownBy(() -> service.borrowBook(USER_ID, BOOK_ID, null))
                .isInstanceOf(DomainException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.ALREADY_BORROWED);

        verify(bookInventory, never()).tryDecrementAvailableCopies(any());
    }

    @Test
    void borrowBook_rejectsWhenActiveLoanQuotaReached() {
        when(userRepository.lockUserForBorrow(USER_ID)).thenReturn(true);
        when(bookInventory.findById(BOOK_ID)).thenReturn(Optional.of(sampleBook(2)));
        when(loanRepository.existsUnexpiredActiveLoan(USER_ID, BOOK_ID, NOW)).thenReturn(false);
        when(loanRepository.countUnexpiredActiveLoans(USER_ID, NOW)).thenReturn(5L);

        assertThatThrownBy(() -> service.borrowBook(USER_ID, BOOK_ID, null))
                .isInstanceOf(DomainException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.LOAN_LIMIT_EXCEEDED);
    }

    @Test
    void borrowBook_reclaimsExpiredBookCopyLazilyWhenOutOfStock() {
        when(userRepository.lockUserForBorrow(USER_ID)).thenReturn(true);
        when(bookInventory.findById(BOOK_ID)).thenReturn(Optional.of(sampleBook(0)));
        when(loanRepository.existsUnexpiredActiveLoan(USER_ID, BOOK_ID, NOW)).thenReturn(false);
        when(loanRepository.countUnexpiredActiveLoans(USER_ID, NOW)).thenReturn(0L);
        when(bookInventory.tryDecrementAvailableCopies(BOOK_ID)).thenReturn(false, true);
        when(reclamationService.reclaimExpiredLoansForBook(BOOK_ID, NOW)).thenReturn(1);
        when(loanRepository.insert(any())).thenAnswer(inv -> inv.getArgument(0));

        LoanDetails result = service.borrowBook(USER_ID, BOOK_ID, null);

        assertThat(result.loan().status()).isEqualTo(LoanStatus.ACTIVE);
        verify(reclamationService).reclaimExpiredLoansForBook(BOOK_ID, NOW);
    }

    @Test
    void borrowBook_throwsBookUnavailableWhenNoCopiesAndNoneExpired() {
        when(userRepository.lockUserForBorrow(USER_ID)).thenReturn(true);
        when(bookInventory.findById(BOOK_ID)).thenReturn(Optional.of(sampleBook(0)));
        when(loanRepository.existsUnexpiredActiveLoan(USER_ID, BOOK_ID, NOW)).thenReturn(false);
        when(loanRepository.countUnexpiredActiveLoans(USER_ID, NOW)).thenReturn(0L);
        when(bookInventory.tryDecrementAvailableCopies(BOOK_ID)).thenReturn(false);
        when(reclamationService.reclaimExpiredLoansForBook(BOOK_ID, NOW)).thenReturn(0);

        assertThatThrownBy(() -> service.borrowBook(USER_ID, BOOK_ID, null))
                .isInstanceOf(DomainException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.BOOK_UNAVAILABLE);
    }

    @Test
    void borrowBook_replaysCompletedIdempotencyRecord() throws Exception {
        LoanDetails cached = new LoanDetails(
                new Loan(UUID.randomUUID(), USER_ID, BOOK_ID, LoanStatus.ACTIVE, NOW, NOW.plus(14, ChronoUnit.DAYS), null, null),
                sampleBook(4)
        );
        String payloadJson = objectMapper.writeValueAsString(cached);
        String expectedHash = sha256("POST:/api/v1/loans:" + BOOK_ID);

        when(idempotencyPort.tryAcquire(eq(USER_ID), eq("key-1"), eq(expectedHash), eq(NOW), any()))
                .thenReturn(Optional.of(new IdempotencyPort.IdempotencyRecord(
                        USER_ID, "key-1", expectedHash, IdempotencyPort.IdempotencyRecord.Status.COMPLETED, 201, payloadJson
                )));

        LoanDetails replayed = service.borrowBook(USER_ID, BOOK_ID, "key-1");

        assertThat(replayed.loan().id()).isEqualTo(cached.loan().id());
        verify(userRepository, never()).lockUserForBorrow(any());
    }

    @Test
    void borrowBook_rejectsIdempotencyKeyMismatch() {
        when(idempotencyPort.tryAcquire(eq(USER_ID), eq("key-1"), any(), eq(NOW), any()))
                .thenReturn(Optional.of(new IdempotencyPort.IdempotencyRecord(
                        USER_ID, "key-1", "different-hash", IdempotencyPort.IdempotencyRecord.Status.COMPLETED, 201, "{}"
                )));

        assertThatThrownBy(() -> service.borrowBook(USER_ID, BOOK_ID, "key-1"))
                .isInstanceOf(DomainException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.IDEMPOTENCY_KEY_MISMATCH);
    }

    @Test
    void returnLoan_isNaturallyIdempotentWhenAlreadyReturned() {
        UUID loanId = UUID.randomUUID();
        Loan returned = new Loan(loanId, USER_ID, BOOK_ID, LoanStatus.RETURNED, NOW.minusSeconds(100), NOW.plusSeconds(100), NOW, null);
        when(loanRepository.findById(loanId)).thenReturn(Optional.of(returned));
        when(bookInventory.findById(BOOK_ID)).thenReturn(Optional.of(sampleBook(5)));

        LoanDetails result = service.returnLoan(USER_ID, loanId);

        assertThat(result.loan().status()).isEqualTo(LoanStatus.RETURNED);
        verify(bookInventory, never()).releaseCopies(any(), eq(1));
    }

    @Test
    void returnLoan_rejectsAlreadyExpiredLoanWithConflict() {
        UUID loanId = UUID.randomUUID();
        Loan expired = new Loan(loanId, USER_ID, BOOK_ID, LoanStatus.ACTIVE, NOW.minus(15, ChronoUnit.DAYS), NOW.minus(1, ChronoUnit.DAYS), null, null);
        when(loanRepository.findById(loanId)).thenReturn(Optional.of(expired));
        when(bookInventory.findById(BOOK_ID)).thenReturn(Optional.of(sampleBook(5)));

        assertThatThrownBy(() -> service.returnLoan(USER_ID, loanId))
                .isInstanceOf(DomainException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.LOAN_ALREADY_EXPIRED);

        verify(reclamationService).expireSingleLoanIfActive(loanId, BOOK_ID, NOW);
    }

    private static Book sampleBook(int availableCopies) {
        return new Book(
                BOOK_ID,
                "Designing Data-Intensive Applications",
                List.of("Martin Kleppmann"),
                ContentType.EBOOK,
                "Software Engineering",
                "O'Reilly Media",
                LocalDate.of(2017, 3, 16),
                "Distributed systems guide",
                "en",
                616,
                "9781449373320",
                null,
                null,
                5,
                availableCopies,
                NOW.minus(10, ChronoUnit.DAYS),
                NOW
        );
    }

    private static String sha256(String input) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(digest);
    }
}
