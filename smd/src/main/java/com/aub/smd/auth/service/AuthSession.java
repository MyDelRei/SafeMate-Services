package com.aub.smd.auth.service;

/**
 * Attributes SMD keeps in the HTTP session (stored by Spring Session JDBC).
 * Only JDK types (UUID, Long), so stored sessions survive code changes and restarts.
 */
public final class AuthSession {

    /** {@code bo_session.id} of this login. */
    public static final String SESSION_ID = "smd.bo.sessionId";
    /** {@code bo_user.id}. */
    public static final String USER_ID = "smd.bo.userId";

    private AuthSession() {
    }
}
