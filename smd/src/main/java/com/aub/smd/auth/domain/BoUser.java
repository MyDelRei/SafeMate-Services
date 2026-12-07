package com.aub.smd.auth.domain;

import java.time.Duration;
import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A back office staff account ({@code bo_user}, Flyway V2). Not an app end user. */
@Entity
@Table(name = "bo_user")
public class BoUser {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "username", nullable = false, length = 50)
    private String username;

    /** One-way hash with algorithm prefix ({bcrypt}...). Never the password. */
    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;

    @Column(name = "display_name", nullable = false, length = 100)
    private String displayName;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 20)
    private BoRole role;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private BoUserStatus status;

    @Column(name = "failed_login_count", nullable = false)
    private int failedLoginCount;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "last_login_at")
    private Instant lastLoginAt;

    @Column(name = "password_changed_at", nullable = false)
    private Instant passwordChangedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected BoUser() {
        // JPA
    }

    public static BoUser create(String username, String passwordHash, String displayName, BoRole role, Instant now) {
        BoUser u = new BoUser();
        u.username = username;
        u.passwordHash = passwordHash;
        u.displayName = displayName;
        u.role = role;
        u.status = BoUserStatus.ACTIVE;
        u.passwordChangedAt = now;
        u.createdAt = now;
        u.updatedAt = now;
        return u;
    }

    public boolean isLocked(Instant now) {
        return lockedUntil != null && lockedUntil.isAfter(now);
    }

    public void loginSucceeded(Instant now) {
        failedLoginCount = 0;
        lockedUntil = null;
        lastLoginAt = now;
        updatedAt = now;
    }

    /**
     * Counts a wrong password. Locks the account when the limit is reached.
     *
     * @return true if this attempt locked the account
     */
    public boolean loginFailed(Instant now, int maxFailed, Duration lockDuration) {
        failedLoginCount++;
        updatedAt = now;
        if (failedLoginCount >= maxFailed) {
            lockedUntil = now.plus(lockDuration);
            failedLoginCount = 0; // a fresh count after the lock ends
            return true;
        }
        return false;
    }

    public Long getId() {
        return id;
    }

    public String getUsername() {
        return username;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public String getDisplayName() {
        return displayName;
    }

    public BoRole getRole() {
        return role;
    }

    public BoUserStatus getStatus() {
        return status;
    }

    public int getFailedLoginCount() {
        return failedLoginCount;
    }

    public Instant getLockedUntil() {
        return lockedUntil;
    }

    public Instant getLastLoginAt() {
        return lastLoginAt;
    }
}
