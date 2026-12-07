package com.aub.smd.scam.web;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** ML → Scam Model menu. Empty page for now (CLAUDE.md §2). */
@Controller
class ScamController {

    @GetMapping("/ml/scam")
    String index() {
        return "scam/index";
    }
}
