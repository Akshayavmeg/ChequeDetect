package com.massmutual.cheque.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.massmutual.cheque.dto.LoginRequest;
import com.massmutual.cheque.dto.LoginResponse;
import com.massmutual.cheque.entity.Role;
import com.massmutual.cheque.entity.User;
import com.massmutual.cheque.exception.InvalidCredentialsException;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.security.JwtService;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock private UserRepository userRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private JwtService jwtService;

    @InjectMocks private AuthService authService;

    @Test
    void issuesTokenForValidCredentials() {
        User user = new User("reviewer.demo", "reviewer.demo@massmutual.test", "hashed", Role.REVIEWER);
        when(userRepository.findByUsernameIgnoreCaseOrEmailIgnoreCase("reviewer.demo@massmutual.test", "reviewer.demo@massmutual.test"))
                .thenReturn(Optional.of(user));
        when(passwordEncoder.matches("Massmutual@123", "hashed")).thenReturn(true);
        when(jwtService.issueToken("reviewer.demo", "REVIEWER")).thenReturn("signed-jwt");
        when(jwtService.expirationSeconds()).thenReturn(3600L);

        LoginResponse response =
                authService.login(new LoginRequest("reviewer.demo@massmutual.test", "Massmutual@123"));

        assertThat(response.accessToken()).isEqualTo("signed-jwt");
        assertThat(response.role()).isEqualTo("REVIEWER");
        assertThat(response.username()).isEqualTo("reviewer.demo");
        assertThat(response.expiresIn()).isEqualTo(3600L);
    }

    @Test
    void rejectsUnknownUser() {
        when(userRepository.findByUsernameIgnoreCaseOrEmailIgnoreCase("ghost@massmutual.test", "ghost@massmutual.test"))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.login(new LoginRequest("ghost@massmutual.test", "whatever")))
                .isInstanceOf(InvalidCredentialsException.class);
    }

    @Test
    void rejectsWrongPassword() {
        User user = new User("reviewer.demo", "reviewer.demo@massmutual.test", "hashed", Role.REVIEWER);
        when(userRepository.findByUsernameIgnoreCaseOrEmailIgnoreCase("reviewer.demo@massmutual.test", "reviewer.demo@massmutual.test"))
                .thenReturn(Optional.of(user));
        when(passwordEncoder.matches("wrong", "hashed")).thenReturn(false);

        assertThatThrownBy(() -> authService.login(new LoginRequest("reviewer.demo@massmutual.test", "wrong")))
                .isInstanceOf(InvalidCredentialsException.class);
    }
}
