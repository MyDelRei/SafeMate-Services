package com.aub.smd.rest.api;

/**
 * Authentication failed before the real request could be sent: the login was refused, or credentials
 * are not configured. {@link #response()} is the login response (with the server's error JSON), or null.
 * Never contains a password or token.
 */
public class RestAuthException extends RuntimeException {

    private final transient RestResponse response;

    public RestAuthException(String message, RestResponse response) {
        super(message);
        this.response = response;
    }

    public RestResponse response() {
        return response;
    }
}
