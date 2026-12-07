package com.aub.smd.ocr.web;

import com.aub.smd.sml.api.OcrResponse;
import com.aub.smd.ocr.domain.OcrStatus;
import com.aub.smd.ocr.domain.OcrUpload;
import com.aub.smd.ocr.service.OcrFormat;

/**
 * What the result panel shows for one upload.
 *
 * @param upload the stored row
 * @param data   parsed SML data; {@code null} unless the upload succeeded and the stored JSON is readable
 */
public record OcrResultView(OcrUpload upload, OcrResponse.Data data) {

    public boolean isSuccess() {
        return upload.getStatus() == OcrStatus.SUCCESS;
    }

    public boolean isFailed() {
        return upload.getStatus() == OcrStatus.FAILED;
    }

    public boolean isPending() {
        return upload.getStatus() == OcrStatus.PENDING;
    }

    public boolean hasRawJson() {
        return upload.getResponseJson() != null;
    }

    /** "PNG", "JPEG", "WEBP". */
    public String formatLabel() {
        String ct = upload.getContentType();
        return ct.substring(ct.indexOf('/') + 1).toUpperCase();
    }

    public String sizeLabel() {
        return OcrFormat.size(upload.getSizeBytes());
    }

    /** "tg.png · PNG · 1290 × 1747 · 412 KB · web" (+ " · detail"). */
    public String fileLabel() {
        StringBuilder b = new StringBuilder(upload.getOriginalName()).append(" · ").append(formatLabel());
        if (upload.getWidthPx() != null && upload.getHeightPx() != null) {
            b.append(" · ").append(upload.getWidthPx()).append(" × ").append(upload.getHeightPx());
        }
        b.append(" · ").append(sizeLabel()).append(" · ").append(upload.getSource());
        if (upload.isDetail()) {
            b.append(" · detail");
        }
        return b.toString();
    }

    /** "1,503 ms · en · anaksor-ocr 0.1.4": parts that are known, joined. */
    public String metaLabel() {
        java.util.List<String> parts = new java.util.ArrayList<>();
        if (upload.getDurationMs() != null) {
            parts.add(String.format(java.util.Locale.ENGLISH, "%,d ms", upload.getDurationMs()));
        }
        if (data != null && data.lang() != null) {
            parts.add(data.lang());
        }
        if (modelLabel() != null) {
            parts.add(modelLabel());
        }
        return String.join(" · ", parts);
    }

    /** "anaksor-ocr 0.1.4 / 7b88e650" → "anaksor-ocr 0.1.4" (as in the design). */
    public String modelLabel() {
        if (data == null || data.meta() == null || data.meta().model() == null) {
            return null;
        }
        String model = data.meta().model();
        int cut = model.indexOf(" / ");
        return cut > 0 ? model.substring(0, cut) : model;
    }
}
