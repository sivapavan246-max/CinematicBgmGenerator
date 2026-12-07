package com.cinematic.bgm.security;

import com.cinematic.bgm.CinematicBgmApplication;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Security hardening and functional regression tests for {@link JwtService}.
 */
class JwtServiceTests {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String VALID_32_BYTE_SECRET = "0123456789abcdef0123456789abcdef";
    private static final String DIFFERENT_VALID_SECRET = "fedcba9876543210fedcba9876543210";

    @Test
    void acceptsValidSecretWithAtLeast32Utf8Bytes() {
        JwtService exact32 = new JwtService(VALID_32_BYTE_SECRET, 604800000L, MAPPER);
        String multiByte32Utf8 = "\u00E9".repeat(16); // 16 chars x 2 UTF-8 bytes = 32 bytes
        JwtService utf8Service = new JwtService(multiByte32Utf8, 604800000L, MAPPER);

        String tokenA = exact32.generateToken(7L, "composer");
        String tokenB = utf8Service.generateToken(8L, "orchestrator");

        JwtService.TokenClaims claimsA = exact32.parseAndValidate(tokenA);
        JwtService.TokenClaims claimsB = utf8Service.parseAndValidate(tokenB);

        assertNotNull(claimsA);
        assertEquals(7L, claimsA.userId());
        assertEquals("composer", claimsA.username());

        assertNotNull(claimsB);
        assertEquals(8L, claimsB.userId());
        assertEquals("orchestrator", claimsB.username());
    }

    @Test
    void rejectsSecretShorterThan32Utf8BytesWithoutLeakingSecret() {
        String shortSecret = "too-short-31-byte-secret-value!"; // 31 bytes
        assertEquals(31, shortSecret.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);

        IllegalStateException ex = assertThrows(
            IllegalStateException.class,
            () -> new JwtService(shortSecret, 604800000L, MAPPER)
        );
        assertTrue(ex.getMessage().contains("at least 32"));
        assertFalse(ex.getMessage().contains(shortSecret), "Exception must never leak configured secret");
    }

