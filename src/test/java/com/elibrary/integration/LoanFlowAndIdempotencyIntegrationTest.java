package com.elibrary.integration;

import com.elibrary.application.service.LoanReclamationService;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class LoanFlowAndIdempotencyIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private LoanReclamationService reclamationService;

    @Test
    void fullLoanLifecycle_idempotencyOwnershipAndHybridAutoExpiry() throws Exception {
        // 1. Unauthenticated /loans -> 401 RFC 9457
        mockMvc.perform(get("/api/v1/loans"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        // 2. Bad password -> 401
        mockMvc.perform(post("/api/v1/auth/token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"alice@elibrary.dev\",\"password\":\"WrongPass123!\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        String aliceToken = loginAndGetToken("alice@elibrary.dev", "Password123!");
        String bobToken = loginAndGetToken("bob@elibrary.dev", "Password123!");

        // 3. Borrow 1-copy Clean Architecture with Idempotency-Key
        MvcResult firstBorrow = mockMvc.perform(post("/api/v1/loans")
                        .header("Authorization", "Bearer " + aliceToken)
                        .header("Idempotency-Key", "idem-clean-arch-01")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"bookId\":\"" + BOOK_CLEAN_ARCH_ID + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andReturn();

        String loanId = objectMapper.readTree(firstBorrow.getResponse().getContentAsString()).get("id").asText();

        // 4. Retry with identical Idempotency-Key -> replays same loanId without duplicating
        MvcResult replayBorrow = mockMvc.perform(post("/api/v1/loans")
                        .header("Authorization", "Bearer " + aliceToken)
                        .header("Idempotency-Key", "idem-clean-arch-01")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"bookId\":\"" + BOOK_CLEAN_ARCH_ID + "\"}"))
                .andExpect(status().isCreated())
                .andReturn();

        assertThat(objectMapper.readTree(replayBorrow.getResponse().getContentAsString()).get("id").asText())
                .isEqualTo(loanId);

        // 5. Same Idempotency-Key with different payload -> 422 IDEMPOTENCY_KEY_MISMATCH
        mockMvc.perform(post("/api/v1/loans")
                        .header("Authorization", "Bearer " + aliceToken)
                        .header("Idempotency-Key", "idem-clean-arch-01")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"bookId\":\"" + BOOK_DDIA_ID + "\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("IDEMPOTENCY_KEY_MISMATCH"));

        // 6. Active loans list + reading access
        mockMvc.perform(get("/api/v1/loans")
                        .header("Authorization", "Bearer " + aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(loanId));

        mockMvc.perform(get("/api/v1/loans/{loanId}/access", loanId)
                        .header("Authorization", "Bearer " + aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.readerUrl").isNotEmpty());

        // 7. Bob cannot access or return Alice's loan -> 403 FORBIDDEN
        mockMvc.perform(get("/api/v1/loans/{loanId}", loanId)
                        .header("Authorization", "Bearer " + bobToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));

        mockMvc.perform(post("/api/v1/loans/{loanId}/return", loanId)
                        .header("Authorization", "Bearer " + bobToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));

        // 8. Return loan early + idempotent retry -> 200 OK
        mockMvc.perform(post("/api/v1/loans/{loanId}/return", loanId)
                        .header("Authorization", "Bearer " + aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RETURNED"))
                .andExpect(jsonPath("$.returnedAt").isNotEmpty());

        mockMvc.perform(post("/api/v1/loans/{loanId}/return", loanId)
                        .header("Authorization", "Bearer " + aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RETURNED"));

        Integer copiesAfterReturn = jdbcTemplate.queryForObject(
                "SELECT available_copies FROM books WHERE id = ?", Integer.class, BOOK_CLEAN_ARCH_ID);
        assertThat(copiesAfterReturn).isEqualTo(1);

        // 9. Accessing content after return -> 403 LOAN_NOT_ACTIVE
        mockMvc.perform(get("/api/v1/loans/{loanId}/access", loanId)
                        .header("Authorization", "Bearer " + aliceToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("LOAN_NOT_ACTIVE"));

        // 10. Alice borrows Clean Architecture again, then 15 days pass without return
        MvcResult secondBorrow = mockMvc.perform(post("/api/v1/loans")
                        .header("Authorization", "Bearer " + aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"bookId\":\"" + BOOK_CLEAN_ARCH_ID + "\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        String expiringLoanId = objectMapper.readTree(secondBorrow.getResponse().getContentAsString()).get("id").asText();

        mutableClock.advanceBy(Duration.ofDays(15));
        aliceToken = loginAndGetToken("alice@elibrary.dev", "Password123!");
        bobToken = loginAndGetToken("bob@elibrary.dev", "Password123!");

        // Reading access immediately denied (LOAN_EXPIRED) even before batch sweep
        mockMvc.perform(get("/api/v1/loans/{loanId}/access", expiringLoanId)
                        .header("Authorization", "Bearer " + aliceToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("LOAN_EXPIRED"));

        // Active loans excludes expired loan; EXPIRED filter includes it
        mockMvc.perform(get("/api/v1/loans")
                        .header("Authorization", "Bearer " + aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));

        // Lazy reclamation lets Bob borrow Clean Architecture with zero lag!
        MvcResult bobBorrow = mockMvc.perform(post("/api/v1/loans")
                        .header("Authorization", "Bearer " + bobToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"bookId\":\"" + BOOK_CLEAN_ARCH_ID + "\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode bobJson = objectMapper.readTree(bobBorrow.getResponse().getContentAsString());
        assertThat(bobJson.get("status").asText()).isEqualTo("ACTIVE");

        // Advance another 15 days and verify background batch sweep reclaims Bob's loan cleanly
        mutableClock.advanceBy(Duration.ofDays(15));
        bobToken = loginAndGetToken("bob@elibrary.dev", "Password123!");
        int reclaimed = reclamationService.reclaimExpiredLoansBatch(100);
        assertThat(reclaimed).isEqualTo(1);

        Integer copiesAfterSweep = jdbcTemplate.queryForObject(
                "SELECT available_copies FROM books WHERE id = ?", Integer.class, BOOK_CLEAN_ARCH_ID);
        assertThat(copiesAfterSweep).isEqualTo(1);

        mockMvc.perform(get("/api/v1/loans")
                        .header("Authorization", "Bearer " + bobToken)
                        .param("status", "EXPIRED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].status").value("EXPIRED"));
    }

    @Test
    void returnLoan_onPastDueActiveLoan_commitsExpiryAndReleasesCopyDespite409() throws Exception {
        String aliceToken = loginAndGetToken("alice@elibrary.dev", "Password123!");

        MvcResult borrowRes = mockMvc.perform(post("/api/v1/loans")
                        .header("Authorization", "Bearer " + aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"bookId\":\"" + BOOK_CLEAN_ARCH_ID + "\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        String loanId = objectMapper.readTree(borrowRes.getResponse().getContentAsString()).get("id").asText();

        mutableClock.advanceBy(Duration.ofDays(15));
        aliceToken = loginAndGetToken("alice@elibrary.dev", "Password123!");

        mockMvc.perform(post("/api/v1/loans/{loanId}/return", loanId)
                        .header("Authorization", "Bearer " + aliceToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("LOAN_ALREADY_EXPIRED"));

        String status = jdbcTemplate.queryForObject(
                "SELECT status FROM loans WHERE id = ?::uuid", String.class, loanId);
        Object expiredAt = jdbcTemplate.queryForObject(
                "SELECT expired_at FROM loans WHERE id = ?::uuid", Object.class, loanId);
        Integer available = jdbcTemplate.queryForObject(
                "SELECT available_copies FROM books WHERE id = ?", Integer.class, BOOK_CLEAN_ARCH_ID);

        assertThat(status).isEqualTo("EXPIRED");
        assertThat(expiredAt).isNotNull();
        assertThat(available).isEqualTo(1);
    }
}
