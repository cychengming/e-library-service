package com.elibrary.adapter.in.rest.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AuthTokenRequest(
        @NotBlank @Email String username,
        @NotBlank @Size(min = 8) String password
) {
}
