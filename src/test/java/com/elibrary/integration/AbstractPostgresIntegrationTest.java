package com.elibrary.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "elibrary.loan.scheduler-enabled=false"
})
@AutoConfigureMockMvc
@Import(AbstractPostgresIntegrationTest.TestClockConfig.class)
public abstract class AbstractPostgresIntegrationTest {

    protected static final Instant BASE_TIME = Instant.parse("2026-12-28T07:00:00Z");
    protected static final UUID ALICE_ID = UUID.fromString("01944a2b-8c1d-7000-8000-000000000001");
    protected static final UUID BOB_ID = UUID.fromString("01944a2b-8c1d-7000-8000-000000000002");
    protected static final UUID BOOK_DDIA_ID = UUID.fromString("01944a2b-1111-7000-8000-000000000101");
    protected static final UUID BOOK_EFFECTIVE_JAVA_ID = UUID.fromString("01944a2b-1111-7000-8000-000000000102");
    protected static final UUID BOOK_CLEAN_ARCH_ID = UUID.fromString("01944a2b-1111-7000-8000-000000000103");
    protected static final UUID BOOK_DDD_ID = UUID.fromString("01944a2b-1111-7000-8000-000000000104");
    protected static final UUID BOOK_CHINESE_ID = UUID.fromString("01944a2b-1111-7000-8000-000000000105");
    protected static final UUID BOOK_RELEASE_IT_ID = UUID.fromString("01944a2b-1111-7000-8000-000000000106");
    protected static final UUID PERIODICAL_CACM_ID = UUID.fromString("01944a2b-2222-7000-8000-000000000201");
    protected static final UUID PERIODICAL_IEEE_ID = UUID.fromString("01944a2b-2222-7000-8000-000000000202");

    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("elibrary")
            .withUsername("elibrary")
            .withPassword("elibrary");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void configureDatasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    protected MockMvc mockMvc;

    @Autowired
    protected ObjectMapper objectMapper;

    @Autowired
    protected JdbcTemplate jdbcTemplate;

    @Autowired
    protected MutableClock mutableClock;

    @BeforeEach
    void resetDatabaseAndClock() {
        mutableClock.setInstant(BASE_TIME);
        jdbcTemplate.execute("TRUNCATE TABLE loans, idempotency_keys");
        jdbcTemplate.update("DELETE FROM users WHERE username LIKE 'conc-%'");
        jdbcTemplate.update("UPDATE books SET available_copies = total_copies");
        // Keep seeded periodical CACM at 0 available copies for unavailable-catalog tests
        jdbcTemplate.update("UPDATE books SET available_copies = 0 WHERE id = ?", PERIODICAL_CACM_ID);
    }

    protected String loginAndGetToken(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        return json.get("accessToken").asText();
    }

    @TestConfiguration
    public static class TestClockConfig {
        @Bean
        @Primary
        public MutableClock mutableClock() {
            return new MutableClock(BASE_TIME);
        }
    }
}
