package com.cinematic.bgm.security;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

@Service
public class JwtService {

    private static final int MIN_SECRET_BYTES = 32;

    private final byte[] secretBytes;
    private final long expirationMs;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public JwtService(
            @Value("${app.security.jwt-secret}") String secret,
            @Value("${app.security.jwt-expiration-ms}") long expirationMs,
            ObjectMapper objectMapper) {
        this(secret, expirationMs, objectMapper, Clock.systemUTC());
    }

    JwtService(
            String secret,
            long expirationMs,
            ObjectMapper objectMapper,
            Clock clock) {
        this.secretBytes = validateAndEncodeSecret(secret);
        this.expirationMs = expirationMs;
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    private static byte[] validateAndEncodeSecret(String secret) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException(
                "Invalid JWT configuration: a valid JWT_SECRET of at least 32 UTF-8 bytes is required and must not be blank."
            );
        }
        String normalized = secret.toUpperCase(Locale.ROOT);
        if (normalized.contains("CHANGE_ME") || normalized.contains("PLACEHOLDER")) {
            throw new IllegalStateException(
                "Invalid JWT configuration: placeholder secrets are not permitted; a valid JWT_SECRET of at least 32 UTF-8 bytes is required."
            );
        }
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                "Invalid JWT configuration: configured JWT_SECRET is too short (" + bytes.length
                    + " UTF-8 bytes); a valid JWT_SECRET of at least 32 UTF-8 bytes is required."
            );
        }
        return bytes;
    }

    public String generateToken(Long userId, String username) {
        try {
            long nowSec = Instant.now(clock).getEpochSecond();
            long expSec = nowSec + Math.max(60, expirationMs / 1000L);

            String headerJson = "{\"alg\":\"HS256\",\"typ\":\"JWT\"}";
            String payloadJson = objectMapper.writeValueAsString(Map.of(
                "sub", String.valueOf(userId),
                "username", username,
                "iat", nowSec,
                "exp", expSec
            ));

            String headerB64 = base64UrlEncode(headerJson.getBytes(StandardCharsets.UTF_8));
            String payloadB64 = base64UrlEncode(payloadJson.getBytes(StandardCharsets.UTF_8));
            String signingInput = headerB64 + "." + payloadB64;
            String signatureB64 = base64UrlEncode(hmacSha256(signingInput));
            return signingInput + "." + signatureB64;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to generate JWT token", e);
        }
    }

    public TokenClaims parseAndValidate(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        try {
            String[] parts = token.split("\\.");
            if (parts.length != 3) {
                return null;
            }
            String signingInput = parts[0] + "." + parts[1];
            byte[] expectedSig = hmacSha256(signingInput);
            byte[] actualSig = Base64.getUrlDecoder().decode(parts[2]);
            if (!MessageDigest.isEqual(expectedSig, actualSig)) {
                return null;
            }

            byte[] payloadBytes = Base64.getUrlDecoder().decode(parts[1]);
            Map<String, Object> claims = objectMapper.readValue(payloadBytes, new TypeReference<>() {});
            long exp = ((Number) claims.get("exp")).longValue();
            if (Instant.now(clock).getEpochSecond() >= exp) {
                return null;
            }

            Long userId = Long.parseLong(String.valueOf(claims.get("sub")));
            String username = String.valueOf(claims.get("username"));
            return new TokenClaims(userId, username);
        } catch (Exception e) {
            return null;
        }
    }

    private byte[] hmacSha256(String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secretBytes, "HmacSHA256"));
        return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
    }

    private static String base64UrlEncode(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public record TokenClaims(Long userId, String username) {}
}
