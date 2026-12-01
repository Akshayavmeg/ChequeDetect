package com.massmutual.cheque.controller;

import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.massmutual.cheque.entity.Role;
import com.massmutual.cheque.entity.User;
import com.massmutual.cheque.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/**
 * Exercises the real HTTP stack (controller + security filter chain + JPA + H2) end to end.
 * This is the only place login, JWT auth, and role-based access are verified together.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AuthIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private ObjectMapper objectMapper;

    @BeforeEach
    void seedUsers() {
        userRepository.deleteAll();
        userRepository.save(
                new User("admin.demo", "admin.demo@massmutual.test", passwordEncoder.encode("Massmutual@123"), Role.ADMIN));
        userRepository.save(
                new User(
                        "reviewer.demo",
                        "reviewer.demo@massmutual.test",
                        passwordEncoder.encode("Massmutual@123"),
                        Role.REVIEWER));
    }

    @Test
    void loginWithValidCredentialsReturnsToken() throws Exception {
        mockMvc
                .perform(
                        post("/api/v1/auth/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(new LoginBody("admin.demo@massmutual.test", "Massmutual@123"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role", is("ADMIN")))
                .andExpect(jsonPath("$.username", is("admin.demo")));
    }

    @Test
    void loginWithWrongPasswordReturns401WithErrorEnvelope() throws Exception {
        mockMvc
                .perform(
                        post("/api/v1/auth/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(new LoginBody("admin.demo@massmutual.test", "wrong-password"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode", is("INVALID_CREDENTIALS")))
                .andExpect(jsonPath("$.status", is(401)));
    }

    @Test
    void meWithoutTokenReturns401() throws Exception {
        mockMvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void meWithValidTokenReturnsIdentity() throws Exception {
        String token = extractToken("reviewer.demo@massmutual.test");

        mockMvc
                .perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username", is("reviewer.demo")))
                .andExpect(jsonPath("$.role", is("REVIEWER")));
    }

    @Test
    void adminPingAllowsAdminRole() throws Exception {
        String token = extractToken("admin.demo@massmutual.test");

        mockMvc
                .perform(get("/api/v1/admin/ping").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("ok")));
    }

    @Test
    void adminPingRejectsNonAdminRole() throws Exception {
        String token = extractToken("reviewer.demo@massmutual.test");

        mockMvc
                .perform(get("/api/v1/admin/ping").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode", is("ACCESS_DENIED")));
    }

    private String extractToken(String email) throws Exception {
        String body =
                mockMvc
                        .perform(
                                post("/api/v1/auth/login")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(objectMapper.writeValueAsString(new LoginBody(email, "Massmutual@123"))))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        return objectMapper.readTree(body).get("accessToken").asText();
    }

    private record LoginBody(String username, String password) {}
}
