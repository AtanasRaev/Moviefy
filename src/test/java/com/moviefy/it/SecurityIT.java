package com.moviefy.it;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@DisplayName("Интеграция: Spring Security – достъп, CSRF, CORS, сесии")
class SecurityIT extends AbstractIntegrationTest {

    @Test
    void catalogueIsPublic() throws Exception {
        mvc.perform(get("/ping")).andExpect(status().isOk()).andExpect(content().string("pong"));
        mvc.perform(get("/movies/trending")).andExpect(status().isOk());
    }

    @Test
    void profileRequiresAuthentication() throws Exception {
        mvc.perform(get("/users/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Unauthorized"));
    }

    @Test
    void adminEndpointIsForbiddenForRegularUser() throws Exception {
        MockHttpSession user = newVerifiedUser("plain@test.local");

        mvc.perform(post("/admin/movies/550/refresh").with(xsrf(user)))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminEndpointRequiresLogin() throws Exception {
        mvc.perform(post("/admin/movies/550/refresh").with(xsrf()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void stateChangingRequestWithoutCsrfTokenIsRejected() throws Exception {
        MockHttpSession user = newVerifiedUser("nocsrf@test.local");

        mvc.perform(post("/users/favorites/movies/1").session(user))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("CSRF токенът идва в хедър X-XSRF-TOKEN и се приема обратно (както във фронтенда)")
    void csrfTokenRoundTripLikeTheFrontend() throws Exception {
        MockHttpSession user = newVerifiedUser("csrf@test.local");

        MvcResult me = mvc.perform(get("/auth/me").session(user)).andExpect(status().isOk()).andReturn();
        String token = me.getResponse().getHeader("X-XSRF-TOKEN");
        assertThat(token).isNotBlank();

        mvc.perform(post("/users/favorites/movies/1").session(user).header("X-XSRF-TOKEN", token))
                .andExpect(status().isOk());
        mvc.perform(post("/users/favorites/movies/2").session(user).header("X-XSRF-TOKEN", "forged"))
                .andExpect(status().isForbidden());
    }

    @Test
    void corsAllowsConfiguredFrontendWithCredentials() throws Exception {
        mvc.perform(options("/users/me")
                        .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5173"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"));
    }

    @Test
    void corsRejectsUnknownOrigin() throws Exception {
        mvc.perform(options("/users/me")
                        .header(HttpHeaders.ORIGIN, "https://evil.example")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }
}
