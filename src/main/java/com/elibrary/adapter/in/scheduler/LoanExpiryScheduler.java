package com.elibrary.adapter.in.scheduler;

import com.elibrary.application.service.LoanReclamationService;
import com.elibrary.domain.policy.LibraryProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Periodically sweeps expired ACTIVE loans in bounded SKIP LOCKED batches so catalog
 * `availableCopies` remains up to date between borrow requests.
 */
@Component
@ConditionalOnProperty(name = "elibrary.loan.scheduler-enabled", havingValue = "true", matchIfMissing = true)
public class LoanExpiryScheduler {

    private static final Logger log = LoggerFactory.getLogger(LoanExpiryScheduler.class);

    private final LoanReclamationService reclamationService;
    private final LibraryProperties properties;

    public LoanExpiryScheduler(LoanReclamationService reclamationService, LibraryProperties properties) {
        this.reclamationService = reclamationService;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${elibrary.loan.expiry-sweep-fixed-delay-ms:60000}")
    public void sweepExpiredLoans() {
        int reclaimed = reclamationService.reclaimExpiredLoansBatch(properties.loan().expiryBatchSize());
        if (reclaimed > 0) {
            log.info("Reclaimed {} expired loan(s) and released their digital licenses.", reclaimed);
        }
    }
}
