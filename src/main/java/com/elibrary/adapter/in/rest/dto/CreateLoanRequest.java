package com.elibrary.adapter.in.rest.dto;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record CreateLoanRequest(
        @NotNull UUID bookId
) {
}
