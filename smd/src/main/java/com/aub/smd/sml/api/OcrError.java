package com.aub.smd.sml.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/** SML error body: {@code {"status":-1,"ref_id":"…","message":"…","response_code":"IMG_TOO_SMALL"}}. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record OcrError(
        int status,
        @JsonProperty("ref_id") String refId,
        String message,
        @JsonProperty("response_code") String responseCode) {
}
