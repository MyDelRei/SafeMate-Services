package com.aub.smd.auth.domain;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One request inside a login session ({@code bo_activity}). Path only, never query or body. */
@Entity
@Table(name = "bo_activity")
public class BoActivity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "session_id", nullable = false)
    private UUID sessionId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "method", nullable = false, length = 10)
    private String method;

    @Column(name = "path", nullable = false, length = 255)
    private String path;

    @Column(name = "status_code", nullable = false)
    private int statusCode;

    @Column(name = "duration_ms", nullable = false)
    private int durationMs;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected BoActivity() {
        // JPA
    }

    public static BoActivity of(UUID sessionId, Long userId, String method, String path, int statusCode,
                         long durationMs, Instant now) {
        BoActivity a = new BoActivity();
        a.sessionId = sessionId;
        a.userId = userId;
        a.method = ClientInfo.cut(method, 10);
        a.path = ClientInfo.cut(path, 255);
        a.statusCode = statusCode;
        a.durationMs = (int) Math.min(durationMs, Integer.MAX_VALUE);
        a.createdAt = now;
        return a;
    }

    public UUID getSessionId() {
        return sessionId;
    }

    public String getMethod() {
        return method;
    }

    public String getPath() {
        return path;
    }

    public int getStatusCode() {
        return statusCode;
    }
}
