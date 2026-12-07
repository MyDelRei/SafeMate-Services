package com.aub.smd.report.infra;

/** The report function could not be called or failed. The message is for logs, never for the page. */
public class ReportUnavailableException extends RuntimeException {

    public ReportUnavailableException(String message) {
        super(message);
    }

    public ReportUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
