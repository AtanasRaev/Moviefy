package com.moviefy.service.auth.email;

import com.moviefy.database.model.entity.user.AppUser;
import com.moviefy.database.model.entity.user.EmailVerificationToken;
import com.moviefy.database.model.entity.user.PasswordResetToken;
import com.moviefy.database.repository.user.EmailVerificationTokenRepository;
import com.moviefy.database.repository.user.PasswordResetTokenRepository;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("EmailServiceImpl – токени и имейли")
class EmailServiceImplTest {

    @Mock
    private JavaMailSender mailSender;
    @Mock
    private EmailVerificationTokenRepository verificationRepo;
    @Mock
    private PasswordResetTokenRepository resetRepo;

    private EmailServiceImpl emailService;

    @BeforeEach
    void setUp() {
        emailService = new EmailServiceImpl(mailSender, verificationRepo, resetRepo, new DefaultResourceLoader());
        ReflectionTestUtils.setField(emailService, "from", "no-reply@moviefy.test");
        ReflectionTestUtils.setField(emailService, "frontendUrl", "https://front.test");
        ReflectionTestUtils.setField(emailService, "logoUrl", "https://front.test/logo.png");
    }

    static String sha256(String raw) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
    }

    /** Decoded text of all parts of the (multipart) message. */
    static String bodyOf(Part part) throws Exception {
        Object content = part.getContent();
        if (content instanceof Multipart multipart) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < multipart.getCount(); i++) {
                sb.append(bodyOf(multipart.getBodyPart(i)));
            }
            return sb.toString();
        }
        return content.toString();
    }

    @Test
    void verificationTokenIsStoredOnlyAsSha256Hash() throws Exception {
        AppUser user = new AppUser();

        String raw = emailService.generateEmailVerificationToken(user);

        ArgumentCaptor<EmailVerificationToken> saved = ArgumentCaptor.forClass(EmailVerificationToken.class);
        verify(verificationRepo).save(saved.capture());

        assertThat(raw).hasSize(43).matches("[A-Za-z0-9_-]+"); // 32 random bytes, URL-safe base64
        assertThat(saved.getValue().getTokenHash()).isEqualTo(sha256(raw)).isNotEqualTo(raw);
        assertThat(saved.getValue().getUser()).isSameAs(user);
        assertThat(saved.getValue().getExpiresAt())
                .isCloseTo(LocalDateTime.now().plusMinutes(15), within(5, java.time.temporal.ChronoUnit.SECONDS));
    }

    @Test
    void tokensAreUnique() {
        String a = emailService.generatePasswordResetToken(new AppUser());
        String b = emailService.generatePasswordResetToken(new AppUser());
        assertThat(a).isNotEqualTo(b);
        verify(resetRepo, times(2)).save(any(PasswordResetToken.class));
    }

    @Test
    void lookupHashesTheIncomingRawToken() throws Exception {
        when(verificationRepo.findByTokenHash(sha256("raw"))).thenReturn(Optional.empty());
        emailService.findEmailVerificationToken("raw");
        verify(verificationRepo).findByTokenHash(sha256("raw"));
    }

    @Test
    void verificationEmailContainsFrontendLinkWithToken() throws Exception {
        when(mailSender.createMimeMessage()).thenReturn(new MimeMessage((Session) null));

        emailService.sendVerificationEmail("john@example.com", "TOKEN123");

        ArgumentCaptor<MimeMessage> sent = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender).send(sent.capture());
        MimeMessage message = sent.getValue();
        message.saveChanges();

        assertThat(message.getSubject()).isEqualTo("Verify your Moviefy account");
        assertThat(message.getAllRecipients()[0].toString()).isEqualTo("john@example.com");
        assertThat(message.getFrom()[0].toString()).isEqualTo("no-reply@moviefy.test");
        assertThat(message.getContent()).isInstanceOf(MimeMultipart.class);
        assertThat(bodyOf(message))
                .contains("https://front.test/verify-email?token=TOKEN123")
                .doesNotContain("{{VERIFY_URL}}");
    }

    @Test
    void passwordResetEmailContainsResetLink() throws Exception {
        when(mailSender.createMimeMessage()).thenReturn(new MimeMessage((Session) null));

        emailService.sendPasswordResetEmail("john@example.com", "RST");

        ArgumentCaptor<MimeMessage> sent = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender).send(sent.capture());
        assertThat(sent.getValue().getSubject()).isEqualTo("Reset your password");
        assertThat(bodyOf(sent.getValue())).contains("password-reset?token=RST").doesNotContain("{{RESET_URL}}");
    }
}
