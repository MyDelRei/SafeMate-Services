package com.aub.smd.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.servlet.http.Cookie;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import com.aub.smd.auth.domain.BoActivity;
import com.aub.smd.auth.domain.BoActivityRepository;
import com.aub.smd.auth.domain.BoAuthEvent;
import com.aub.smd.auth.domain.BoAuthEventRepository;
import com.aub.smd.auth.domain.BoRole;
import com.aub.smd.auth.domain.BoUser;
import com.aub.smd.auth.domain.BoUserRepository;
import com.aub.smd.auth.service.BoAuthService;

/**
 * Full security chain against the real sma-dev DB (like OcrUploadRepositoryTest).
 * Uses its own throwaway user; everything it creates is deleted afterwards.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AuthFlowTest {

    private static final String USER = "it-admin-" + UUID.randomUUID().toString().substring(0, 8);
    private static final String PASSWORD = "Test-Pass-123";

    @Autowired MockMvc mvc;
    @Autowired BoUserRepository users;
    @Autowired BoAuthEventRepository events;
    @Autowired BoActivityRepository activities;
    @Autowired BoAuthService auth;
    @Autowired PasswordEncoder encoder;
    @Autowired JdbcTemplate jdbc;

    private Long userId;

    @BeforeEach
    void createUser() {
        userId = users.save(BoUser.create(USER, encoder.encode(PASSWORD), USER, BoRole.ADMIN, Instant.now())).getId();
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM bo_auth_event WHERE user_id = ? OR username = ?", userId, USER);
        jdbc.update("DELETE FROM bo_activity WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM bo_session WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM spring_session WHERE principal_name = ?", USER);
        jdbc.update("DELETE FROM bo_user WHERE id = ?", userId);
    }

    /** Logs in and returns the Spring Session cookie (the session itself is in the spring_session table). */
    private Cookie login(String username) throws Exception {
        var response = mvc.perform(post("/login").with(csrf()).param("username", username).param("password", PASSWORD))
                .andExpect(redirectedUrl("/dashboard")).andReturn().getResponse();
        assertThat(response.getHeaders("Set-Cookie")).anySatisfy(h -> assertThat(h)
                .startsWith("SESSION=").contains("HttpOnly").contains("SameSite=Lax"));
        Cookie cookie = response.getCookie("SESSION");
        assertThat(cookie).isNotNull();
        return cookie;
    }

    private UUID openSessionId() {
        return jdbc.queryForObject("SELECT id FROM bo_session WHERE user_id = ? AND ended_at IS NULL", UUID.class, userId);
    }

    @Test
    void pagesNeedLogin() throws Exception {
        mvc.perform(get("/ml/ocr")).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));
        mvc.perform(get("/ml/ocr/1/image")).andExpect(status().is3xxRedirection());
    }

    @Test
    void loginPageIsPublic() throws Exception {
        mvc.perform(get("/login")).andExpect(status().isOk()).andExpect(view().name("auth/login"))
                .andExpect(content().string(Matchers.containsString("name=\"_csrf\"")));
    }

    /** No/stale CSRF token (e.g. login form left open past the timeout): not logged in, asked to sign in again. */
    @Test
    void loginWithoutCsrfIsRejected() throws Exception {
        mvc.perform(post("/login").param("username", USER).param("password", PASSWORD))
                .andExpect(redirectedUrl("/login?expired"));
        assertThat(events.findByUsernameOrderByIdAsc(USER)).isEmpty();
    }

    @Test
    void passwordIsStoredAsBcryptHash() {
        String hash = users.findById(userId).orElseThrow().getPasswordHash();
        assertThat(hash).startsWith("{bcrypt}$2").doesNotContain(PASSWORD);
    }

    @Test
    void loginTracksSessionActivityAndLogout() throws Exception {
        Cookie session = login(USER.toUpperCase()); // usernames are case-insensitive
        UUID boSessionId = openSessionId();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM spring_session WHERE principal_name = ?",
                Integer.class, USER)).as("session stored in DB").isEqualTo(1);

        mvc.perform(get("/dashboard").cookie(session)).andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString(USER)))
                .andExpect(content().string(Matchers.containsString("Sign out")));

        assertThat(activities.findBySessionIdOrderByIdAsc(boSessionId))
                .extracting(BoActivity::getMethod, BoActivity::getPath, BoActivity::getStatusCode)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("GET", "/dashboard", 200));
        assertThat(users.findById(userId).orElseThrow().getLastLoginAt()).isNotNull();

        mvc.perform(post("/logout").with(csrf()).cookie(session)).andExpect(redirectedUrl("/login?logout"));

        assertThat(jdbc.queryForObject("SELECT end_reason FROM bo_session WHERE id = ?", String.class, boSessionId))
                .isEqualTo("LOGOUT");
        assertThat(events.findByUsernameOrderByIdAsc(USER)).extracting(BoAuthEvent::getType)
                .containsExactly(BoAuthEvent.Type.LOGIN_SUCCESS, BoAuthEvent.Type.LOGOUT);
    }

    @Test
    void wrongPasswordIsRecordedAndLocksAfterLimit() throws Exception {
        for (int i = 0; i < 5; i++) {
            mvc.perform(post("/login").with(csrf()).param("username", USER).param("password", "wrong"))
                    .andExpect(redirectedUrl("/login?error"));
        }
        BoUser locked = users.findById(userId).orElseThrow();
        assertThat(locked.isLocked(Instant.now())).isTrue();

        // Right password while locked: still refused, same generic message.
        mvc.perform(post("/login").with(csrf()).param("username", USER).param("password", PASSWORD))
                .andExpect(redirectedUrl("/login?error"));

        List<BoAuthEvent> all = events.findByUsernameOrderByIdAsc(USER);
        assertThat(all).extracting(BoAuthEvent::getType).containsExactly(
                BoAuthEvent.Type.LOGIN_FAILURE, BoAuthEvent.Type.LOGIN_FAILURE, BoAuthEvent.Type.LOGIN_FAILURE,
                BoAuthEvent.Type.LOGIN_FAILURE, BoAuthEvent.Type.LOGIN_FAILURE, BoAuthEvent.Type.ACCOUNT_LOCKED,
                BoAuthEvent.Type.LOGIN_FAILURE);
        assertThat(all.getLast().getDetail()).isEqualTo("LOCKED");
    }

    @Test
    void sessionEndedInDbForcesNewLogin() throws Exception {
        Cookie session = login(USER);
        UUID boSessionId = openSessionId();
        jdbc.update("UPDATE bo_session SET last_seen_at = now() - interval '10 minutes' WHERE id = ?", boSessionId);

        assertThat(auth.expireStale(Duration.ofMinutes(5))).isGreaterThanOrEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT end_reason FROM bo_session WHERE id = ?", String.class, boSessionId))
                .isEqualTo("EXPIRED");

        mvc.perform(get("/dashboard").cookie(session)).andExpect(redirectedUrl("/login?expired"));
        assertThat(events.findByUsernameOrderByIdAsc(USER)).extracting(BoAuthEvent::getType)
                .containsExactly(BoAuthEvent.Type.LOGIN_SUCCESS);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bo_auth_event WHERE session_id = ? AND event_type = 'SESSION_EXPIRED'",
                Integer.class, boSessionId)).isEqualTo(1);
    }
}
