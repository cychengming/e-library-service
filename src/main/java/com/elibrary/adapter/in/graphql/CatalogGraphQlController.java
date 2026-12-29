package com.elibrary.adapter.in.graphql;

import com.elibrary.application.service.CatalogQueryService;
import com.elibrary.application.service.LoanQueryService;
import com.elibrary.domain.model.Book;
import com.elibrary.domain.model.BookSortField;
import com.elibrary.domain.model.CatalogSearchCriteria;
import com.elibrary.domain.model.ContentType;
import com.elibrary.domain.model.Loan;
import com.elibrary.domain.model.LoanSortField;
import com.elibrary.domain.model.LoanStatus;
import com.elibrary.domain.model.LoanStatusFilter;
import com.elibrary.domain.model.PageResult;
import com.elibrary.domain.model.SortDirection;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.BatchMapping;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Controller;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Controller
public class CatalogGraphQlController {

    private final CatalogQueryService catalogQueryService;
    private final LoanQueryService loanQueryService;

    public CatalogGraphQlController(CatalogQueryService catalogQueryService, LoanQueryService loanQueryService) {
        this.catalogQueryService = catalogQueryService;
        this.loanQueryService = loanQueryService;
    }

    @QueryMapping
    public GraphQlBookPage books(
            @Argument BookFilterInput filter,
            @Argument PageInput page,
            @Argument BookSortInput sort
    ) {
        BookFilterInput f = filter != null ? filter : new BookFilterInput(null, null, null, false);
        PageInput p = page != null ? page : new PageInput(0, 20);
        BookSortInput s = sort != null ? sort : new BookSortInput(BookSortField.TITLE, SortDirection.ASC);

        CatalogSearchCriteria criteria = new CatalogSearchCriteria(
                f.q(),
                f.contentType(),
                f.category(),
                Boolean.TRUE.equals(f.availableOnly()),
                p.number() != null ? p.number() : 0,
                p.size() != null ? p.size() : 20,
                s.field() != null ? s.field() : BookSortField.TITLE,
                s.direction() != null ? s.direction() : SortDirection.ASC
        );

        PageResult<Book> result = catalogQueryService.browseBooks(criteria);
        return new GraphQlBookPage(
                result.items().stream().map(GraphQlBook::from).toList(),
                GraphQlPageInfo.from(result)
        );
    }

    @QueryMapping
    public GraphQlBook book(@Argument UUID id) {
        return GraphQlBook.from(catalogQueryService.getBookById(id));
    }

    @QueryMapping
    @PreAuthorize("isAuthenticated()")
    public GraphQlLoanPage myLoans(
            @AuthenticationPrincipal Jwt jwt,
            @Argument LoanStatusFilter status,
            @Argument PageInput page,
            @Argument LoanSortInput sort
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        LoanStatusFilter statusFilter = status != null ? status : LoanStatusFilter.ACTIVE;
        PageInput p = page != null ? page : new PageInput(0, 20);
        LoanSortInput s = sort != null ? sort : new LoanSortInput(LoanSortField.BORROWED_AT, SortDirection.DESC);

        PageResult<Loan> result = loanQueryService.listUserLoans(
                userId,
                statusFilter,
                p.number() != null ? p.number() : 0,
                p.size() != null ? p.size() : 20,
                s.field() != null ? s.field() : LoanSortField.BORROWED_AT,
                s.direction() != null ? s.direction() : SortDirection.DESC
        );

        return new GraphQlLoanPage(
                result.items().stream().map(GraphQlLoan::from).toList(),
                GraphQlPageInfo.from(result)
        );
    }

    /**
     * Batch-loads books for all loans in the page with a single `WHERE id IN (...)` query,
     * eliminating the N+1 SQL query problem.
     */
    @BatchMapping(typeName = "Loan", field = "book")
    public Map<GraphQlLoan, GraphQlBook> book(List<GraphQlLoan> loans) {
        Set<UUID> bookIds = loans.stream().map(GraphQlLoan::bookId).collect(Collectors.toSet());
        Map<UUID, Book> booksById = catalogQueryService.getBooksByIds(bookIds);

        Map<GraphQlLoan, GraphQlBook> result = new HashMap<>(loans.size());
        for (GraphQlLoan loan : loans) {
            Book book = booksById.get(loan.bookId());
            if (book != null) {
                result.put(loan, GraphQlBook.from(book));
            }
        }
        return result;
    }

    public record BookFilterInput(String q, ContentType contentType, String category, Boolean availableOnly) {
    }

    public record PageInput(Integer number, Integer size) {
    }

    public record BookSortInput(BookSortField field, SortDirection direction) {
    }

    public record LoanSortInput(LoanSortField field, SortDirection direction) {
    }

    public record GraphQlPageInfo(
            int number,
            int size,
            long totalElements,
            int totalPages,
            boolean hasNext,
            boolean hasPrevious
    ) {
        static GraphQlPageInfo from(PageResult<?> page) {
            return new GraphQlPageInfo(
                    page.number(),
                    page.size(),
                    page.totalElements(),
                    page.totalPages(),
                    page.hasNext(),
                    page.hasPrevious()
            );
        }
    }

    public record GraphQlBookPage(List<GraphQlBook> items, GraphQlPageInfo page) {
    }

    public record GraphQlLoanPage(List<GraphQlLoan> items, GraphQlPageInfo page) {
    }

    public record GraphQlBook(
            UUID id,
            String title,
            List<String> authors,
            ContentType contentType,
            String category,
            String publisher,
            LocalDate publishedDate,
            String description,
            String language,
            Integer pageCount,
            String isbn,
            String issn,
            String issueNumber,
            int totalCopies,
            int availableCopies,
            boolean available,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt
    ) {
        static GraphQlBook from(Book b) {
            return new GraphQlBook(
                    b.id(),
                    b.title(),
                    b.authors(),
                    b.contentType(),
                    b.category(),
                    b.publisher(),
                    b.publishedDate(),
                    b.description(),
                    b.language(),
                    b.pageCount(),
                    b.isbn(),
                    b.issn(),
                    b.issueNumber(),
                    b.totalCopies(),
                    b.availableCopies(),
                    b.available(),
                    toUtc(b.createdAt()),
                    toUtc(b.updatedAt())
            );
        }
    }

    public record GraphQlLoan(
            UUID id,
            UUID userId,
            UUID bookId,
            LoanStatus status,
            OffsetDateTime borrowedAt,
            OffsetDateTime dueAt,
            OffsetDateTime returnedAt,
            OffsetDateTime expiredAt
    ) {
        static GraphQlLoan from(Loan l) {
            return new GraphQlLoan(
                    l.id(),
                    l.userId(),
                    l.bookId(),
                    l.status(),
                    toUtc(l.borrowedAt()),
                    toUtc(l.dueAt()),
                    toUtc(l.returnedAt()),
                    toUtc(l.expiredAt())
            );
        }
    }

    private static OffsetDateTime toUtc(Instant instant) {
        return instant != null ? instant.atOffset(ZoneOffset.UTC) : null;
    }
}
