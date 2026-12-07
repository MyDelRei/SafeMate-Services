package com.aub.smd.report.service;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.web.util.UriUtils;

import tools.jackson.databind.JsonNode;

import com.aub.smd.report.service.ReportDefinition.Column;
import com.aub.smd.report.service.ReportPage.Cell;

/** Turns one row_data value into display text, by column type. */
final class ReportFormat {

    static final String EMPTY = "–";
    private static final Set<String> TONES = Set.of("safe", "warn", "danger", "neutral");
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.ENGLISH);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([a-z_][a-z0-9_]*)}");

    private ReportFormat() {
    }

    static Cell cell(Column column, JsonNode row, ZoneId zone) {
        JsonNode v = row.get(column.key());
        String text = isEmpty(v) ? EMPTY : text(column, v, zone);
        String tone = null;
        if (column.type() == ReportDefinition.ColumnType.PILL && !isEmpty(v)) {
            JsonNode t = column.toneKey() == null ? null : row.get(column.toneKey());
            tone = t != null && TONES.contains(t.asString("")) ? t.asString() : "neutral";
        }
        return new Cell(text, tone, link(column.linkPattern(), row), column.numeric(),
                column.type() != ReportDefinition.ColumnType.TEXT);
    }

    private static boolean isEmpty(JsonNode v) {
        return v == null || v.isNull() || v.isMissingNode() || (v.isString() && v.asString().isBlank());
    }

    private static String text(Column column, JsonNode v, ZoneId zone) {
        try {
            return switch (column.type()) {
                case NUMBER -> v.isIntegralNumber() ? String.format(Locale.ENGLISH, "%,d", v.asLong())
                        : v.isNumber() ? String.format(Locale.ENGLISH, "%,.2f", v.asDouble()) : v.asString();
                case DURATION_MS -> v.isNumber() ? String.format(Locale.ENGLISH, "%,d ms", v.asLong()) : v.asString();
                case BYTES -> v.isNumber() ? size(v.asLong()) : v.asString();
                case DATETIME -> OffsetDateTime.parse(v.asString()).atZoneSameInstant(zone).format(DATE_TIME);
                case DATE -> LocalDate.parse(v.asString()).format(DATE);
                case TEXT, PILL -> v.isString() ? v.asString() : v.toString();
            };
        } catch (DateTimeParseException e) {
            return v.asString();
        }
    }

    /** 412 B, 412 KB, 1.2 MB (1024-based, like the OCR page). */
    static String size(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return Math.round(bytes / 1024.0) + " KB";
        }
        return String.format(Locale.ENGLISH, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    /** "/ml/ocr/{id}" + row → "/ml/ocr/42". Only SMD paths (one leading '/'); null if a value is missing. */
    static String link(String pattern, JsonNode row) {
        if (pattern == null || !pattern.startsWith("/") || pattern.startsWith("//")) {
            return null;
        }
        Matcher m = PLACEHOLDER.matcher(pattern);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            JsonNode v = row.get(m.group(1));
            if (isEmpty(v)) {
                return null;
            }
            String raw = v.isString() ? v.asString() : v.toString();
            m.appendReplacement(out, Matcher.quoteReplacement(UriUtils.encodePathSegment(raw, "UTF-8")));
        }
        m.appendTail(out);
        return out.toString();
    }
}
