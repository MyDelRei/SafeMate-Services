package com.aub.smd.storage.api;

/**
 * The upload is rejected by SMD before it is stored or sent to SML.
 * {@link #code()} is shown on the page; the message is safe to display (no user data).
 */
public class InvalidImageException extends RuntimeException {

    public enum Code {
        EMPTY_FILE,
        IMG_TOO_LARGE,
        UNSUPPORTED_FORMAT
    }

    private final Code code;

    public InvalidImageException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public Code code() {
        return code;
    }
}
