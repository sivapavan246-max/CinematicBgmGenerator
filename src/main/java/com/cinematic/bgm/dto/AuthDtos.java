package com.cinematic.bgm.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;

public class AuthDtos {

    public record RegisterRequest(
        @NotBlank(message = "Username is required")
        @Size(min = 3, max = 50, message = "Username must be 3–50 characters")
        String username,

        @NotBlank(message = "Email is required")
        @Email(message = "Valid email is required")
        @Size(max = 120, message = "Email must be under 120 characters")
        String email,

        @NotBlank(message = "Password is required")
        @Size(min = 6, max = 100, message = "Password must be at least 6 characters")
        String password
    ) {}

    public record LoginRequest(
        @NotBlank(message = "Username or email is required")
        String usernameOrEmail,

        @NotBlank(message = "Password is required")
        String password
    ) {}

    public record UserInfo(
        Long id,
        String username,
        String email,
        Instant createdAt
    ) {}

    public record AuthResponse(
        String token,
        UserInfo user
    ) {}
}
