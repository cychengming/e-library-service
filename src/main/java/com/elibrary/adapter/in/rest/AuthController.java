package com.elibrary.adapter.in.rest;

import com.elibrary.adapter.in.rest.dto.AuthTokenRequest;
import com.elibrary.adapter.in.rest.dto.AuthTokenResponse;
import com.elibrary.application.service.AuthService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/token")
    public ResponseEntity<AuthTokenResponse> issueToken(@Valid @RequestBody AuthTokenRequest request) {
        AuthService.AuthResult result = authService.authenticate(request.username(), request.password());
        return ResponseEntity.ok(new AuthTokenResponse(
                result.accessToken(),
                result.tokenType(),
                result.expiresIn(),
                result.userId(),
                result.username()
        ));
    }
}
