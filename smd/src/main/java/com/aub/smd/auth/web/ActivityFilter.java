package com.aub.smd.auth.web;

import java.io.IOException;
import java.util.UUID;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import com.aub.smd.auth.service.AuthSession;
import com.aub.smd.auth.service.BoAuthService;

/**
 * Runs after authorization for requests inside a login session:
 * 1. touches {@code bo_session.last_seen_at}; if the session was ended in the DB (revoked/expired), logs out;
 * 2. records one {@code bo_activity} row (method, path, status, duration). Never query strings or bodies.
 * <p>
 * Not a Spring bean on purpose: it is added to the security chain only (and so stays out of MVC test slices).
 */
public final class ActivityFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(ActivityFilter.class);

    private final BoAuthService auth;

    public ActivityFilter(BoAuthService auth) {
        this.auth = auth;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        HttpSession session = request.getSession(false);
        UUID sessionId = session == null ? null : (UUID) session.getAttribute(AuthSession.SESSION_ID);
        Long userId = session == null ? null : (Long) session.getAttribute(AuthSession.USER_ID);
        if (sessionId == null || userId == null) {
            chain.doFilter(request, response);
            return;
        }
        if (!auth.touch(sessionId)) {
            log.info("Back office session no longer open, forcing login sessionId={}", sessionId);
            session.invalidate();
            SecurityContextHolder.clearContext();
            response.sendRedirect(request.getContextPath() + "/login?expired");
            return;
        }

        long start = System.nanoTime();
        int status = HttpServletResponse.SC_INTERNAL_SERVER_ERROR;
        try {
            chain.doFilter(request, response);
            status = response.getStatus();
        } finally {
            long ms = (System.nanoTime() - start) / 1_000_000;
            try {
                auth.recordActivity(sessionId, userId, request.getMethod(), request.getRequestURI(), status, ms);
            } catch (RuntimeException e) {
                // Tracking must never break the page.
                log.warn("Could not record activity sessionId={} error={}", sessionId, e.getClass().getSimpleName());
            }
        }
    }
}
