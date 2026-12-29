package com.elibrary.adapter.in.rest.dto;

import java.util.List;

public record LoanPageResponse(
        List<LoanResponse> items,
        PageMetadataResponse page
) {
}
