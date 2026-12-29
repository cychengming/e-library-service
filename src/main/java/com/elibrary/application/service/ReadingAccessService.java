package com.elibrary.application.service;

import com.elibrary.application.port.out.LoanRepositoryPort;
import com.elibrary.domain.exception.DomainException;
import com.elibrary.domain.exception.ErrorCode;
import com.elibrary.domain.model.Loan;
import com.elibrary.domain.model.LoanStatus;
import com.elibrary.domain.model.ReadingAccess;
import com.elibrary.domain.policy.LibraryProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.UUID;

@Service
public class ReadingAccessService {

    private final LoanRepositoryPort loanRepository;
    private final LibraryProperties properties;
    private final Clock clock;

    public ReadingAccessService(LoanRepositoryPort loanRepository, LibraryProperties properties, Clock clock) {
        this.loanRepository = loanRepository;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public ReadingAccess issueReadingAccess(UUID userId, UUID loanId) {
        Instant now = clock.instant();
        Loan loan = loanRepository.findById(loanId)
                .orElseThrow(() -> new DomainException(
                        ErrorCode.RESOURCE_NOT_FOUND,
                        "Loan with id " + loanId + " was not found."
                ));

        if (!loan.userId().equals(userId)) {
            throw new DomainException(ErrorCode.FORBIDDEN, "You do not have permission to access this loan.");
        }

        if (loan.status() == LoanStatus.RETURNED) {
            throw new DomainException(
                    ErrorCode.LOAN_NOT_ACTIVE,
                    "Reading access is unavailable because this loan was returned."
            );
        }

        if (loan.isEffectivelyExpired(now)) {
            throw new DomainException(
                    ErrorCode.LOAN_EXPIRED,
                    "Reading access revoked because loan " + loanId + " expired at " + loan.dueAt() + "."
            );
        }

        Instant requestedExpiry = now.plus(properties.reader().accessTtlMinutes(), ChronoUnit.MINUTES);
        Instant expiresAt = requestedExpiry.isBefore(loan.dueAt()) ? requestedExpiry : loan.dueAt();
        String token = signAccessToken(loan.id(), loan.bookId(), expiresAt);
        String readerUrl = properties.reader().baseUrl() + "/" + loan.bookId() + "?token=" + token;

        return new ReadingAccess(loan.id(), loan.bookId(), readerUrl, expiresAt);
    }

    private String signAccessToken(UUID loanId, UUID bookId, Instant expiresAt) {
        String payload = loanId + ":" + bookId + ":" + expiresAt.getEpochSecond();
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            SecretKeySpec keySpec = new SecretKeySpec(
                    properties.reader().signingSecret().getBytes(StandardCharsets.UTF_8),
                    "HmacSHA256"
            );
            mac.init(keySpec);
            byte[] sig = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            String encodedSig = Base64.getUrlEncoder().withoutPadding().encodeToString(sig);
            return "sig_" + encodedSig.substring(0, Math.min(24, encodedSig.length()));
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to sign reading access token", ex);
        }
    }
}
