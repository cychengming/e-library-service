package com.elibrary.adapter.in.rest;

import com.elibrary.adapter.in.rest.dto.ApiMapper;
import com.elibrary.adapter.in.rest.dto.BookDetailResponse;
import com.elibrary.adapter.in.rest.dto.BookPageResponse;
import com.elibrary.application.service.CatalogQueryService;
import com.elibrary.domain.exception.DomainException;
import com.elibrary.domain.exception.ErrorCode;
import com.elibrary.domain.model.BookSortField;
import com.elibrary.domain.model.CatalogSearchCriteria;
import com.elibrary.domain.model.ContentType;
import com.elibrary.domain.model.SortDirection;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/books")
public class BookController {

    private final CatalogQueryService catalogQueryService;

    public BookController(CatalogQueryService catalogQueryService) {
        this.catalogQueryService = catalogQueryService;
    }

    @GetMapping
    public ResponseEntity<BookPageResponse> listBooks(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) ContentType contentType,
            @RequestParam(required = false) String category,
            @RequestParam(defaultValue = "false") boolean availableOnly,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "title,asc") String sort
    ) {
        String[] sortParts = parseSort(sort);
        BookSortField sortField = BookSortField.fromRestName(sortParts[0]);
        SortDirection direction = parseDirection(sortParts[1]);

        CatalogSearchCriteria criteria = new CatalogSearchCriteria(
                q,
                contentType,
                category,
                availableOnly,
                page,
                size,
                sortField,
                direction
        );
        return ResponseEntity.ok(ApiMapper.toBookPage(catalogQueryService.browseBooks(criteria)));
    }

    @GetMapping("/{bookId}")
    public ResponseEntity<BookDetailResponse> getBookById(@PathVariable UUID bookId) {
        return ResponseEntity.ok(ApiMapper.toBookDetail(catalogQueryService.getBookById(bookId)));
    }

    static String[] parseSort(String sort) {
        if (sort == null || sort.isBlank()) {
            throw new DomainException(ErrorCode.VALIDATION_FAILED, "Sort expression must not be blank.");
        }
        String[] parts = sort.split(",");
        if (parts.length != 2) {
            throw new DomainException(
                    ErrorCode.VALIDATION_FAILED,
                    "Sort must follow 'field,direction' format (e.g. 'title,asc')."
            );
        }
        return parts;
    }

    static SortDirection parseDirection(String dir) {
        if ("asc".equalsIgnoreCase(dir)) {
            return SortDirection.ASC;
        }
        if ("desc".equalsIgnoreCase(dir)) {
            return SortDirection.DESC;
        }
        throw new DomainException(ErrorCode.VALIDATION_FAILED, "Sort direction must be 'asc' or 'desc'.");
    }
}
