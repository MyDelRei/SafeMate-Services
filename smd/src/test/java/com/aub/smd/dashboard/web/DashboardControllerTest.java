package com.aub.smd.dashboard.web;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(DashboardController.class)
@WithMockUser(username = "admin", roles = "ADMIN")
class DashboardControllerTest {

    @Autowired
    MockMvc mvc;

    @Test
    void rootRedirectsToDashboard() throws Exception {
        mvc.perform(get("/"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/dashboard"));
    }

    @Test
    void dashboardRendersEmptyStateWithLayout() throws Exception {
        mvc.perform(get("/dashboard"))
                .andExpect(status().isOk())
                .andExpect(view().name("dashboard/index"))
                .andExpect(content().string(containsString("<title>Dashboard · SafeMate Back Office</title>")))
                .andExpect(content().string(containsString("Coming soon")))
                // sidebar is present and Dashboard is the active item
                .andExpect(content().string(containsString("href=\"/ml/ocr\"")))
                .andExpect(content().string(containsString("aria-current=\"page\">Dashboard</a>")));
    }
}
