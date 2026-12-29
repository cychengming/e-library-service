package com.elibrary.application.service;

import com.elibrary.application.port.out.UserRepositoryPort;
import com.elibrary.domain.exception.DomainException;
import com.elibrary.domain.exception.ErrorCode;
import com.elibrary.domain.model.User;
import com.elibrary.domain.policy.LibraryProperties;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

@Service
public class AuthService {

    private final UserRepositoryPort userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtEncoder jwtEncoder;
    private final LibraryProperties properties;
    private final Clock clock;

    public AuthService(
            UserRepositoryPort userRepository,
            PasswordEncoder passwordEncoder,
            JwtEncoder jwtEncoder,
            LibraryProperties properties,
            Clock clock
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtEncoder = jwtEncoder;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public AuthResult authenticate(String username, String rawPassword) {
        User user = userRepository.findByUsername(username.trim().toLowerCase())
                .orElseThrow(() -> new DomainException(ErrorCode.UNAUTHORIZED, "Invalid username or password."));

        if (!passwordEncoder.matches(rawPassword, user.passwordHash())) {
            throw new DomainException(ErrorCode.UNAUTHORIZED, "Invalid username or password.");
        }

        Instant now = clock.instant();
        long expiresIn = properties.jwt().expirationSeconds();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(properties.jwt().issuer())
                .issuedAt(now)
                .expiresAt(now.plusSeconds(expiresIn))
                .subject(user.id().toString())
                .claim("username", user.username())
                .build();

        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        String token = jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();

        return new AuthResult(token, "Bearer", expiresIn, user.id(), user.username());
    }

    public record AuthResult(
            String accessToken,
            String tokenType,
            long expiresIn,
            UUID userId,
            String username
    ) {
    }
}
