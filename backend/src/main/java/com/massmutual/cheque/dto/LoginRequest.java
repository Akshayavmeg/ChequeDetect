package com.massmutual.cheque.dto;

import jakarta.validation.constraints.NotBlank;

// Field is "username" per docs/api-design.md §2.1; the login UI collects an
// email and the frontend sends that value in this field.
public record LoginRequest(
    @NotBlank(message = "username is required") String username,
    @NotBlank(message = "password is required") String password) {}
