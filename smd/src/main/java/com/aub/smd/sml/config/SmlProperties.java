package com.aub.smd.sml.config;

import java.net.URI;
import java.time.Duration;

import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import com.aub.smd.rest.api.RestConnectorSettings;

/**
 * {@code sml.*} settings (CLAUDE.md §6, §10).
 *
 * @param baseUrl        e.g. http://localhost:8000
 * @param connectTimeout 5 s
 * @param readTimeout    60 s (OCR on CPU can be slow)
 * @param auth           SML service account (token login, CLAUDE.md §16)
 */
@Validated
@ConfigurationProperties("sml")
public record SmlProperties(@NotNull URI baseUrl, @NotNull Duration connectTimeout, @NotNull Duration readTimeout,
                            @DefaultValue Auth auth) {

    /** Connector for SML: connect 5 s, read 60 s (CLAUDE.md §6). */
    public RestConnectorSettings connectorSettings() {
        return RestConnectorSettings.of("sml", baseUrl, connectTimeout, readTimeout);
    }

    /**
     * @param username          SML_USERNAME (e.g. svc-account@example.test)
     * @param password          SML_PASSWORD; only ever sent in the login body, never logged
     * @param refreshBeforeIdle log in again this long before SML's idle timeout would end the token
     */
    public record Auth(String username, String password, @DefaultValue("15s") Duration refreshBeforeIdle) {

        public boolean configured() {
            return username != null && !username.isBlank() && password != null && !password.isEmpty();
        }

        @Override
        public String toString() {
            return "Auth[username=" + username + ", password=" + (password == null ? "null" : "***")
                    + ", refreshBeforeIdle=" + refreshBeforeIdle + "]";
        }
    }
}
