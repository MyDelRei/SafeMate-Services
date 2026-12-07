package com.aub.smd.auth.domain;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A security event ({@code bo_auth_event}): logins, failures, logouts, expiries, lockouts. */
@Entity
@Table(name = "bo_auth_event")
public class BoAuthEvent {

    public enum Type {
        LOGIN_SUCCESS,
        LOGIN_FAILURE,
        LOGOUT,
        SESSION_EXPIRED,
        ACCOUNT_LOCKED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, length = 30)
    private Type type;

    @Column(name = "user_id")
    private Long userId;

    @Column(name = "username", length = 100)
    private String username;

    @Column(name = "session_id")
    private UUID sessionId;

    @Column(name = "ip_address", length = 45)
    private String ipAddress;

    @Column(name = "user_agent", length = 512)
    private String userAgent;

    @Column(name = "detail", length = 50)
    private String detail;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected BoAuthEvent() {
        // JPA
    }

    public static BoAuthEvent of(Type type, Long userId, String username, UUID sessionId, ClientInfo client,
                          String detail, Instant now) {
        BoAuthEvent e = new BoAuthEvent();
        e.type = type;
        e.userId = userId;
        e.username = ClientInfo.cut(username, 100);
        e.sessionId = sessionId;
        e.ipAddress = client == null ? null : client.ip();
        e.userAgent = client == null ? null : client.userAgent();
        e.detail = ClientInfo.cut(detail, 50);
        e.createdAt = now;
        return e;
    }

    public Type getType() {
        return type;
    }

    public Long getUserId() {
        return userId;
    }

    public String getUsername() {
        return username;
    }

    public UUID getSessionId() {
        return sessionId;
    }

    public String getDetail() {
        return detail;
    }
}
