package com.elibrary.domain.model;

/** Composite read/command result pairing a Loan with its Book metadata. */
public record LoanDetails(
        Loan loan,
        Book book
) {
}
