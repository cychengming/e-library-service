package com.elibrary.adapter.in.rest.dto;

import com.elibrary.domain.model.Book;
import com.elibrary.domain.model.Loan;
import com.elibrary.domain.model.LoanDetails;
import com.elibrary.domain.model.PageResult;
import com.elibrary.domain.model.ReadingAccess;

public final class ApiMapper {

    private ApiMapper() {
    }

    public static BookSummaryResponse toBookSummary(Book book) {
        return new BookSummaryResponse(
                book.id(),
                book.title(),
                book.authors(),
                book.contentType(),
                book.category(),
                book.publisher(),
                book.publishedDate(),
                book.isbn(),
                book.issn(),
                book.issueNumber(),
                book.totalCopies(),
                book.availableCopies(),
                book.available()
        );
    }

    public static BookDetailResponse toBookDetail(Book book) {
        return new BookDetailResponse(
                book.id(),
                book.title(),
                book.authors(),
                book.contentType(),
                book.category(),
                book.publisher(),
                book.publishedDate(),
                book.description(),
                book.language(),
                book.pageCount(),
                book.isbn(),
                book.issn(),
                book.issueNumber(),
                book.totalCopies(),
                book.availableCopies(),
                book.available(),
                book.createdAt(),
                book.updatedAt()
        );
    }

    public static BookPageResponse toBookPage(PageResult<Book> page) {
        return new BookPageResponse(
                page.items().stream().map(ApiMapper::toBookSummary).toList(),
                toPageMetadata(page)
        );
    }

    public static LoanResponse toLoanResponse(LoanDetails details) {
        Loan loan = details.loan();
        Book book = details.book();
        return new LoanResponse(
                loan.id(),
                loan.userId(),
                loan.status(),
                loan.borrowedAt(),
                loan.dueAt(),
                loan.returnedAt(),
                loan.expiredAt(),
                new LoanBookSummaryResponse(
                        book.id(),
                        book.title(),
                        book.authors(),
                        book.contentType(),
                        book.isbn(),
                        book.issn(),
                        book.issueNumber()
                )
        );
    }

    public static LoanPageResponse toLoanPage(PageResult<LoanDetails> page) {
        return new LoanPageResponse(
                page.items().stream().map(ApiMapper::toLoanResponse).toList(),
                toPageMetadata(page)
        );
    }

    public static ReadingAccessResponse toReadingAccess(ReadingAccess access) {
        return new ReadingAccessResponse(
                access.loanId(),
                access.bookId(),
                access.readerUrl(),
                access.expiresAt()
        );
    }

    private static PageMetadataResponse toPageMetadata(PageResult<?> page) {
        return new PageMetadataResponse(
                page.number(),
                page.size(),
                page.totalElements(),
                page.totalPages(),
                page.hasNext(),
                page.hasPrevious()
        );
    }
}
