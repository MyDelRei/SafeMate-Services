package com.aub.smd.dashboard.web;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** Dashboard menu. Empty page for now (CLAUDE.md §2). */
@Controller
class DashboardController {

    @GetMapping("/")
    String root() {
        return "redirect:/dashboard";
    }

    @GetMapping("/dashboard")
    String index() {
        return "dashboard/index";
    }
}
