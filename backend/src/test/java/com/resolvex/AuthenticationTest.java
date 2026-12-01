package com.resolvex;

import com.resolvex.security.JwtUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;

public class AuthenticationTest {

    private PasswordEncoder passwordEncoder;
    private JwtUtils jwtUtils;

    @BeforeEach
    void setUp() {
        passwordEncoder = new BCryptPasswordEncoder();
        MockEnvironment testEnv = new MockEnvironment();
        testEnv.setActiveProfiles("test");
        jwtUtils = new JwtUtils(testEnv);
        ReflectionTestUtils.setField(jwtUtils, "jwtSecret", "TestOnlySuperSecureSecretKeyMinimum32BytesLong!!");
        ReflectionTestUtils.setField(jwtUtils, "jwtExpirationMs", 86400000L);
        jwtUtils.init();
    }

    @Test
    @DisplayName("BCrypt password encoder should hash and verify passwords securely")
    void bcryptHashingAndVerification() {
        String rawPassword = "Password@123";
        String encoded = passwordEncoder.encode(rawPassword);

        assertNotNull(encoded);
        assertTrue(encoded.startsWith("$2a$10$") || encoded.startsWith("$2b$10$"));
        assertTrue(passwordEncoder.matches(rawPassword, encoded));
        assertFalse(passwordEncoder.matches("WrongPassword", encoded));
    }

    @Test
    @DisplayName("JWT utils should generate valid token and parse subject and claims")
    void jwtTokenGenerationAndValidation() {
        String token = jwtUtils.generateTokenFromUsername("test.user", 99L, "ADMIN");

        assertNotNull(token);
        assertTrue(jwtUtils.validateJwtToken(token));
        assertEquals("test.user", jwtUtils.getUserNameFromJwtToken(token));
    }

    @Test
    @DisplayName("JWT utils should reject invalid or tampered token")
    void jwtTokenRejectionOnTampering() {
        String token = jwtUtils.generateTokenFromUsername("test.user", 99L, "ADMIN");
        String tampered = token + "xyz";

        assertFalse(jwtUtils.validateJwtToken(tampered));
    }

    @Test
    @DisplayName("JWT utils must fail securely in production profile if JWT_SECRET is missing")
    void jwtShouldFailInProdWhenSecretMissing() {
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        JwtUtils prodJwt = new JwtUtils(prodEnv);
        ReflectionTestUtils.setField(prodJwt, "jwtSecret", "");
        ReflectionTestUtils.setField(prodJwt, "jwtExpirationMs", 86400000L);

        assertThrows(IllegalStateException.class, prodJwt::init);
    }

    @Test
    @DisplayName("JWT utils must fail securely if JWT_SECRET is shorter than 32 bytes")
    void jwtShouldFailWhenSecretTooShort() {
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        JwtUtils weakJwt = new JwtUtils(prodEnv);
        ReflectionTestUtils.setField(weakJwt, "jwtSecret", "short-weak-key");
        ReflectionTestUtils.setField(weakJwt, "jwtExpirationMs", 86400000L);

        assertThrows(IllegalStateException.class, weakJwt::init);
    }
}
