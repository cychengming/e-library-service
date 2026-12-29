package com.elibrary.application.service;

import com.elibrary.application.port.out.BookInventoryPort;
import com.elibrary.application.port.out.CatalogSearchPort;
import com.elibrary.domain.exception.DomainException;
import com.elibrary.domain.exception.ErrorCode;
import com.elibrary.domain.model.Book;
import com.elibrary.domain.model.CatalogSearchCriteria;
import com.elibrary.domain.model.PageResult;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
public class CatalogQueryService {

    private static final int MAX_PAGE_SIZE = 100;

    private final CatalogSearchPort catalogSearchPort;
    private final BookInventoryPort bookInventoryPort;

    public CatalogQueryService(CatalogSearchPort catalogSearchPort, BookInventoryPort bookInventoryPort) {
        this.catalogSearchPort = catalogSearchPort;
        this.bookInventoryPort = bookInventoryPort;
    }

    public PageResult<Book> browseBooks(CatalogSearchCriteria criteria) {
        validatePagination(criteria.page(), criteria.size());
        return catalogSearchPort.search(criteria);
    }

    public Book getBookById(UUID bookId) {
        return bookInventoryPort.findById(bookId)
                .orElseThrow(() -> new DomainException(
                        ErrorCode.RESOURCE_NOT_FOUND,
                        "Book with id " + bookId + " was not found."
                ));
    }

    public Map<UUID, Book> getBooksByIds(Collection<UUID> bookIds) {
        if (bookIds == null || bookIds.isEmpty()) {
            return Map.of();
        }
        return bookInventoryPort.findAllByIds(bookIds).stream()
                .collect(Collectors.toMap(Book::id, Function.identity()));
    }

    static void validatePagination(int page, int size) {
        if (page < 0) {
            throw new DomainException(ErrorCode.VALIDATION_FAILED, "Page index must be >= 0.");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new DomainException(
                    ErrorCode.VALIDATION_FAILED,
                    "Page size must be between 1 and " + MAX_PAGE_SIZE + "."
            );
        }
    }
}
