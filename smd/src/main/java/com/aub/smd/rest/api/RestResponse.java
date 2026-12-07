package com.aub.smd.rest.api;

import java.nio.charset.StandardCharsets;

import org.springframework.http.HttpHeaders;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * An HTTP response of any status (4xx and 5xx are responses, not exceptions).
 *
 * @param attempts   how many HTTP requests this call needed (retries and re-login included)
 * @param durationMs SMD-measured time of all attempts
 */
public record RestResponse(int status, HttpHeaders headers, byte[] body, int attempts, long durationMs,
                           JsonMapper json) {

    public boolean is2xx() {
        return status >= 200 && status <= 299;
    }

    public boolean isClientError() {
        return status >= 400 && status <= 499;
    }

    public boolean isServerError() {
        return status >= 500 && status <= 599;
    }

    public String bodyAsString() {
        return new String(body, StandardCharsets.UTF_8);
    }

    /** The body as a JSON tree, or null if it is empty or not JSON. */
    public JsonNode bodyAsJson() {
        if (body.length == 0) {
            return null;
        }
        try {
            return json.readTree(body);
        } catch (JacksonException e) {
            return null;
        }
    }

    /** @throws JacksonException if the body is not that JSON shape */
    public <T> T bodyAs(Class<T> type) {
        return json.readValue(body, type);
    }

    RestResponse withAttempts(int attempts, long durationMs) {
        return new RestResponse(status, headers, body, attempts, durationMs, json);
    }

    @Override
    public String toString() {
        return "RestResponse[status=" + status + ", bytes=" + body.length + ", attempts=" + attempts
                + ", durationMs=" + durationMs + "]";
    }
}
