package com.aub.smd.rest.api;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;

/** No usable HTTP response: refused, timed out, reset, or too large. Never retried by the connector. */
public class RestTransportException extends RuntimeException {

    public enum Kind {
        /** Connection refused, unknown host, connect timeout. */
        CONNECT,
        /** Connected, but no full answer within the read timeout. */
        READ_TIMEOUT,
        /** Body larger than the connector's maxResponseBytes. */
        RESPONSE_TOO_LARGE,
        /** Any other I/O problem (connection reset, ...). */
        OTHER
    }

    private final Kind kind;
    private final String rootCauseName;

    public RestTransportException(Kind kind, String rootCauseName, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
        this.rootCauseName = rootCauseName;
    }

    public Kind kind() {
        return kind;
    }

    /** Simple class name of the root cause, e.g. ConnectException. */
    public String rootCauseName() {
        return rootCauseName;
    }

    /** Classifies a failure by walking the cause chain. */
    public static RestTransportException classify(String connector, Throwable error) {
        Kind kind = Kind.OTHER;
        String name = error.getClass().getSimpleName();
        for (Throwable t = error; t != null; t = t.getCause()) {
            name = t.getClass().getSimpleName(); // ends at the root cause, not Spring's wrapper
            // HttpConnectTimeoutException extends HttpTimeoutException: test it first.
            if (t instanceof ConnectException || t instanceof HttpConnectTimeoutException
                    || t instanceof UnknownHostException) {
                kind = Kind.CONNECT;
                break;
            }
            if (t instanceof HttpTimeoutException || t instanceof SocketTimeoutException) {
                kind = Kind.READ_TIMEOUT;
                break;
            }
        }
        return new RestTransportException(kind, name, connector + ": " + kind + " (" + name + ")", error);
    }
}
