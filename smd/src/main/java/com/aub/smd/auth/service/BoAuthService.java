package com.aub.smd.auth.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.aub.smd.auth.config.AuthProperties;
import com.aub.smd.auth.domain.BoActivity;
import com.aub.smd.auth.domain.BoActivityRepository;
import com.aub.smd.auth.domain.BoAuthEvent;
import com.aub.smd.auth.domain.BoAuthEventRepository;
import com.aub.smd.auth.domain.BoSession;
import com.aub.smd.auth.domain.BoSessionRepository;
import com.aub.smd.auth.domain.BoUser;
import com.aub.smd.auth.domain.BoUserRepository;
import com.aub.smd.auth.domain.ClientInfo;

/**
 * Login bookkeeping: sessions, activity and security events.
 * Logs ids, counts and codes only, never passwords or session cookies.
 */
@Service
public class BoAuthService {

    private static final Logger log = LoggerFactory.getLogger(BoAuthService.class);

    /** Moves open sessions that passed the idle timeout to EXPIRED and writes one event each, atomically. */
    private static final String EXPIRE_SQL = """
            WITH expired AS (
                UPDATE bo_session
                   SET ended_at = last_seen_at + (? * interval '1 second'), end_reason = 'EXPIRED'
                 WHERE ended_at IS NULL AND last_seen_at < ?
             RETURNING id, user_id, ip_address, user_agent, ended_at
            )
            INSERT INTO bo_auth_event (event_type, user_id, session_id, ip_address, user_agent, created_at)
            SELECT 'SESSION_EXPIRED', user_id, id, ip_address, user_agent, ended_at FROM expired
            """;

    private final BoUserRepository users;
    private final BoSessionRepository sessions;
    private final BoActivityRepository activities;
    private final BoAuthEventRepository events;
    private final AuthProperties properties;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public BoAuthService(BoUserRepository users, BoSessionRepository sessions, BoActivityRepository activities,
                         BoAuthEventRepository events, AuthProperties properties, JdbcTemplate jdbc, Clock clock) {
        this.users = users;
        this.sessions = sessions;
        this.activities = activities;
        this.events = events;
        this.properties = properties;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public record LoginResult(Long userId, UUID sessionId) {
    }

    @Transactional
    public LoginResult loginSucceeded(String username, ClientInfo client) {
        Instant now = clock.instant();
        BoUser user = users.findByUsernameIgnoreCase(username).orElseThrow();
        user.loginSucceeded(now);
        BoSession session = sessions.save(BoSession.start(user.getId(), client, now));
        events.save(BoAuthEvent.of(BoAuthEvent.Type.LOGIN_SUCCESS, user.getId(), user.getUsername(),
                session.getId(), client, null, now));
        log.info("Back office login userId={} sessionId={} ip={}", user.getId(), session.getId(), client.ip());
        return new LoginResult(user.getId(), session.getId());
    }

    /**
     * @param typedUsername what was typed in the form (may not exist)
     * @param reason        BAD_CREDENTIALS, LOCKED, DISABLED, ...
     */
    @Transactional
    public void loginFailed(String typedUsername, String reason, ClientInfo client) {
        Instant now = clock.instant();
        Optional<BoUser> user = typedUsername == null || typedUsername.isBlank()
                ? Optional.empty() : users.findByUsernameIgnoreCase(typedUsername.strip());
        Long userId = user.map(BoUser::getId).orElse(null);
        events.save(BoAuthEvent.of(BoAuthEvent.Type.LOGIN_FAILURE, userId, typedUsername, null, client, reason, now));
        log.info("Back office login failed userId={} reason={} ip={}", userId, reason, client.ip());

        if (user.isPresent() && "BAD_CREDENTIALS".equals(reason)) {
            BoUser u = user.get();
            if (u.loginFailed(now, properties.maxFailedLogins(), properties.lockDuration())) {
                events.save(BoAuthEvent.of(BoAuthEvent.Type.ACCOUNT_LOCKED, u.getId(), u.getUsername(), null,
                        client, "UNTIL " + u.getLockedUntil(), now));
                log.warn("Back office account locked userId={} until={}", u.getId(), u.getLockedUntil());
            }
        }
    }

    @Transactional
    public void loggedOut(UUID sessionId, Long userId, ClientInfo client) {
        Instant now = clock.instant();
        sessions.findById(sessionId).filter(BoSession::isOpen)
                .ifPresent(s -> s.end(BoSession.EndReason.LOGOUT, now));
        String username = users.findById(userId).map(BoUser::getUsername).orElse(null);
        events.save(BoAuthEvent.of(BoAuthEvent.Type.LOGOUT, userId, username, sessionId, client, null, now));
        log.info("Back office logout userId={} sessionId={}", userId, sessionId);
    }

    /** Marks the session as seen now. @return false if it has already ended (expired / revoked / logged out). */
    @Transactional
    public boolean touch(UUID sessionId) {
        return sessions.touch(sessionId, clock.instant()) == 1;
    }

    @Transactional
    public void recordActivity(UUID sessionId, Long userId, String method, String path, int status, long durationMs) {
        activities.save(BoActivity.of(sessionId, userId, method, path, status, durationMs, clock.instant()));
    }

    /** @return number of sessions moved to EXPIRED */
    @Transactional
    public int expireStale(Duration idleTimeout) {
        OffsetDateTime cutoff = OffsetDateTime.ofInstant(clock.instant().minus(idleTimeout), ZoneOffset.UTC);
        int expired = jdbc.update(EXPIRE_SQL, idleTimeout.toSeconds(), cutoff);
        if (expired > 0) {
            log.info("Back office sessions expired count={}", expired);
        }
        return expired;
    }
}
