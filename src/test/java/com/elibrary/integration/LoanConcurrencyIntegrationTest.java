package com.elibrary.integration;

import com.elibrary.application.service.LoanReclamationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class LoanConcurrencyIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private LoanReclamationService reclamationService;

    @Test
    void concurrentLastCopyBorrow_neverOversells() throws Exception {
        int userCount = 10;
        String encodedPw = passwordEncoder.encode("Password123!");
        List<String> tokens = new ArrayList<>();
        for (int i = 0; i < userCount; i++) {
            UUID uid = UUID.randomUUID();
            String username = "conc-user-" + i + "@elibrary.dev";
            jdbcTemplate.update(
                    "INSERT INTO users (id, username, password_hash, display_name) VALUES (?, ?, ?, ?)",
                    uid, username, encodedPw, "Concurrent User " + i
            );
            tokens.add(loginAndGetToken(username, "Password123!"));
        }

        List<Integer> statuses = runConcurrently(userCount, idx -> {
            MvcResult res = mockMvc.perform(post("/api/v1/loans")
                            .header("Authorization", "Bearer " + tokens.get(idx))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"bookId\":\"" + BOOK_CLEAN_ARCH_ID + "\"}"))
                    .andReturn();
            return res.getResponse().getStatus();
        });

        long createdCount = statuses.stream().filter(s -> s == 201).count();
        long conflictCount = statuses.stream().filter(s -> s == 409).count();

        assertThat(createdCount).isEqualTo(1);
        assertThat(conflictCount).isEqualTo(userCount - 1);

        Integer available = jdbcTemplate.queryForObject(
                "SELECT available_copies FROM books WHERE id = ?", Integer.class, BOOK_CLEAN_ARCH_ID);
        assertThat(available).isZero();
    }

    @Test
    void concurrentSameUserDuplicateBorrow_createsSingleLoan() throws Exception {
        String aliceToken = loginAndGetToken("alice@elibrary.dev", "Password123!");
        int threads = 5;

        List<Integer> statuses = runConcurrently(threads, idx -> {
            MvcResult res = mockMvc.perform(post("/api/v1/loans")
                            .header("Authorization", "Bearer " + aliceToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"bookId\":\"" + BOOK_EFFECTIVE_JAVA_ID + "\"}"))
                    .andReturn();
            return res.getResponse().getStatus();
        });

        assertThat(statuses.stream().filter(s -> s == 201).count()).isEqualTo(1);
        assertThat(statuses.stream().filter(s -> s == 409).count()).isEqualTo(threads - 1);

        Integer available = jdbcTemplate.queryForObject(
                "SELECT available_copies FROM books WHERE id = ?", Integer.class, BOOK_EFFECTIVE_JAVA_ID);
        assertThat(available).isEqualTo(2);
    }

    @Test
    void concurrentSameUserQuotaRace_enforcesMax5ActiveLoans() throws Exception {
        String aliceToken = loginAndGetToken("alice@elibrary.dev", "Password123!");

        // Pre-borrow 4 distinct books sequentially
        List<UUID> initialBooks = List.of(BOOK_DDIA_ID, BOOK_EFFECTIVE_JAVA_ID, BOOK_DDD_ID, BOOK_CHINESE_ID);
        for (UUID bookId : initialBooks) {
            MvcResult res = mockMvc.perform(post("/api/v1/loans")
                            .header("Authorization", "Bearer " + aliceToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"bookId\":\"" + bookId + "\"}"))
                    .andReturn();
            assertThat(res.getResponse().getStatus()).isEqualTo(201);
        }

        // Fire 3 concurrent borrows for 3 different remaining books -> only 1 can succeed!
        List<UUID> raceBooks = List.of(BOOK_CLEAN_ARCH_ID, BOOK_RELEASE_IT_ID, PERIODICAL_IEEE_ID);
        List<Integer> statuses = runConcurrently(raceBooks.size(), idx -> {
            MvcResult res = mockMvc.perform(post("/api/v1/loans")
                            .header("Authorization", "Bearer " + aliceToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"bookId\":\"" + raceBooks.get(idx) + "\"}"))
                    .andReturn();
            return res.getResponse().getStatus();
        });

        assertThat(statuses.stream().filter(s -> s == 201).count()).isEqualTo(1);
        assertThat(statuses.stream().filter(s -> s == 409).count()).isEqualTo(2);

        Integer activeLoans = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM loans WHERE user_id = ? AND status = 'ACTIVE'", Integer.class, ALICE_ID);
        assertThat(activeLoans).isEqualTo(5);
    }

    @Test
    void concurrentReturnAndBatchExpiry_releaseEachCopyExactlyOnce() throws Exception {
        String aliceToken = loginAndGetToken("alice@elibrary.dev", "Password123!");

        // Test 1: 5 concurrent /return calls on the same active loan increment available_copies exactly once
        MvcResult borrowRes = mockMvc.perform(post("/api/v1/loans")
                        .header("Authorization", "Bearer " + aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"bookId\":\"" + BOOK_DDIA_ID + "\"}"))
                .andReturn();
        String loanId = objectMapper.readTree(borrowRes.getResponse().getContentAsString()).get("id").asText();

        List<Integer> returnStatuses = runConcurrently(5, idx -> mockMvc.perform(
                        post("/api/v1/loans/{loanId}/return", loanId)
                                .header("Authorization", "Bearer " + aliceToken))
                .andReturn()
                .getResponse()
                .getStatus());

        assertThat(returnStatuses).containsOnly(200);
        Integer ddiaAvailable = jdbcTemplate.queryForObject(
                "SELECT available_copies FROM books WHERE id = ?", Integer.class, BOOK_DDIA_ID);
        assertThat(ddiaAvailable).isEqualTo(5);

        // Test 2: 5 concurrent batch expiry workers racing on expired loans never exceed total_copies
        String bobToken = loginAndGetToken("bob@elibrary.dev", "Password123!");
        mockMvc.perform(post("/api/v1/loans")
                        .header("Authorization", "Bearer " + aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"bookId\":\"" + BOOK_EFFECTIVE_JAVA_ID + "\"}"))
                .andReturn();
        mockMvc.perform(post("/api/v1/loans")
                        .header("Authorization", "Bearer " + bobToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"bookId\":\"" + BOOK_EFFECTIVE_JAVA_ID + "\"}"))
                .andReturn();

        mutableClock.advanceBy(Duration.ofDays(15));
        List<Integer> reclaimedCounts = runConcurrently(5, idx -> reclamationService.reclaimExpiredLoansBatch(10));

        assertThat(reclaimedCounts.stream().mapToInt(Integer::intValue).sum()).isEqualTo(2);
        Integer effJavaAvailable = jdbcTemplate.queryForObject(
                "SELECT available_copies FROM books WHERE id = ?", Integer.class, BOOK_EFFECTIVE_JAVA_ID);
        assertThat(effJavaAvailable).isEqualTo(3);
    }

    @Test
    void concurrentIdenticalIdempotencyKey_replaysSingleLoanAndDecrementsOnce() throws Exception {
        String aliceToken = loginAndGetToken("alice@elibrary.dev", "Password123!");
        int threads = 5;

        List<MvcResult> results = runConcurrently(threads, idx -> mockMvc.perform(post("/api/v1/loans")
                        .header("Authorization", "Bearer " + aliceToken)
                        .header("Idempotency-Key", "conc-idem-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"bookId\":\"" + BOOK_DDIA_ID + "\"}"))
                .andReturn());

        List<Integer> statuses = results.stream().map(r -> r.getResponse().getStatus()).toList();
        assertThat(statuses).containsOnly(201);

        List<String> loanIds = new ArrayList<>();
        for (MvcResult res : results) {
            loanIds.add(objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asText());
        }
        assertThat(loanIds).hasSize(threads);
        assertThat(loanIds.stream().distinct().count()).isEqualTo(1);

        Integer loanCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM loans WHERE user_id = ? AND book_id = ?",
                Integer.class, ALICE_ID, BOOK_DDIA_ID);
        Integer ddiaAvailable = jdbcTemplate.queryForObject(
                "SELECT available_copies FROM books WHERE id = ?",
                Integer.class, BOOK_DDIA_ID);

        assertThat(loanCount).isEqualTo(1);
        assertThat(ddiaAvailable).isEqualTo(4);
    }

    private <T> List<T> runConcurrently(int threads, IntTask<T> task) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<T>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            final int idx = i;
            Callable<T> callable = () -> {
                ready.countDown();
                start.await();
                return task.run(idx);
            };
            futures.add(executor.submit(callable));
        }

        ready.await();
        start.countDown();

        List<T> results = new ArrayList<>(threads);
        for (Future<T> future : futures) {
            results.add(future.get());
        }
        executor.shutdown();
        return results;
    }

    @FunctionalInterface
    private interface IntTask<T> {
        T run(int index) throws Exception;
    }
}
