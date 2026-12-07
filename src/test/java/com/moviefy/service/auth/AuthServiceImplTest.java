package com.moviefy.service.auth;

import com.moviefy.database.model.dto.databaseDto.user.*;
import com.moviefy.database.model.entity.user.AppUser;
import com.moviefy.database.model.entity.user.EmailVerificationToken;
import com.moviefy.database.model.entity.user.PasswordResetToken;
import com.moviefy.database.model.entity.user.UserRole;
import com.moviefy.database.repository.user.UserRepository;
import com.moviefy.exceptions.EmailAlreadyTakenException;
import com.moviefy.exceptions.ExpiredPasswordResetTokenException;
import com.moviefy.exceptions.ExpiredVerificationTokenException;
import com.moviefy.exceptions.InvalidTokenException;
import com.moviefy.service.auth.email.EmailService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("AuthServiceImpl – регистрация, потвърждение и смяна на парола")
class AuthServiceImplTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private EmailService emailService;
    @Mock
    private ApplicationEventPublisher publisher;

    private AuthServiceImpl authService;

    @BeforeEach
    void setUp() {
        authService = new AuthServiceImpl(userRepository, passwordEncoder, emailService, publisher);
        ReflectionTestUtils.setField(authService, "adminEmails", List.of("boss@moviefy.com", " "));
    }

    private static RegisterUserDTO registration(String email) {
        RegisterUserDTO dto = new RegisterUserDTO();
        dto.setEmail(email);
        dto.setFirstName("  John ");
        dto.setLastName("   ");
        dto.setPassword("secret123");
        return dto;
    }

    private static AppUser user(String email) {
        AppUser user = new AppUser();
        user.setId(1L);
        user.setEmail(email);
        return user;
    }

    @Nested
    @DisplayName("register")
    class Register {

        @Test
        void createsUserWithHashedPasswordAndSendsVerificationEmail() {
            when(userRepository.existsByEmail("john@example.com")).thenReturn(false);
            when(passwordEncoder.encode("secret123")).thenReturn("HASH");
            when(emailService.generateEmailVerificationToken(any())).thenReturn("raw-token");

            authService.register(registration("  John@Example.COM "));

            ArgumentCaptor<AppUser> saved = ArgumentCaptor.forClass(AppUser.class);
            verify(userRepository).save(saved.capture());
            AppUser user = saved.getValue();

            assertThat(user.getEmail()).isEqualTo("john@example.com");
            assertThat(user.getPasswordHash()).isEqualTo("HASH");
            assertThat(user.getFirstName()).isEqualTo("John");
            assertThat(user.getLastName()).isNull();
            assertThat(user.getRoles()).containsExactly(UserRole.USER);
            assertThat(user.isEmailVerified()).isFalse();

            verify(emailService).sendVerificationEmail("john@example.com", "raw-token");
        }

        @Test
        void configuredAdminEmailGetsAdminRole() {
            when(userRepository.existsByEmail("boss@moviefy.com")).thenReturn(false);

            authService.register(registration("BOSS@moviefy.com"));

            ArgumentCaptor<AppUser> saved = ArgumentCaptor.forClass(AppUser.class);
            verify(userRepository).save(saved.capture());
            assertThat(saved.getValue().getRoles()).containsExactlyInAnyOrder(UserRole.USER, UserRole.ADMIN);
        }

        @Test
        void duplicateEmailIsRejectedWithoutSaving() {
            when(userRepository.existsByEmail("john@example.com")).thenReturn(true);

            assertThatThrownBy(() -> authService.register(registration("john@example.com")))
                    .isInstanceOf(EmailAlreadyTakenException.class);

            verify(userRepository, never()).save(any());
            verifyNoInteractions(emailService);
        }
    }

    @Nested
    @DisplayName("verifyEmail")
    class VerifyEmail {

        private EmailVerificationTokenDTO dto(String token) {
            EmailVerificationTokenDTO dto = new EmailVerificationTokenDTO();
            dto.setToken(token);
            return dto;
        }

        @Test
        void validTokenVerifiesUserAndIsConsumed() {
            AppUser user = user("john@example.com");
            EmailVerificationToken token = new EmailVerificationToken();
            token.setUser(user);
            token.setExpiresAt(LocalDateTime.now().plusMinutes(5));
            when(emailService.findEmailVerificationToken("abc")).thenReturn(Optional.of(token));

            authService.verifyEmail(dto("abc"));

            assertThat(user.isEmailVerified()).isTrue();
            verify(emailService).deleteEmailVerificationTokens(token);
            verify(userRepository).save(user);
        }

        @Test
        void unknownTokenIsRejected() {
            when(emailService.findEmailVerificationToken("nope")).thenReturn(Optional.empty());

            assertThatThrownBy(() -> authService.verifyEmail(dto("nope")))
                    .isInstanceOf(InvalidTokenException.class);
        }

        @Test
        void expiredTokenIsRejectedAndUserStaysUnverified() {
            AppUser user = user("john@example.com");
            EmailVerificationToken token = new EmailVerificationToken();
            token.setUser(user);
            token.setExpiresAt(LocalDateTime.now().minusSeconds(1));
            when(emailService.findEmailVerificationToken("old")).thenReturn(Optional.of(token));

            assertThatThrownBy(() -> authService.verifyEmail(dto("old")))
                    .isInstanceOf(ExpiredVerificationTokenException.class);
            assertThat(user.isEmailVerified()).isFalse();
            verify(userRepository, never()).save(any());
        }

        @Test
        void resendIssuesNewTokenAndDeletesOldOne() {
            AppUser user = user("john@example.com");
            EmailVerificationToken old = new EmailVerificationToken();
            old.setUser(user);
            when(emailService.findEmailVerificationToken("old")).thenReturn(Optional.of(old));
            when(emailService.generateEmailVerificationToken(user)).thenReturn("new");

            authService.resendEmailVerification(dto("old"));

            verify(emailService).sendVerificationEmail("john@example.com", "new");
            verify(emailService).deleteEmailVerificationTokens(old);
        }
    }

    @Nested
    @DisplayName("password reset")
    class PasswordReset {

        @Test
        void requestForUnknownEmailIsSilentlyIgnored() {
            PasswordResetRequestDTO dto = new PasswordResetRequestDTO();
            dto.setEmail("ghost@example.com");
            when(userRepository.findByEmail("ghost@example.com")).thenReturn(Optional.empty());

            authService.requestPasswordReset(dto);

            verifyNoInteractions(emailService);
        }

        @Test
        void requestForKnownEmailSendsResetLink() {
            AppUser user = user("john@example.com");
            PasswordResetRequestDTO dto = new PasswordResetRequestDTO();
            dto.setEmail("john@example.com");
            when(userRepository.findByEmail("john@example.com")).thenReturn(Optional.of(user));
            when(emailService.generatePasswordResetToken(user)).thenReturn("reset");

            authService.requestPasswordReset(dto);

            verify(emailService).sendPasswordResetEmail("john@example.com", "reset");
        }

        @Test
        void requestIsCaseInsensitiveLikeRegistration() {
            // emails are stored lower-cased on registration, so the lookup must normalise too
            AppUser user = user("john@example.com");
            PasswordResetRequestDTO dto = new PasswordResetRequestDTO();
            dto.setEmail(" John@Example.com ");
            when(userRepository.findByEmail("john@example.com")).thenReturn(Optional.of(user));
            when(emailService.generatePasswordResetToken(user)).thenReturn("reset");

            authService.requestPasswordReset(dto);

            verify(emailService).sendPasswordResetEmail("john@example.com", "reset");
        }

        @Test
        void confirmChangesPasswordConsumesTokenAndPublishesEvent() {
            AppUser user = user("john@example.com");
            user.setPasswordHash("OLD");
            PasswordResetToken token = new PasswordResetToken();
            token.setUser(user);
            token.setExpiresAt(LocalDateTime.now().plusMinutes(10));
            when(emailService.findPasswordResetToken("t")).thenReturn(Optional.of(token));
            when(passwordEncoder.encode("newPass1")).thenReturn("NEW");

            PasswordResetConfirmDTO dto = new PasswordResetConfirmDTO();
            dto.setToken("t");
            dto.setPassword("newPass1");
            authService.confirmPasswordReset(dto);

            assertThat(user.getPasswordHash()).isEqualTo("NEW");
            verify(emailService).deletePasswordResetToken(token);
            verify(publisher).publishEvent(new PasswordResetConfirmedEvent("john@example.com"));
        }

        @Test
        void expiredResetTokenIsRejected() {
            PasswordResetToken token = new PasswordResetToken();
            token.setUser(user("john@example.com"));
            token.setExpiresAt(LocalDateTime.now().minusMinutes(1));
            when(emailService.findPasswordResetToken("t")).thenReturn(Optional.of(token));

            PasswordResetTokenCheckDTO dto = new PasswordResetTokenCheckDTO();
            dto.setToken("t");

            assertThatThrownBy(() -> authService.checkPasswordResetToken(dto))
                    .isInstanceOf(ExpiredPasswordResetTokenException.class);
        }

        @Test
        void unknownResetTokenIsRejected() {
            when(emailService.findPasswordResetToken("x")).thenReturn(Optional.empty());
            PasswordResetTokenCheckDTO dto = new PasswordResetTokenCheckDTO();
            dto.setToken("x");

            assertThatThrownBy(() -> authService.checkPasswordResetToken(dto))
                    .isInstanceOf(InvalidTokenException.class);
        }
    }
}
