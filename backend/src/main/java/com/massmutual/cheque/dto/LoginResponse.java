package com.massmutual.cheque.dto;

// Matches docs/api-design.md §2.1 response shape exactly.
public record LoginResponse(String accessToken, long expiresIn, String role, String username) {}
