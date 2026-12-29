package com.elibrary.application.service;

import com.elibrary.application.port.out.LoanRepositoryPort;
import com.elibrary.domain.exception.DomainException;
import com.elibrary.domain.exception.ErrorCode;
import com.elibrary.domain.model.Loan;
import com.elibrary.domain.model.LoanStatus;
import com.elibrary.domain.model.ReadingAccess;
import com.elibrary.domain.policy.LibraryProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReadingAccessServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-28T07:00:00Z");
    private static final UUID ALICE = UUID.fromString("01944a2b-8c1d-7000-8000-000000000001");
    private static final UUID BOB = UUID.fromString("01944a2b-8c1d-7000-8000-000000000002");
    private static final UUID BOOK_ID = UUID.fromString("01944a2b-1111-7000-8000-000000000101");

    @Mock
    private LoanRepositoryPort loanRepository;

    private ReadingAccessService service;

    @BeforeEach
    void setUp() {
        LibraryProperties properties = new LibraryProperties(
                new LibraryProperties.JwtProperties("secret-secret-secret-secret-32bytes!", 3600, "https://api.elibrary.dev"),
                new LibraryProperties.LoanProperties(5, 14, 60000, 100, false),
                new LibraryProperties.IdempotencyProperties(24),
                new LibraryProperties.ReaderProperties("https://reader.elibrary.dev/view", 15, "reader-signing-secret")
        );
        service = new ReadingAccessService(loanRepository, properties, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void issueReadingAccess_capsExpirationAtLoanDueAt() {
        UUID loanId = UUID.randomUUID();
        Instant dueSoon = NOW.plus(5, ChronoUnit.MINUTES);
        Loan loan = new Loan(loanId, ALICE, BOOK_ID, LoanStatus.ACTIVE, NOW.minus(14, ChronoUnit.DAYS), dueSoon, null, null);
        when(loanRepository.findById(loanId)).thenReturn(Optional.of(loan));

        ReadingAccess access = service.issueReadingAccess(ALICE, loanId);

        assertThat(access.expiresAt()).isEqualTo(dueSoon);
        assertThat(access.readerUrl()).startsWith("https://reader.elibrary.dev/view/" + BOOK_ID + "?token=sig_");
    }

    @Test
    void issueReadingAccess_deniesOtherUserWithForbidden() {
        UUID loanId = UUID.randomUUID();
        Loan loan = new Loan(loanId, ALICE, BOOK_ID, LoanStatus.ACTIVE, NOW, NOW.plus(14, ChronoUnit.DAYS), null, null);
        when(loanRepository.findById(loanId)).thenReturn(Optional.of(loan));

        assertThatThrownBy(() -> service.issueReadingAccess(BOB, loanId))
                .isInstanceOf(DomainException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    void issueReadingAccess_rejectsReturnedLoanWithLoanNotActive() {
        UUID loanId = UUID.randomUUID();
        Loan loan = new Loan(loanId, ALICE, BOOK_ID, LoanStatus.RETURNED, NOW.minus(1, ChronoUnit.DAYS), NOW.plus(13, ChronoUnit.DAYS), NOW, null);
        when(loanRepository.findById(loanId)).thenReturn(Optional.of(loan));

        assertThatThrownBy(() -> service.issueReadingAccess(ALICE, loanId))
                .isInstanceOf(DomainException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.LOAN_NOT_ACTIVE);
    }

    @Test
    void issueReadingAccess_rejectsPastDueActiveLoanWithLoanExpired() {
        UUID loanId = UUID.randomUUID();
        Loan loan = new Loan(loanId, ALICE, BOOK_ID, LoanStatus.ACTIVE, NOW.minus(15, ChronoUnit.DAYS), NOW, null, null);
        when(loanRepository.findById(loanId)).thenReturn(Optional.of(loan));

        assertThatThrownBy(() -> service.issueReadingAccess(ALICE, loanId))
                .isInstanceOf(DomainException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.LOAN_EXPIRED);
    }
}
