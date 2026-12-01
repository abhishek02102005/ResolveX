package com.resolvex.security;

import io.jsonwebtoken.*;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Date;

@Component
public class JwtUtils {

    private static final Logger logger = LoggerFactory.getLogger(JwtUtils.class);
    private static final int MIN_SECRET_BYTES = 32;

    @Value("${app.jwt.secret:}")
    private String jwtSecret;

    @Value("${app.jwt.expiration-ms:86400000}")
    private long jwtExpirationMs;

    private Environment environment;
    private SecretKey signingKey;

    public JwtUtils() {
    }

    @Autowired
    public JwtUtils(Environment environment) {
        this.environment = environment;
    }

    @PostConstruct
    public void init() {
        boolean isDevOrTestProfile = isLocalOrTestProfile();

        if (!StringUtils.hasText(jwtSecret)) {
            if (isDevOrTestProfile) {
                this.signingKey = Jwts.SIG.HS256.key().build();
                logger.warn("JWT_SECRET is not set; generated an ephemeral in-memory 256-bit HS256 key for local/test usage only.");
                return;
            }
            throw new IllegalStateException(
                    "Security configuration error: JWT_SECRET environment variable must be set (minimum 32 bytes) when running outside local/test profiles."
            );
        }

        byte[] keyBytes = decodeSecretBytes(jwtSecret.trim());
        if (keyBytes.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "Security configuration error: JWT_SECRET is too short (" + keyBytes.length + " bytes). Minimum 32 bytes (256 bits) required."
            );
        }

        this.signingKey = Keys.hmacShaKeyFor(keyBytes);
    }

    private boolean isLocalOrTestProfile() {
        if (environment == null) {
            return false;
        }
        return Arrays.stream(environment.getActiveProfiles())
                .anyMatch(p -> "local".equalsIgnoreCase(p) || "test".equalsIgnoreCase(p));
    }

    private byte[] decodeSecretBytes(String secret) {
        try {
            byte[] decoded = Decoders.BASE64.decode(secret);
            if (decoded.length >= MIN_SECRET_BYTES) {
                return decoded;
            }
        } catch (Exception ignored) {
            // Fall back to raw UTF-8 bytes when secret is not Base64-encoded
        }
        return secret.getBytes(StandardCharsets.UTF_8);
    }

    private SecretKey getSignKey() {
        if (signingKey == null) {
            init();
        }
        return signingKey;
    }

    public String generateJwtToken(Authentication authentication) {
        UserPrincipal userPrincipal = (UserPrincipal) authentication.getPrincipal();
        return generateTokenFromUsername(userPrincipal.getUsername(), userPrincipal.getId(), userPrincipal.getRole());
    }

    public String generateTokenFromUsername(String username, Long userId, String role) {
        Date now = new Date();
        Date expiryDate = new Date(now.getTime() + jwtExpirationMs);

        return Jwts.builder()
                .subject(username)
                .claim("userId", userId)
                .claim("role", role)
                .issuedAt(now)
                .expiration(expiryDate)
                .signWith(getSignKey())
                .compact();
    }

    public String getUserNameFromJwtToken(String token) {
        Claims claims = Jwts.parser()
                .verifyWith(getSignKey())
                .build()
                .parseSignedClaims(token)
                .getPayload();
        return claims.getSubject();
    }

    public boolean validateJwtToken(String authToken) {
        try {
            Jwts.parser().verifyWith(getSignKey()).build().parseSignedClaims(authToken);
            return true;
        } catch (JwtException e) {
            logger.warn("Invalid JWT token: {}", e.getMessage());
        } catch (IllegalArgumentException e) {
            logger.warn("JWT claims string is empty: {}", e.getMessage());
        }
        return false;
    }
}
