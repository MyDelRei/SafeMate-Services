package com.aub.smd.rest.api;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import tools.jackson.databind.json.JsonMapper;

/**
 * Executes {@link RestRequest}s against one remote service (thread-safe).
 * <ul>
 *   <li>{@link #exec(RestRequest)}: no authentication.</li>
 *   <li>{@link #exec(RestRequest, RestAuth)}: credentials from {@link RestAuth}; on HTTP 401 the auth may renew
 *       them and the request is sent <b>once</b> more.</li>
 *   <li>HTTP 5xx: retried {@link RestRequest#retryOnServerError()} times. Timeouts / refused: never retried.</li>
 *   <li>Every HTTP status comes back as a {@link RestResponse}; only "no response" throws
 *       {@link RestTransportException}.</li>
 * </ul>
 * Logs connector, operation name, method, path template, status, attempts and duration only:
 * never bodies, header values, query values or tokens.
 */
public class RestConnector {

    private static final Logger log = LoggerFactory.getLogger(RestConnector.class);

    private final String name;
    private final RestClient client;
    private final JsonMapper json;
    private final long maxResponseBytes;

    public RestConnector(String name, RestClient client, JsonMapper json, long maxResponseBytes) {
        this.name = name;
        this.client = client;
        this.json = json;
        this.maxResponseBytes = maxResponseBytes;
    }

    public String name() {
        return name;
    }

    /** Call without authentication (login endpoints, health checks, public APIs). */
    public RestResponse exec(RestRequest request) {
        return exec(request, null);
    }

    /**
     * Call with authentication ({@code auth} may be null = none).
     *
     * @throws RestTransportException no usable response
     * @throws RestAuthException      the auth could not get credentials (e.g. login refused)
     */
    public RestResponse exec(RestRequest request, RestAuth auth) {
        long start = System.nanoTime();
        int attempts = 0;
        int serverRetries = 0;
        boolean renewed = false;
        while (true) {
            HttpHeaders headers = new HttpHeaders();
            headers.addAll(request.headers());
            if (auth != null) {
                auth.apply(headers);
            }
            attempts++;
            RestResponse response;
            try {
                response = send(request, headers);
            } catch (RestTransportException e) {
                log.warn("REST {} {} {} {} no response kind={} cause={} attempt={} durationMs={}", name,
                        request.name(), request.method(), request.path(), e.kind(), e.rootCauseName(), attempts,
                        ms(start));
                throw e;
            }
            log.debug("REST {} {} {} {} -> {} attempt={}", name, request.name(), request.method(), request.path(),
                    response.status(), attempts);

            if (response.status() == 401 && auth != null && !renewed
                    && auth.renewAfterUnauthorized(headers, response)) {
                renewed = true;
                log.info("REST {} {} got 401, credentials renewed, sending once more", name, request.name());
                continue;
            }
            if (response.isServerError() && serverRetries < request.retryOnServerError()) {
                serverRetries++;
                log.warn("REST {} {} got HTTP {}, retry {}/{}", name, request.name(), response.status(),
                        serverRetries, request.retryOnServerError());
                continue;
            }
            return response.withAttempts(attempts, ms(start));
        }
    }

    private RestResponse send(RestRequest request, HttpHeaders headers) {
        try {
            RestClient.RequestBodySpec spec = client.method(request.method())
                    .uri(uri -> uri.path(request.path()).queryParams(request.query()).build(request.pathVariables()))
                    .headers(h -> h.addAll(headers))
                    .accept(request.accept().toArray(org.springframework.http.MediaType[]::new));
            if (request.bodyType() != RestRequest.BodyType.NONE) {
                spec = spec.contentType(request.contentType()).body(request.body());
            }
            return spec.exchange((req, res) -> new RestResponse(res.getStatusCode().value(),
                    HttpHeaders.readOnlyHttpHeaders(res.getHeaders()), read(res.getBody()), 1, 0, json));
        } catch (RestClientException | UncheckedIOException e) {
            for (Throwable t = e; t != null; t = t.getCause()) {
                if (t instanceof ResponseTooLarge) {
                    throw new RestTransportException(RestTransportException.Kind.RESPONSE_TOO_LARGE,
                            "ResponseTooLarge", name + ": response larger than " + maxResponseBytes + " bytes", e);
                }
            }
            throw RestTransportException.classify(name, e);
        }
    }

    private byte[] read(InputStream in) throws IOException {
        byte[] bytes = in.readNBytes((int) Math.min(Integer.MAX_VALUE - 8, maxResponseBytes + 1));
        if (bytes.length > maxResponseBytes) {
            throw new ResponseTooLarge();
        }
        return bytes;
    }

    private static long ms(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    /** Thrown inside exchange() when the body is over the limit. */
    private static final class ResponseTooLarge extends IOException {
    }
}
