package com.moviefy.it;

import com.maciejwalkowiak.wiremock.spring.ConfigureWireMock;
import com.maciejwalkowiak.wiremock.spring.EnableWireMock;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.PostgreSQLContainer;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Base class for integration tests.
 * <ul>
 *   <li>Real PostgreSQL 17 in Docker (Testcontainers) with the production Flyway migrations
 *       plus a small test catalogue; Hibernate runs with {@code ddl-auto=validate},
 *       so every test run also proves the migration matches the JPA entities.</li>
 *   <li>TMDB is replaced by a WireMock server ({@code tmdb.api.url} points to it).</li>
 *   <li>The SMTP sender is mocked; sent e-mails are captured so tests can read the links.</li>
 * </ul>
 * One container and one Spring context are shared by all subclasses (context caching).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnableWireMock(@ConfigureWireMock(name = "tmdb", property = "tmdb.api.url"))
public abstract class AbstractIntegrationTest {

    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    static {
        POSTGRES.start();
    }

    private static final Pattern TOKEN = Pattern.compile("token=([A-Za-z0-9_-]+)");

    @Autowired
    protected MockMvc mvc;
    @Autowired
    protected JdbcTemplate jdbc;
    @MockBean
    protected JavaMailSender mailSender;

    @BeforeEach
    void resetMail() {
        reset(mailSender);
        when(mailSender.createMimeMessage()).thenAnswer(inv -> new MimeMessage((Session) null));
    }

    /** All e-mails sent so far in the current test. */
    protected List<MimeMessage> sentEmails() {
        ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender, atLeastOnce()).send(captor.capture());
        return captor.getAllValues();
    }

    /** Extracts the raw token from the link in the most recent e-mail sent to {@code to}. */
    protected String lastTokenSentTo(String to) throws Exception {
        List<MimeMessage> emails = sentEmails();
        for (int i = emails.size() - 1; i >= 0; i--) {
            MimeMessage m = emails.get(i);
            if (m.getAllRecipients()[0].toString().equals(to)) {
                Matcher matcher = TOKEN.matcher(textOf(m));
                assertThat(matcher.find()).as("token link in e-mail").isTrue();
                return matcher.group(1);
            }
        }
        throw new AssertionError("No e-mail sent to " + to);
    }

    private static String textOf(Part part) throws Exception {
        Object content = part.getContent();
        if (content instanceof Multipart mp) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < mp.getCount(); i++) {
                sb.append(textOf(mp.getBodyPart(i)));
            }
            return sb.toString();
        }
        return String.valueOf(content);
    }

    // ---------- database reset (for tests that mutate the catalogue) ----------

    @Autowired
    private javax.sql.DataSource dataSource;
    @Autowired
    private org.springframework.cache.CacheManager cacheManager;

    /** Empties every table, re-applies the test catalogue and clears all application caches. */
    protected void resetDatabase() throws Exception {
        List<String> tables = jdbc.queryForList("""
                SELECT quote_ident(table_name) FROM information_schema.tables
                WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
                  AND table_name <> 'flyway_schema_history'
                """, String.class);
        jdbc.execute("TRUNCATE TABLE " + String.join(", ", tables) + " RESTART IDENTITY CASCADE");
        try (var connection = dataSource.getConnection()) {
            org.springframework.jdbc.datasource.init.ScriptUtils.executeSqlScript(connection,
                    new org.springframework.core.io.ClassPathResource("db/testdata/V1000__test_data.sql"));
        }
        cacheManager.getCacheNames().forEach(name -> cacheManager.getCache(name).clear());
    }

    // ---------- CSRF ----------

    /**
     * Obtains a real CSRF token exactly like the React client does: any response carries it in the
     * {@code X-XSRF-TOKEN} header, and it must be sent back in the same header with the same session.
     */
    protected RequestPostProcessor xsrf(MockHttpSession session) throws Exception {
        String token = mvc.perform(get("/ping").session(session))
                .andReturn().getResponse().getHeader("X-XSRF-TOKEN");
        assertThat(token).as("X-XSRF-TOKEN header").isNotBlank();
        return request -> {
            request.setSession(session);
            request.addHeader("X-XSRF-TOKEN", token);
            return request;
        };
    }

    /** CSRF token for an anonymous visitor (fresh session). */
    protected RequestPostProcessor xsrf() throws Exception {
        return xsrf(new MockHttpSession());
    }

    // ---------- account helpers ----------

    protected void register(String email, String password) throws Exception {
        mvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"%s","first_name":"Test","last_name":"User"}
                                """.formatted(email, password)))
                .andExpect(status().isCreated());
    }

    protected void verifyEmail(String email) throws Exception {
        String token = lastTokenSentTo(email);
        mvc.perform(post("/auth/verify-email")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + token + "\"}"))
                .andExpect(status().isOk());
    }

    protected MockHttpSession login(String email, String password) throws Exception {
        MvcResult result = mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("email", email)
                        .param("password", password))
                .andExpect(status().isOk())
                .andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    /** Registers, verifies and logs in a brand-new user; returns the authenticated session. */
    protected MockHttpSession newVerifiedUser(String email) throws Exception {
        register(email, "Passw0rd!");
        verifyEmail(email);
        return login(email, "Passw0rd!");
    }
}
