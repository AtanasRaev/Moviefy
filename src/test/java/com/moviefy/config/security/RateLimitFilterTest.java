package com.moviefy.config.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("RateLimitFilter – ограничаване на заявките (Bucket4j)")
class RateLimitFilterTest {

    private RateLimitFilter filter;

    @BeforeEach
    void setUp() {
        RateLimitProperties props = new RateLimitProperties();
        props.getGeneral().setAnonIp(5);
        props.getGeneral().setAuthUser(100);
        props.getAuth().getLogin().setPerIp(3);
        props.getAuth().getLogin().setPerEmail(2);
        props.getAuth().getRegister().setPerIp(10);
        props.getAuth().getRegister().setPerEmail(10);
        props.getAuth().getPasswordReset().setPerIp(10);
        props.getAuth().getPasswordReset().setPerEmail(10);
        filter = new RateLimitFilter(new ObjectMapper().findAndRegisterModules(), props);
    }

    private MockHttpServletResponse send(String method, String path, String ip, String jsonBody) throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest(method, path);
        req.setRemoteAddr(ip);
        if (jsonBody != null) {
            req.setContentType("application/json");
            req.setContent(jsonBody.getBytes(StandardCharsets.UTF_8));
        }
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, new MockFilterChain());
        return res;
    }

    @Test
    void anonymousClientIsLimitedPerIp() throws Exception {
        for (int i = 0; i < 5; i++) {
            assertThat(send("GET", "/movies/trending", "10.0.0.1", null).getStatus()).isEqualTo(200);
        }
        MockHttpServletResponse blocked = send("GET", "/movies/trending", "10.0.0.1", null);

        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(blocked.getContentAsString()).contains("Too many requests");
    }

    @Test
    void differentIpsHaveIndependentBuckets() throws Exception {
        for (int i = 0; i < 5; i++) {
            send("GET", "/ping", "10.0.0.1", null);
        }
        assertThat(send("GET", "/ping", "10.0.0.1", null).getStatus()).isEqualTo(429);
        assertThat(send("GET", "/ping", "10.0.0.2", null).getStatus()).isEqualTo(200);
    }

    @Test
    void corsPreflightIsNeverLimited() throws Exception {
        for (int i = 0; i < 20; i++) {
            assertThat(send("OPTIONS", "/auth/login", "10.0.0.3", null).getStatus()).isEqualTo(200);
        }
    }

    @Test
    void loginIsLimitedPerEmailEvenFromDifferentIps() throws Exception {
        String body = "{\"email\":\"Victim@Example.com\"}";
        assertThat(send("POST", "/auth/login", "1.1.1.1", body).getStatus()).isEqualTo(200);
        assertThat(send("POST", "/auth/login", "2.2.2.2", body).getStatus()).isEqualTo(200);

        // third attempt for the same (normalised) e-mail from a fresh IP is blocked
        MockHttpServletResponse blocked = send("POST", "/auth/login", "3.3.3.3", "{\"email\":\" victim@example.com \"}");
        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(blocked.getContentAsString()).contains("Too many attempts");
    }

    @Test
    void loginIsLimitedPerIpAcrossEmails() throws Exception {
        for (int i = 0; i < 3; i++) {
            assertThat(send("POST", "/auth/login", "4.4.4.4", "{\"email\":\"u" + i + "@x.com\"}").getStatus())
                    .isEqualTo(200);
        }
        assertThat(send("POST", "/auth/login", "4.4.4.4", "{\"email\":\"other@x.com\"}").getStatus())
                .isEqualTo(429);
    }

    @Test
    void requestBodyIsStillReadableDownstreamAfterInspection() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/auth/register");
        req.setRemoteAddr("5.5.5.5");
        req.setContent("{\"email\":\"a@b.c\"}".getBytes(StandardCharsets.UTF_8));
        StringBuilder seenByController = new StringBuilder();

        filter.doFilter(req, new MockHttpServletResponse(),
                (request, response) -> seenByController.append(new String(request.getInputStream().readAllBytes())));

        assertThat(seenByController).hasToString("{\"email\":\"a@b.c\"}");
    }

    @Test
    void forwardedForHeaderIsUsedAsClientIp() throws Exception {
        for (int i = 0; i < 5; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("GET", "/ping");
            req.addHeader("X-Forwarded-For", "9.9.9.9, 10.0.0.1");
            filter.doFilter(req, new MockHttpServletResponse(), new MockFilterChain());
        }
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/ping");
        req.addHeader("X-Forwarded-For", "9.9.9.9");
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, new MockFilterChain());

        assertThat(res.getStatus()).isEqualTo(429);
    }
}
