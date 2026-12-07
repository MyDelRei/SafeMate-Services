package com.aub.smd.rest.api;

import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;

/**
 * One remote service.
 *
 * @param name             short name for logs, e.g. "sml"
 * @param baseUrl          e.g. http://localhost:8000 (paths in {@link RestRequest} are relative to it)
 * @param connectTimeout   TCP connect limit
 * @param readTimeout      limit for the whole response after the request is sent
 * @param maxResponseBytes larger responses are refused ({@link RestTransportException.Kind#RESPONSE_TOO_LARGE})
 * @param defaultHeaders   sent on every request (e.g. User-Agent); never put secrets here, use {@link RestAuth}
 */
public record RestConnectorSettings(String name, URI baseUrl, Duration connectTimeout, Duration readTimeout,
                                    long maxResponseBytes, Map<String, String> defaultHeaders) {

    public static final long DEFAULT_MAX_RESPONSE_BYTES = 10L * 1024 * 1024;

    public RestConnectorSettings {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(baseUrl, "baseUrl");
        Objects.requireNonNull(connectTimeout, "connectTimeout");
        Objects.requireNonNull(readTimeout, "readTimeout");
        if (maxResponseBytes < 1) {
            throw new IllegalArgumentException("maxResponseBytes must be > 0");
        }
        defaultHeaders = defaultHeaders == null ? Map.of() : Map.copyOf(defaultHeaders);
    }

    public static RestConnectorSettings of(String name, URI baseUrl, Duration connectTimeout, Duration readTimeout) {
        return new RestConnectorSettings(name, baseUrl, connectTimeout, readTimeout, DEFAULT_MAX_RESPONSE_BYTES,
                Map.of("User-Agent", "SafeMate-SMD"));
    }
}
