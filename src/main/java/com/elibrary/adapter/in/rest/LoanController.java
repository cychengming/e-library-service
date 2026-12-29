package com.elibrary.adapter.in.rest;

import com.elibrary.adapter.in.rest.dto.ApiMapper;
import com.elibrary.adapter.in.rest.dto.CreateLoanRequest;
import com.elibrary.adapter.in.rest.dto.LoanPageResponse;
import com.elibrary.adapter.in.rest.dto.LoanResponse;
import com.elibrary.adapter.in.rest.dto.ReadingAccessResponse;
import com.elibrary.application.service.LoanCommandService;
import com.elibrary.application.service.LoanQueryService;
import com.elibrary.application.service.ReadingAccessService;
import com.elibrary.domain.model.LoanDetails;
import com.elibrary.domain.model.LoanSortField;
import com.elibrary.domain.model.LoanStatusFilter;
import com.elibrary.domain.model.SortDirection;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/loans")
@SecurityRequirement(name = "bearerAuth")
public class LoanController {

    private final LoanCommandService loanCommandService;
    private final LoanQueryService loanQueryService;
    private final ReadingAccessService readingAccessService;

    public LoanController(
            LoanCommandService loanCommandService,
            LoanQueryService loanQueryService,
            ReadingAccessService readingAccessService
    ) {
        this.loanCommandService = loanCommandService;
        this.loanQueryService = loanQueryService;
        this.readingAccessService = readingAccessService;
    }

    @PostMapping
    public ResponseEntity<LoanResponse> borrowBook(
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody CreateLoanRequest request
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        LoanDetails details = loanCommandService.borrowBook(userId, request.bookId(), idempotencyKey);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{loanId}")
                .buildAndExpand(details.loan().id())
                .toUri();
        return ResponseEntity.created(location).body(ApiMapper.toLoanResponse(details));
    }

    @GetMapping
    public ResponseEntity<LoanPageResponse> listMyLoans(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "ACTIVE") LoanStatusFilter status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "borrowedAt,desc") String sort
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        String[] sortParts = BookController.parseSort(sort);
        LoanSortField sortField = LoanSortField.fromRestName(sortParts[0]);
        SortDirection direction = BookController.parseDirection(sortParts[1]);

        return ResponseEntity.ok(ApiMapper.toLoanPage(
                loanQueryService.listUserLoanDetails(userId, status, page, size, sortField, direction)
        ));
    }

    @GetMapping("/{loanId}")
    public ResponseEntity<LoanResponse> getLoanById(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID loanId
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(ApiMapper.toLoanResponse(loanQueryService.getLoanDetails(userId, loanId)));
    }

    @PostMapping("/{loanId}/return")
    public ResponseEntity<LoanResponse> returnLoan(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID loanId
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(ApiMapper.toLoanResponse(loanCommandService.returnLoan(userId, loanId)));
    }

    @GetMapping("/{loanId}/access")
    public ResponseEntity<ReadingAccessResponse> getReadingAccess(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID loanId
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(ApiMapper.toReadingAccess(readingAccessService.issueReadingAccess(userId, loanId)));
    }
}
