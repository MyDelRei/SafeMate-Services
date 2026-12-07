package com.aub.smd.sml.infra;

import java.nio.charset.StandardCharsets;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import com.aub.smd.sml.config.SmlProperties;
import com.aub.smd.sml.api.OcrError;
import com.aub.smd.sml.api.OcrResponse;
import com.aub.smd.sml.api.OcrResult;

/**
 * Turns the last attempt into an {@link OcrResult} (CLAUDE.md §6 error table).
 * {@code SML_UNAVAILABLE} only when there is no usable SML response.
 */
public class SmlResponseMapper {

    private final JsonMapper json;
    private final SmlProperties properties;

    public SmlResponseMapper(JsonMapper json, SmlProperties properties) {
        this.json = json;
        this.properties = properties;
    }

    public OcrResult map(SmlAttempt attempt, long durationMs) {
        return switch (attempt) {
            case SmlAttempt.NoResponse none -> new OcrResult.Unavailable(null, describe(none), durationMs);
            case SmlAttempt.NotSent notSent -> new OcrResult.Unavailable(null, notSent.reason(), durationMs);
            case SmlAttempt.Response response -> mapResponse(response, durationMs);
        };
    }

    private OcrResult mapResponse(SmlAttempt.Response response, long durationMs) {
        int http = response.httpStatus();
        String raw = new String(response.body(), StandardCharsets.UTF_8);
        JsonNode body = parseObject(raw);
        if (body == null) {
            return unreadable(http, durationMs);
        }
        try {
            boolean is2xx = http >= 200 && http <= 299;
            if (is2xx && body.path("status").asInt(-1) == 0 && body.path("data").isObject()) {
                return new OcrResult.Success(json.treeToValue(body, OcrResponse.class), raw, durationMs);
            }
            if (http >= 200 && http <= 599 && body.path("response_code").isString()) {
                OcrError error = json.treeToValue(body, OcrError.class);
                String message = error.message() == null || error.message().isBlank()
                        ? error.responseCode() : error.message();
                return new OcrResult.SmlError(http, error.refId(), error.responseCode(), message, raw, durationMs);
            }
        } catch (JacksonException e) {
            // JSON object, but not SML's shape (e.g. wrong field types)
        }
        return unreadable(http, durationMs);
    }

    private JsonNode parseObject(String raw) {
        if (raw.isBlank()) {
            return null;
        }
        try {
            JsonNode node = json.readTree(raw);
            return node != null && node.isObject() ? node : null;
        } catch (JacksonException e) {
            return null;
        }
    }

    private static OcrResult unreadable(int http, long durationMs) {
        return new OcrResult.Unavailable(http,
                "SML returned an unreadable response (HTTP " + http + ").", durationMs);
    }

    private static String human(java.time.Duration d) {
        return d.toMillis() % 1000 == 0 ? d.toSeconds() + " s" : d.toMillis() + " ms";
    }

    private String describe(SmlAttempt.NoResponse none) {
        return switch (none.kind()) {
            case CONNECT -> "Could not connect to SML at " + properties.baseUrl() + ".";
            case READ_TIMEOUT -> "SML did not answer within " + human(properties.readTimeout()) + ".";
            case RESPONSE_TOO_LARGE -> "SML response was too large.";
            case OTHER -> "Connection to SML failed (" + none.exceptionName() + ").";
        };
    }
}
