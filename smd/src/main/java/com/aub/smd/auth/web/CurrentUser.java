package com.aub.smd.auth.web;

/** The signed-in back office user, for the sidebar. */
public record CurrentUser(String username) {

    /** First two letters, upper case ("admin" → "AD"). */
    public String initials() {
        String letters = username.replaceAll("[^\\p{L}\\p{N}]", "");
        return (letters.length() <= 2 ? letters : letters.substring(0, 2)).toUpperCase();
    }
}