    @Test
    void rejectsNullEmptyAndWhitespaceOnlySecrets() {
        for (String blankSecret : Arrays.asList(null, "", "   ", "                                ")) {
            IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> new JwtService(blankSecret, 604800000L, MAPPER)
            );
            assertTrue(ex.getMessage().contains("at least 32"));
        }
    }

    @Test
    void rejectsObviousPlaceholderSecretsWithoutLeakingValue() {
        List<String> placeholders = List.of(
            "CHANGE_ME_AT_LEAST_32_CHAR_JWT_SECRET_PLACEHOLDER",
            "local-change_me-signing-secret-32-bytes",
            "temporary-placeholder-signing-key-32bytes",
            "dev_PLACEHOLDER_key_that_is_over_32_bytes_long"
        );
        for (String placeholder : placeholders) {
            IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> new JwtService(placeholder, 604800000L, MAPPER)
            );
            assertTrue(ex.getMessage().contains("at least 32"));
            assertFalse(ex.getMessage().contains(placeholder), "Exception must never expose secret text");
        }
    }

    @Test
    void validSecretGeneratesAndValidatesHs256JwtToken() {
        JwtService service = new JwtService(VALID_32_BYTE_SECRET, 604800000L, MAPPER);
        String token = service.generateToken(42L, "cinematic_user");

        assertNotNull(token);
        assertEquals(3, token.split("\\.").length);

        JwtService.TokenClaims claims = service.parseAndValidate(token);
        assertNotNull(claims);
        assertEquals(42L, claims.userId());
        assertEquals("cinematic_user", claims.username());

        // Malformed or tampered tokens are rejected
        assertNull(service.parseAndValidate(null));
        assertNull(service.parseAndValidate("  "));
        assertNull(service.parseAndValidate("invalid.token"));
        assertNull(service.parseAndValidate(token + "tamper"));
    }

    @Test
    void rejectsTokenSignedWithDifferentSecret() {
        JwtService issuer = new JwtService(VALID_32_BYTE_SECRET, 604800000L, MAPPER);
        JwtService verifier = new JwtService(DIFFERENT_VALID_SECRET, 604800000L, MAPPER);

        String token = issuer.generateToken(99L, "signer_a");
        assertNotNull(issuer.parseAndValidate(token));
        assertNull(verifier.parseAndValidate(token), "Verifier with different secret must reject token");
    }

    @Test
    void preservesDeterministicExpirationAndMinimum60SecondFloor() {
        Instant issuedAt = Instant.parse("2026-12-05T12:00:00Z");
        Clock issueClock = Clock.fixed(issuedAt, ZoneOffset.UTC);

        // Configured expiration 120s -> expires at +120s
        JwtService issuer120 = new JwtService(VALID_32_BYTE_SECRET, 120_000L, MAPPER, issueClock);
        String token120 = issuer120.generateToken(10L, "timed_user");

        JwtService at119 = new JwtService(
            VALID_32_BYTE_SECRET, 120_000L, MAPPER,
            Clock.fixed(issuedAt.plusSeconds(119), ZoneOffset.UTC)
        );
        assertNotNull(at119.parseAndValidate(token120), "Token should remain valid 1s before expiry");

        JwtService at120 = new JwtService(
            VALID_32_BYTE_SECRET, 120_000L, MAPPER,
            Clock.fixed(issuedAt.plusSeconds(120), ZoneOffset.UTC)
        );
        assertNull(at120.parseAndValidate(token120), "Token should expire at exact exp timestamp");

        // Sub-60s expiration preserves existing Math.max(60, expirationMs / 1000L) minimum floor
        JwtService issuerFloor = new JwtService(VALID_32_BYTE_SECRET, 5_000L, MAPPER, issueClock);
        String floorToken = issuerFloor.generateToken(11L, "floor_user");

        JwtService at59 = new JwtService(
            VALID_32_BYTE_SECRET, 5_000L, MAPPER,
            Clock.fixed(issuedAt.plusSeconds(59), ZoneOffset.UTC)
        );
        assertNotNull(at59.parseAndValidate(floorToken), "Minimum 60s expiration floor should hold at 59s");

        JwtService at60 = new JwtService(
            VALID_32_BYTE_SECRET, 5_000L, MAPPER,
            Clock.fixed(issuedAt.plusSeconds(60), ZoneOffset.UTC)
        );
        assertNull(at60.parseAndValidate(floorToken), "Token should expire at 60s boundary");
    }

    @Test
    void isolatedSpringStartupFailsWithoutValidJwtSecretAndSucceedsWithValidSecret() {
        String[] baseProps = new String[]{
            "--spring.config.location=classpath:/application.properties",
            "--server.port=0",
            "--spring.datasource.url=jdbc:h2:mem:jwtstartup;MODE=MySQL;DB_CLOSE_DELAY=-1",
            "--spring.datasource.username=sa",
            "--spring.datasource.password=",
            "--spring.datasource.driver-class-name=org.h2.Driver",
            "--spring.jpa.hibernate.ddl-auto=create-drop",
            "--app.audio.enabled=false"
        };

        // 1. Missing JWT_SECRET fails startup (no fallback in application.properties)
        Exception missingEx = assertThrows(Exception.class, () -> {
            try (ConfigurableApplicationContext ignored = new SpringApplicationBuilder(CinematicBgmApplication.class)
                    .web(WebApplicationType.SERVLET)
                    .properties("spring.main.banner-mode=off")
                    .run(baseProps)) {
                fail("Startup must fail when JWT_SECRET is absent");
            }
        });
        assertTrue(exceptionChainMessage(missingEx).contains("JWT_SECRET"),
            "Startup failure should clearly point to missing JWT_SECRET");

        // 2. Short and placeholder JWT_SECRET values fail startup without leaking secret
        for (String bad : List.of("short-key", "CHANGE_ME_AT_LEAST_32_CHAR_JWT_SECRET_PLACEHOLDER")) {
            String[] badArgs = Arrays.copyOf(baseProps, baseProps.length + 1);
            badArgs[baseProps.length] = "--JWT_SECRET=" + bad;
            Exception ex = assertThrows(Exception.class, () -> {
                try (ConfigurableApplicationContext ignored = new SpringApplicationBuilder(CinematicBgmApplication.class)
                        .web(WebApplicationType.SERVLET)
                        .properties("spring.main.banner-mode=off")
                        .run(badArgs)) {
                    fail("Startup must fail for invalid JWT_SECRET");
                }
            });
            String chain = exceptionChainMessage(ex);
            assertTrue(chain.contains("JWT_SECRET") || chain.contains("at least 32"));
            assertFalse(chain.contains(bad), "Startup exception chain must never leak secret");
        }

        // 3. Valid >= 32-byte JWT_SECRET succeeds cleanly
        String[] validArgs = Arrays.copyOf(baseProps, baseProps.length + 1);
        validArgs[baseProps.length] = "--JWT_SECRET=" + VALID_32_BYTE_SECRET;
        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(CinematicBgmApplication.class)
                .web(WebApplicationType.SERVLET)
                .properties("spring.main.banner-mode=off")
                .run(validArgs)) {
            JwtService jwt = ctx.getBean(JwtService.class);
            String token = jwt.generateToken(1L, "startup_user");
            JwtService.TokenClaims parsed = jwt.parseAndValidate(token);
            assertNotNull(parsed);
            assertEquals(1L, parsed.userId());
            assertEquals("startup_user", parsed.username());
        }
    }

    private static String exceptionChainMessage(Throwable ex) {
        StringBuilder chain = new StringBuilder();
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (t.getMessage() != null) chain.append(t.getMessage()).append(' ');
        }
        return chain.toString();
    }
}
