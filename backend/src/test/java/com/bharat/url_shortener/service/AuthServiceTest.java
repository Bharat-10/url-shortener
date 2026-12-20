package com.bharat.url_shortener.service;

import com.bharat.url_shortener.dto.TokenResponse;
import com.bharat.url_shortener.entity.RefreshToken;
import com.bharat.url_shortener.entity.User;
import com.bharat.url_shortener.exception.EmailAlreadyExistsException;
import com.bharat.url_shortener.exception.InvalidCredentialsException;
import com.bharat.url_shortener.exception.InvalidRefreshTokenException;
import com.bharat.url_shortener.repository.RefreshTokenRepository;
import com.bharat.url_shortener.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private RefreshTokenRepository refreshTokenRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private JwtService jwtService;

    @InjectMocks
    private AuthService authService;

    @BeforeEach
    void setUp() {
        // @Value isn't processed in a plain unit test, so set the 7-day refresh expiry by hand
        ReflectionTestUtils.setField(authService, "refreshExpiration", 604_800_000L);
        lenient().when(refreshTokenRepository.save(any(RefreshToken.class)))
                .thenAnswer(inv -> inv.getArgument(0));
    }

    private User user(Long id, String email, String hash) {
        User user = new User();
        user.setId(id);
        user.setEmail(email);
        user.setPasswordHash(hash);
        return user;
    }

    private RefreshToken refreshToken(Long userId, String token, boolean revoked, LocalDateTime expiresAt) {
        RefreshToken rt = new RefreshToken();
        rt.setUserId(userId);
        rt.setToken(token);
        rt.setRevoked(revoked);
        rt.setExpiresAt(expiresAt);
        return rt;
    }

    // ---------- signup ----------

    @Test
    void signup_storesHashedPassword_neverThePlainText() {
        when(passwordEncoder.encode("secret123")).thenReturn("$2a$10$hashed");
        when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        User saved = authService.signup("a@b.com", "secret123");

        assertThat(saved.getPasswordHash()).isEqualTo("$2a$10$hashed").isNotEqualTo("secret123");
    }

    @Test
    void signup_duplicateEmail_throws() {
        when(passwordEncoder.encode("secret123")).thenReturn("hash");
        when(userRepository.save(any(User.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate email"));

        assertThatThrownBy(() -> authService.signup("a@b.com", "secret123"))
                .isInstanceOf(EmailAlreadyExistsException.class);
    }

    // ---------- login ----------

    @Test
    void login_correctPassword_returnsAccessAndRefreshTokens() {
        when(userRepository.findByEmail("a@b.com")).thenReturn(Optional.of(user(1L, "a@b.com", "hash")));
        when(passwordEncoder.matches("secret123", "hash")).thenReturn(true);
        when(jwtService.generateToken(1L)).thenReturn("access-jwt");

        TokenResponse tokens = authService.login("a@b.com", "secret123");

        assertThat(tokens.accessToken()).isEqualTo("access-jwt");
        assertThat(tokens.refreshToken()).isNotBlank();
    }

    @Test
    void login_wrongPassword_throws_andIssuesNoTokens() {
        when(userRepository.findByEmail("a@b.com")).thenReturn(Optional.of(user(1L, "a@b.com", "hash")));
        when(passwordEncoder.matches("wrong", "hash")).thenReturn(false);

        assertThatThrownBy(() -> authService.login("a@b.com", "wrong"))
                .isInstanceOf(InvalidCredentialsException.class);
        verify(jwtService, never()).generateToken(any());
    }

    @Test
    void login_unknownEmail_givesSameErrorAsWrongPassword() {
        when(userRepository.findByEmail("ghost@b.com")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.login("ghost@b.com", "x"))
                .isInstanceOf(InvalidCredentialsException.class)
                .hasMessage("Invalid email or password");
    }

    // ---------- refresh token rotation ----------

    @Test
    void refresh_validToken_revokesOldOne_andIssuesANewOne() {
        RefreshToken old = refreshToken(1L, "old-token", false, LocalDateTime.now().plusDays(1));
        when(refreshTokenRepository.findByToken("old-token")).thenReturn(Optional.of(old));
        when(jwtService.generateToken(1L)).thenReturn("new-access-jwt");

        TokenResponse tokens = authService.refresh("old-token");

        assertThat(old.isRevoked()).isTrue();
        assertThat(tokens.accessToken()).isEqualTo("new-access-jwt");
        assertThat(tokens.refreshToken()).isNotEqualTo("old-token");
    }

    @Test
    void refresh_reusedRevokedToken_logsOutAllSessions() {
        RefreshToken stolen = refreshToken(1L, "used-token", true, LocalDateTime.now().plusDays(1));
        RefreshToken session1 = refreshToken(1L, "s1", false, LocalDateTime.now().plusDays(1));
        RefreshToken session2 = refreshToken(1L, "s2", false, LocalDateTime.now().plusDays(1));
        when(refreshTokenRepository.findByToken("used-token")).thenReturn(Optional.of(stolen));
        when(refreshTokenRepository.findAllByUserId(1L)).thenReturn(List.of(session1, session2));

        assertThatThrownBy(() -> authService.refresh("used-token"))
                .isInstanceOf(InvalidRefreshTokenException.class)
                .hasMessageContaining("All sessions have been logged out");
        assertThat(session1.isRevoked()).isTrue();
        assertThat(session2.isRevoked()).isTrue();
        verify(refreshTokenRepository).saveAll(List.of(session1, session2));
        verify(jwtService, never()).generateToken(any());
    }

    @Test
    void refresh_expiredToken_isDeleted_andRejected() {
        RefreshToken expired = refreshToken(1L, "expired", false, LocalDateTime.now().minusMinutes(1));
        when(refreshTokenRepository.findByToken("expired")).thenReturn(Optional.of(expired));

        assertThatThrownBy(() -> authService.refresh("expired"))
                .isInstanceOf(InvalidRefreshTokenException.class)
                .hasMessageContaining("expired");
        verify(refreshTokenRepository).delete(expired);
    }

    @Test
    void refresh_unknownToken_isRejected() {
        when(refreshTokenRepository.findByToken("made-up")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.refresh("made-up"))
                .isInstanceOf(InvalidRefreshTokenException.class);
    }
}
