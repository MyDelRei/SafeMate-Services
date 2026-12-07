package com.aub.smd.rest.api;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Objects;

import org.springframework.http.HttpHeaders;

/**
 * How a call is authenticated. Used by {@link RestConnector#exec(RestRequest, RestAuth)}.
 * <p>
 * Simple ones: {@link #bearer}, {@link #basic}, {@link #apiKey}. Token flows (log in, cache, renew)
 * implement this interface, e.g. the SML token login.
 */
public interface RestAuth {

    /**
     * Adds credentials to the outgoing headers. May log in first.
     *
     * @throws RestAuthException     the remote service refused the login
     * @throws RestTransportException the login call got no response
     */
    void apply(HttpHeaders headers);

    /**
     * The server answered 401 to a request sent with {@code sentHeaders}. Renew the credentials if possible.
     *
     * @return true to retry the request once with fresh credentials
     */
    default boolean renewAfterUnauthorized(HttpHeaders sentHeaders, RestResponse unauthorized) {
        return false;
    }

    /** {@code Authorization: Bearer <token>} with a fixed token. */
    static RestAuth bearer(String token) {
        Objects.requireNonNull(token, "token");
        return headers -> headers.setBearerAuth(token);
    }

    /** {@code Authorization: Basic base64(user:password)}. */
    static RestAuth basic(String username, String password) {
        String encoded = Base64.getEncoder()
                .encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8));
        return headers -> headers.set(HttpHeaders.AUTHORIZATION, "Basic " + encoded);
    }

    /** A key in a header, e.g. {@code X-API-Key}. */
    static RestAuth apiKey(String headerName, String key) {
        Objects.requireNonNull(headerName, "headerName");
        Objects.requireNonNull(key, "key");
        return headers -> headers.set(headerName, key);
    }
}
