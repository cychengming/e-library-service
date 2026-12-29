package com.elibrary.integration;

import org.junit.jupiter.api.Test;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class BookCatalogIntegrationTest extends AbstractPostgresIntegrationTest {

    @Test
    void browseBooks_supportsPaginationSortingAndUnavailableVisibility() throws Exception {
        mockMvc.perform(get("/api/v1/books")
                        .param("page", "0")
                        .param("size", "3")
                        .param("sort", "publishedDate,desc"))
                .andExpect(status().isOk())
                .andExpect(header().exists("X-Trace-Id"))
                .andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[0].id").value(PERIODICAL_CACM_ID.toString()))
                .andExpect(jsonPath("$.items[0].available").value(false))
                .andExpect(jsonPath("$.items[0].availableCopies").value(0))
                .andExpect(jsonPath("$.page.totalElements").value(8))
                .andExpect(jsonPath("$.page.totalPages").value(3))
                .andExpect(jsonPath("$.page.hasNext").value(true));
    }

    @Test
    void browseBooks_supportsContentTypeAndAvailableOnlyFilters() throws Exception {
        mockMvc.perform(get("/api/v1/books")
                        .param("contentType", "PERIODICAL")
                        .param("availableOnly", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(PERIODICAL_IEEE_ID.toString()))
                .andExpect(jsonPath("$.items[0].contentType").value("PERIODICAL"))
                .andExpect(jsonPath("$.items[0].issn").value("0740-7459"))
                .andExpect(jsonPath("$.items[0].issueNumber").value("Vol. 43, No. 5"))
                .andExpect(jsonPath("$.items[0].availableCopies", greaterThan(0)));
    }

    @Test
    void browseBooks_supportsBilingualPgTrgmSearch() throws Exception {
        // English partial author substring
        mockMvc.perform(get("/api/v1/books").param("q", "klepp"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(BOOK_DDIA_ID.toString()));

        // Traditional Chinese substring
        mockMvc.perform(get("/api/v1/books").param("q", "系統設計"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(BOOK_CHINESE_ID.toString()))
                .andExpect(jsonPath("$.items[0].authors", hasItem("陳明")));
    }

    @Test
    void browseBooks_rejectsNonAllowlistedSortWithProblemDetails() throws Exception {
        mockMvc.perform(get("/api/v1/books").param("sort", "passwordHash,asc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    void getBookById_returnsFullDetailsAnd404WhenMissing() throws Exception {
        mockMvc.perform(get("/api/v1/books/{bookId}", BOOK_DDIA_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isbn").value("9781449373320"))
                .andExpect(jsonPath("$.issn", nullValue()))
                .andExpect(jsonPath("$.description", containsString("distributed systems")));

        mockMvc.perform(get("/api/v1/books/{bookId}", "01944a2b-0000-7000-8000-000000000000"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"))
                .andExpect(jsonPath("$.status", is(404)));
    }
}
