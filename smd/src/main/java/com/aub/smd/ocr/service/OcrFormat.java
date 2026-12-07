package com.aub.smd.ocr.service;

import java.util.Locale;

/** Display formatting for the OCR page. */
public final class OcrFormat {

    private OcrFormat() {
    }

    /** 412 B, 412 KB, 1.2 MB (1024-based, like the file picker). */
    public static String size(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return Math.round(bytes / 1024.0) + " KB";
        }
        return String.format(Locale.ENGLISH, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    /** Keeps only the last path segment, drops control characters, max 255 chars. */
    public static String displayName(String original) {
        if (original == null) {
            return "upload";
        }
        String name = original.substring(Math.max(original.lastIndexOf('/'), original.lastIndexOf('\\')) + 1);
        name = name.replaceAll("\\p{Cntrl}", "").strip();
        if (name.isEmpty()) {
            return "upload";
        }
        return name.length() > 255 ? name.substring(0, 255) : name;
    }
}
