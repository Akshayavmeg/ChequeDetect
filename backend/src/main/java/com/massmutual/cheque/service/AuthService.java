package com.massmutual.cheque.service;

import com.massmutual.cheque.dto.LoginRequest;
import com.massmutual.cheque.dto.LoginResponse;
import com.massmutual.cheque.entity.User;
import com.massmutual.cheque.exception.InvalidCredentialsException;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.security.JwtService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    public AuthService(UserRepository userRepository, PasswordEncoder passwordEncoder, JwtService jwtService) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
    }

    public LoginResponse login(LoginRequest request) {
        User user =
                userRepository
                        .findByUsernameIgnoreCaseOrEmailIgnoreCase(request.username(), request.username())
                        .orElseThrow(() -> new InvalidCredentialsException("Invalid email or password."));

        if (!user.isActive()) {
            throw new InvalidCredentialsException("This account is deactivated.");
        }
        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new InvalidCredentialsException("Invalid email or password.");
        }

        String token = jwtService.issueToken(user.getUsername(), user.getRole().name());
        return new LoginResponse(token, jwtService.expirationSeconds(), user.getRole().name(), user.getUsername());
    }
}
