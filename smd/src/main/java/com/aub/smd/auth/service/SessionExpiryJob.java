package com.aub.smd.auth.service;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Spring Session JDBC deletes idle sessions but publishes no event, so the history in bo_session
 * would stay "open". Every minute, close the rows idle longer than the timeout as EXPIRED.
 */
@Component
class SessionExpiryJob {

    private final BoAuthService auth;
    private final Duration idleTimeout;

    SessionExpiryJob(BoAuthService auth, @Value("${spring.session.timeout}") Duration idleTimeout) {
        this.auth = auth;
        this.idleTimeout = idleTimeout;
    }

    @Scheduled(initialDelay = 30_000, fixedDelay = 60_000)
    void expireIdleSessions() {
        auth.expireStale(idleTimeout);
    }
}
