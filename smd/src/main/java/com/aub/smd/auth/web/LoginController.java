package com.aub.smd.auth.web;

import java.security.Principal;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

/** Shows the sign-in page. POST /login and POST /logout are handled by Spring Security. */
@Controller
class LoginController {

    private final Duration idleTimeout;

    LoginController(@Value("${spring.session.timeout}") Duration idleTimeout) {
        this.idleTimeout = idleTimeout;
    }

    @GetMapping("/login")
    String login(Principal principal, Model model) {
        if (principal != null) {
            return "redirect:/dashboard";
        }
        model.addAttribute("timeoutMinutes", idleTimeout.toMinutes());
        return "auth/login";
    }
}
