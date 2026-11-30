package com.cinematic.bgm.security;

public record AuthenticatedUser(Long id, String username, String email) {}
