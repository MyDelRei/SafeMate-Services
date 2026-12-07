package com.aub.smd.scam.web;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(ScamController.class)
@WithMockUser(username = "admin", roles = "ADMIN")
class ScamControllerTest {

    @Autowired
    MockMvc mvc;

    @Test
    void scamPageRendersEmptyStateWithScamActive() throws Exception {
        mvc.perform(get("/ml/scam"))
                .andExpect(status().isOk())
                .andExpect(view().name("scam/index"))
                .andExpect(content().string(containsString("Coming soon")))
                // Scam Model is the only active sidebar item
                .andExpect(content().string(not(containsString("aria-current=\"page\">Dashboard</a>"))))
                .andExpect(content().string(containsString("aria-current=\"page\">Scam Model</a>")));
    }
}
