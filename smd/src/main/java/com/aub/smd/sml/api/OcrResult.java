package com.aub.smd.sml.api;

/**
 * Outcome of one {@code SmlClient.ocr(...)} call, retries included (CLAUDE.md §6 error table).
 * {@code durationMs} is the SMD-measured round trip of all attempts.
 */
public sealed interface OcrResult {

    /** SMD-side code: there was no usable SML response. */
    String SML_UNAVAILABLE = "SML_UNAVAILABLE";

    long durationMs();

    /** HTTP 2xx with {@code status: 0}. {@code rawJson} is the body exactly as SML sent it. */
    record Success(OcrResponse response, String rawJson, long durationMs) implements OcrResult {
    }

    /**
     * SML answered with its error JSON (4xx, or 5xx after the retry).
     * {@code code} / {@code message} are SML's own {@code response_code} / {@code message}.
     */
    record SmlError(int httpStatus, String refId, String code, String message, String rawJson, long durationMs)
            implements OcrResult {
    }

    /**
     * No usable SML response: connection refused, timeout, or a body that is not SML's JSON.
     * {@code httpStatus} is null when no response arrived at all.
     */
    record Unavailable(Integer httpStatus, String message, long durationMs) implements OcrResult {

        public String code() {
            return SML_UNAVAILABLE;
        }
    }
}
