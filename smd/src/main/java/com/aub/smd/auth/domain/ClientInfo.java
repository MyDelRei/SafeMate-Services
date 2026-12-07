package com.aub.smd.auth.domain;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Who is calling: remote address and User-Agent, cut to the column sizes.
 * Uses the direct peer address; behind a proxy set {@code server.forward-headers-strategy}.
 */
public record ClientInfo(String ip, String userAgent) {

    public static ClientInfo of(HttpServletRequest request) {
        String ip = request.getRemoteAddr();
        return new ClientInfo(ip == null ? "unknown" : cut(ip, 45), cut(request.getHeader("User-Agent"), 512));
    }

    public static String cut(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
