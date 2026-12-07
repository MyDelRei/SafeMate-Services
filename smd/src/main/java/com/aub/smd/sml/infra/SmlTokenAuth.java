package com.aub.smd.sml.infra;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;

import tools.jackson.databind.JsonNode;

import com.aub.smd.rest.api.RestAuth;
import com.aub.smd.rest.api.RestAuthException;
import com.aub.smd.rest.api.RestConnector;
import com.aub.smd.rest.api.RestRequest;
import com.aub.smd.rest.api.RestResponse;
import com.aub.smd.sml.config.SmlProperties;

/**
 * SML token flow (CLAUDE.md §16):
 * <ol>
 *   <li>First call: {@code POST /api/v1/auth/token} with the service account → {@code accessToken}.</li>
 *   <li>Every call: {@code Authorization: Bearer <token>}. The token is kept in memory only.</li>
 *   <li>SML ends a token after {@code idleTimeoutSeconds} (300 s) without requests: if SMD has not used it for
 *       (idle timeout − {@code refreshBeforeIdle}), it logs in again <b>before</b> sending (no wasted upload).</li>
 *   <li>HTTP 401 anyway (TOKEN_EXPIRED, UNAUTHORIZED, SML restarted): log in again, the connector retries once.</li>
 *   <li>Shutdown: {@code POST /api/v1/auth/logout} (best effort).</li>
 * </ol>
 * Thread-safe: one login at a time; threads that waited reuse the new token.
 * Never logs the password or the token.
 */
public class SmlTokenAuth implements RestAuth, AutoCloseable {

    static final String TOKEN_PATH = "/api/v1/auth/token";
    static final String LOGOUT_PATH = "/api/v1/auth/logout";
    static final Duration DEFAULT_IDLE_TIMEOUT = Duration.ofMinutes(5);

    private static final Logger log = LoggerFactory.getLogger(SmlTokenAuth.class);

    /** In-memory token. {@code lastUsed} = when SMD last sent it (SML's idle timer restarts then). */
    private record Token(String value, Duration idleTimeout, Instant lastUsed) {

        Token usedAt(Instant now) {
            return new Token(value, idleTimeout, now);
        }
    }

    /** Login body. toString hides the password. */
    record LoginBody(String username, String password) {

        @Override
        public String toString() {
            return "LoginBody[username=" + username + ", password=***]";
        }
    }

    private final RestConnector connector;
    private final SmlProperties.Auth settings;
    private final Clock clock;
    private Token token; // guarded by this

    public SmlTokenAuth(RestConnector connector, SmlProperties.Auth settings, Clock clock) {
        this.connector = connector;
        this.settings = settings;
        this.clock = clock;
    }

    @Override
    public void apply(HttpHeaders headers) {
        headers.setBearerAuth(validToken());
    }

    @Override
    public synchronized boolean renewAfterUnauthorized(HttpHeaders sentHeaders, RestResponse unauthorized) {
        JsonNode body = unauthorized.bodyAsJson();
        String code = body == null ? null : body.path("response_code").asString(null);
        String sent = bearer(sentHeaders);
        if (token != null && token.value().equals(sent)) {
            log.info("SML token rejected (code={}), logging in again", code);
            token = null; // another thread may already have renewed it: then just retry with the new one
        }
        return true;
    }

    /** Current token, logging in first if there is none or it is about to hit SML's idle timeout. */
    synchronized String validToken() {
        Instant now = clock.instant();
        if (token == null || idleLimitReached(token, now)) {
            if (token != null) {
                log.info("SML token idle for {} s, logging in again before the request",
                        Duration.between(token.lastUsed(), now).toSeconds());
            }
            token = login(now);
        }
        token = token.usedAt(now);
        return token.value();
    }

    private boolean idleLimitReached(Token t, Instant now) {
        Duration usable = t.idleTimeout().minus(settings.refreshBeforeIdle());
        return !now.isBefore(t.lastUsed().plus(usable.isNegative() ? Duration.ZERO : usable));
    }

    private Token login(Instant now) {
        if (!settings.configured()) {
            throw new RestAuthException("SML credentials are not configured (SML_USERNAME / SML_PASSWORD).", null);
        }
        RestResponse response = connector.exec(RestRequest.post(TOKEN_PATH)
                .name("sml.auth.token")
                .jsonBody(new LoginBody(settings.username(), settings.password()))
                .build());
        JsonNode body = response.bodyAsJson();
        JsonNode data = body == null ? null : body.path("data");
        String value = data == null ? null : data.path("accessToken").asString(null);
        if (!response.is2xx() || body.path("status").asInt(-1) != 0 || value == null || value.isBlank()) {
            String code = body == null ? null : body.path("response_code").asString(null);
            log.warn("SML login failed httpStatus={} code={}", response.status(), code);
            throw new RestAuthException("SML login failed (HTTP " + response.status() + ", " + code + ")", response);
        }
        long idleSeconds = data.path("idleTimeoutSeconds").asLong(0);
        Duration idle = idleSeconds > 0 ? Duration.ofSeconds(idleSeconds) : DEFAULT_IDLE_TIMEOUT;
        log.info("SML login ok refId={} idleTimeoutSeconds={}", body.path("ref_id").asString(""), idle.toSeconds());
        return new Token(value, idle, now);
    }

    /** Ends the token on SML (best effort, e.g. at shutdown). */
    @Override
    public void close() {
        String value;
        synchronized (this) {
            value = token == null ? null : token.value();
            token = null;
        }
        if (value == null) {
            return;
        }
        try {
            RestResponse r = connector.exec(RestRequest.post(LOGOUT_PATH).name("sml.auth.logout").build(),
                    RestAuth.bearer(value));
            log.info("SML logout httpStatus={}", r.status());
        } catch (RuntimeException e) {
            log.info("SML logout skipped ({})", e.getClass().getSimpleName());
        }
    }

    private static String bearer(HttpHeaders headers) {
        String h = headers.getFirst(HttpHeaders.AUTHORIZATION);
        return h != null && h.startsWith("Bearer ") ? h.substring(7) : null;
    }
}
