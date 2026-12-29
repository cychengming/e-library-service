package com.elibrary.integration;

import com.elibrary.application.port.out.BookInventoryPort;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class GraphQlIntegrationTest extends AbstractPostgresIntegrationTest {

    @MockitoSpyBean
    private BookInventoryPort bookInventorySpy;

    @Test
    void publicCatalogQueries_returnBooksAndStructuredNotFoundError() throws Exception {
        String booksQuery = """
                query {
                  books(filter: { contentType: PERIODICAL }, page: { number: 0, size: 10 }) {
                    items {
                      id
                      title
                      contentType
                      issn
                      issueNumber
                      available
                    }
                    page {
                      totalElements
                    }
                  }
                }
                """;

        mockMvc.perform(post("/graphql")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("query", booksQuery))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.books.page.totalElements").value(2))
                .andExpect(jsonPath("$.data.books.items[0].contentType").value("PERIODICAL"));

        String missingBookQuery = """
                query {
                  book(id: "01944a2b-0000-7000-8000-000000000000") {
                    id
                    title
                  }
                }
                """;

        mockMvc.perform(post("/graphql")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("query", missingBookQuery))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errors[0].extensions.errorCode").value("RESOURCE_NOT_FOUND"))
                .andExpect(jsonPath("$.errors[0].extensions.traceId").isNotEmpty());
    }

    @Test
    void myLoans_requiresAuthAndUsesBatchMappingForBookField() throws Exception {
        String myLoansQuery = """
                query {
                  myLoans(status: ACTIVE, page: { number: 0, size: 5 }) {
                    items {
                      id
                      status
                      book {
                        id
                        title
                        contentType
                      }
                    }
                    page {
                      totalElements
                    }
                  }
                }
                """;

        // Unauthenticated -> UNAUTHORIZED extension
        mockMvc.perform(post("/graphql")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("query", myLoansQuery))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errors[0].extensions.errorCode").value("UNAUTHORIZED"));

        String aliceToken = loginAndGetToken("alice@elibrary.dev", "Password123!");
        for (UUID bookId : List.of(BOOK_DDIA_ID, BOOK_EFFECTIVE_JAVA_ID, BOOK_DDD_ID)) {
            mockMvc.perform(post("/api/v1/loans")
                            .header("Authorization", "Bearer " + aliceToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"bookId\":\"" + bookId + "\"}"))
                    .andExpect(status().isCreated());
        }

        Mockito.reset(bookInventorySpy);

        mockMvc.perform(post("/graphql")
                        .header("Authorization", "Bearer " + aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("query", myLoansQuery))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errors").doesNotExist())
                .andExpect(jsonPath("$.data.myLoans.page.totalElements").value(3))
                .andExpect(jsonPath("$.data.myLoans.items[0].book.title").isNotEmpty());

        // N+1 prevention guarantee: 3 loans fetched -> findAllByIds invoked ONCE, never 3 times
        verify(bookInventorySpy, times(1)).findAllByIds(anyCollection());
    }
}
