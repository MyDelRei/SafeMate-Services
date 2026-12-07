package com.aub.smd.ocr.service;

/**
 * The upload was refused before an {@code ocr_upload} row was created
 * (invalid image, unknown source, or the file could not be saved).
 * The message is safe to show on the page.
 */
public class OcrUploadRejectedException extends RuntimeException {

    private final String code;

    public OcrUploadRejectedException(String code, String message) {
        super(message);
        this.code = code;
    }

    public OcrUploadRejectedException(String code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
