package com.moviefy.it;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("Интеграция: регистрация → потвърждение → вход → смяна на парола")
class AuthFlowIT extends AbstractIntegrationTest {

    @Test
    @DisplayName("пълен жизнен цикъл на акаунта")
    void fullAccountLifecycle() throws Exception {
        String email = "flow@test.local";
        register(email, "Passw0rd!");

        // the password is stored as a BCrypt hash, never in plain text
        String hash = jdbc.queryForObject("SELECT password_hash FROM users WHERE email = ?", String.class, email);
        assertThat(hash).startsWith("$2").doesNotContain("Passw0rd!");

        // login is refused until the e-mail is verified
        mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("email", email).param("password", "Passw0rd!"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Please verify your email before logging in."));

        verifyEmail(email);
        MockHttpSession session = login(email, "Passw0rd!");

        mvc.perform(get("/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.email").value(email))
                .andExpect(jsonPath("$.data.roles[0]").value("USER"));

        // logout invalidates the session
        mvc.perform(post("/auth/logout").session(session)).andExpect(status().isOk());
        mvc.perform(get("/users/me").session(session)).andExpect(status().isUnauthorized());
    }

    @Test
    void verificationTokenCanBeUsedOnlyOnce() throws Exception {
        String email = "once@test.local";
        register(email, "Passw0rd!");
        String token = lastTokenSentTo(email);
        String body = "{\"token\":\"" + token + "\"}";

        mvc.perform(post("/auth/verify-email").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
        mvc.perform(post("/auth/verify-email").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid token."));
    }

    @Test
    void duplicateRegistrationIsConflict() throws Exception {
        register("dup@test.local", "Passw0rd!");

        mvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"DUP@test.local\",\"password\":\"Passw0rd!\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void invalidRegistrationIsBadRequest() throws Exception {
        mvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"not-an-email\",\"password\":\"Passw0rd!\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.startsWith("email:")));

        mvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"short@test.local\",\"password\":\"1234\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void malformedJsonIsBadRequestNotServerError() throws Exception {
        mvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void wrongPasswordIsUnauthorized() throws Exception {
        newVerifiedUser("wrongpw@test.local");

        mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("email", "wrongpw@test.local").param("password", "nope12345"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid email or password."));
    }

    @Test
    void loginIsCaseInsensitiveOnEmail() throws Exception {
        newVerifiedUser("casey@test.local");
        login("Casey@Test.Local", "Passw0rd!");
    }

    @Test
    void adminEmailGetsAdminRole() throws Exception {
        MockHttpSession admin = newVerifiedUser("admin@test.local");

        mvc.perform(get("/auth/me").session(admin))
                .andExpect(jsonPath("$.data.roles", org.hamcrest.Matchers.containsInAnyOrder("USER", "ADMIN")));
    }

    @Test
    @DisplayName("забравена парола: заявка → имейл → нова парола → вход")
    void passwordResetFlow() throws Exception {
        String email = "reset@test.local";
        newVerifiedUser(email);

        mvc.perform(post("/auth/password-reset/request").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\"}"))
                .andExpect(status().isOk());
        String token = lastTokenSentTo(email);

        mvc.perform(post("/auth/password-reset/token-check").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + token + "\"}"))
                .andExpect(status().isOk());

        mvc.perform(post("/auth/password-reset/confirm").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + token + "\",\"password\":\"N3wPassword!\"}"))
                .andExpect(status().isOk());

        login(email, "N3wPassword!");
        mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("email", email).param("password", "Passw0rd!"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void passwordResetForUnknownEmailDoesNotRevealAccountExistence() throws Exception {
        mvc.perform(post("/auth/password-reset/request").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"nobody@test.local\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value(
                        "If an account with that email exists, a password reset email has been sent."));
    }
}
