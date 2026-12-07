package com.aub.smd.auth.config;

import java.time.Duration;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * {@code smd.security.*}. The idle timeout itself is {@code spring.session.timeout}.
 *
 * @param maxFailedLogins wrong passwords in a row before the account is locked
 * @param lockDuration    how long a locked account stays locked
 * @param bootstrapAdmin  first ADMIN created at startup if missing (from SMD_ADMIN_USERNAME / SMD_ADMIN_PASSWORD)
 */
@Validated
@ConfigurationProperties("smd.security")
public record AuthProperties(@Min(1) int maxFailedLogins, @NotNull Duration lockDuration, BootstrapAdmin bootstrapAdmin) {

    public record BootstrapAdmin(String username, String password) {
    }
}
