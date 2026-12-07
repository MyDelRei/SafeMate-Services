package com.aub.smd.auth.web;

import java.security.Principal;

import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/** Adds {@code currentUser} to every page model (null when not signed in). No dependencies: loads in MVC slices. */
@ControllerAdvice
class CurrentUserAdvice {

    @ModelAttribute("currentUser")
    CurrentUser currentUser(Principal principal) {
        return principal == null ? null : new CurrentUser(principal.getName());
    }
}
