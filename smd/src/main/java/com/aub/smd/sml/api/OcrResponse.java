package com.aub.smd.sml.api;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * SML success body ({@code status: 0}), CLAUDE.md §6.
 * Every type ignores unknown fields: SML may add fields at any time.
 * Contains extracted text: never log these objects.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record OcrResponse(
        int status,
        @JsonProperty("ref_id") String refId,
        Data data) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Data(
            List<Message> messages,
            String textForModel,
            String textForModelSource,
            List<Url> urls,
            List<File> files,
            Signals signals,
            String lang,
            Quality quality,
            Meta meta) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Message(
            int index,
            String side,
            String text,
            String quote,
            Boolean forwarded,
            Double confidence) {
    }

    /** A link found in a message; {@code url} is normalised, {@code raw} is as written. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Url(
            String raw,
            String url,
            String domain,
            Boolean validTld,
            Integer messageIndex) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record File(
            String name,
            String extension,
            Boolean doubleExtension,
            Boolean nameTruncated,
            String size,
            Integer messageIndex) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Signals(
            Boolean unknownContact,
            Boolean forwarded,
            Boolean hasAttachment,
            Boolean hasUrl) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Quality(
            Double avgConfidence,
            Integer droppedLines,
            Boolean truncated,
            Boolean upscaled) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Meta(
            ImageSize image,
            Long totalMs,
            String model) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ImageSize(Integer width, Integer height) {
    }
}
