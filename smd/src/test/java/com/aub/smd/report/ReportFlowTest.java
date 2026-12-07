package com.aub.smd.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import com.aub.smd.report.service.ReportPage.Cell;
import com.aub.smd.report.service.ReportPage;
import com.aub.smd.report.service.ReportRequest;
import com.aub.smd.report.service.ReportService;

/**
 * Real "ocr-uploads" report against the sma-dev DB: Flyway V3 catalog + rpt_ocr_uploads.
 * Inserts 25 rows with a unique name prefix (only they match the filter) and deletes them afterwards.
 */
@SpringBootTest
@AutoConfigureMockMvc
@WithMockUser(username = "admin", roles = "ADMIN")
class ReportFlowTest {

    static final List<String> ADMIN = List.of("ROLE_ADMIN");
    final String prefix = "rpt-it-" + UUID.randomUUID().toString().substring(0, 8) + "-";

    @Autowired MockMvc mvc;
    @Autowired ReportService service;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void insertRows() {
        Instant base = Instant.parse("2031-03-10T02:00:00Z");
        for (int i = 1; i <= 25; i++) {
            String status = i % 5 == 0 ? "FAILED" : "SUCCESS";
            jdbc.update("""
                    INSERT INTO ocr_upload (original_name, stored_path, content_type, size_bytes, sha256, source, status,
                                            error_code, response_json, duration_ms, created_at, updated_at)
                    VALUES (?, 'x.png', 'image/png', ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?)""",
                    prefix + String.format("%02d", i) + ".png", 1000L * i, "e".repeat(64),
                    i % 2 == 0 ? "mobile" : "web", status, "FAILED".equals(status) ? "IMG_TOO_SMALL" : null,
                    "SUCCESS".equals(status) ? "{\"data\":{\"messages\":[{},{}]}}" : null, 100 * i,
                    Timestamp.from(base.plusSeconds(3600L * i)), Timestamp.from(base));
        }
    }

    @AfterEach
    void deleteRows() {
        jdbc.update("DELETE FROM ocr_upload WHERE original_name LIKE ?", prefix + "%");
    }

    private ReportPage run(String page, String size, String sort, String dir, Map<String, String> filters) {
        return service.run("ocr-uploads", new ReportRequest(page, size, sort, dir, filters), ADMIN).orElseThrow();
    }

    private static List<String> names(ReportPage page) {
        return page.rows().stream().map(r -> r.get(2)).map(Cell::text).map(n -> n.substring(n.length() - 6)).toList();
    }

    @Test
    void pagesAreCutByTheDatabase() {
        ReportPage p1 = run(null, "10", null, null, Map.of("q", prefix));
        assertThat(p1.paging().totalRows()).isEqualTo(25);
        assertThat(p1.paging().totalPages()).isEqualTo(3);
        assertThat(names(p1)).hasSize(10).first().isEqualTo("25.png"); // newest first

        ReportPage p3 = run("3", "10", null, null, Map.of("q", prefix));
        assertThat(names(p3)).containsExactly("05.png", "04.png", "03.png", "02.png", "01.png");
        assertThat(p3.paging().fromRow()).isEqualTo(21);
    }

    @Test
    void sortAndFiltersRunInTheDatabase() {
        ReportPage bySizeAsc = run(null, "3", "size_bytes", "asc", Map.of("q", prefix));
        assertThat(names(bySizeAsc)).containsExactly("01.png", "02.png", "03.png");

        ReportPage junkSort = run(null, "3", "size_bytes; DROP TABLE x", "up", Map.of("q", prefix)); // → default created_at desc
        assertThat(names(junkSort)).containsExactly("25.png", "24.png", "23.png");

        ReportPage byName = run(null, "3", "original_name", "asc", Map.of("q", prefix));
        assertThat(names(byName)).containsExactly("01.png", "02.png", "03.png");

        ReportPage failed = run(null, "20", "duration_ms", "desc", Map.of("q", prefix, "status", "FAILED"));
        assertThat(failed.paging().totalRows()).isEqualTo(5);
        assertThat(names(failed)).containsExactly("25.png", "20.png", "15.png", "10.png", "05.png");
        assertThat(failed.rows().getFirst().get(3)).isEqualTo(new Cell("IMG_TOO_SMALL", "danger", null, false, true));
        assertThat(failed.rows().getFirst().get(6).text()).isEqualTo("–"); // no messages on FAILED

        ReportPage mobileWeb = run(null, "20", null, null, Map.of("q", prefix, "source", "mobile"));
        assertThat(mobileWeb.paging().totalRows()).isEqualTo(12);

        // 2031-03-10 02:00Z + i hours, read in the JVM zone: just check the range is applied at all
        ReportPage none = run(null, "20", null, null, Map.of("q", prefix, "to", "2031-01-01"));
        assertThat(none.paging().totalRows()).isZero();
        assertThat(none.rows()).isEmpty();
    }

    @Test
    void likeWildcardsInSearchAreLiteral() {
        assertThat(run(null, null, null, null, Map.of("q", prefix + "%")).paging().totalRows()).isZero();
        assertThat(run(null, null, null, null, Map.of("q", prefix.replace('-', '_'))).paging().totalRows()).isZero();
    }

    @Test
    void menuOpensTheFirstReport() throws Exception {
        mvc.perform(get("/reports")).andExpect(redirectedUrl("/reports/ocr-uploads"));
        mvc.perform(get("/reports").param("report", "ocr-uploads")).andExpect(redirectedUrl("/reports/ocr-uploads"));
        mvc.perform(get("/reports/no-such-report")).andExpect(status().isNotFound());
        mvc.perform(get("/reports/..%2F")).andExpect(status().is4xxClientError());
    }

    @Test
    void pageRendersServerSidePagingAndSorting() throws Exception {
        mvc.perform(get("/reports/ocr-uploads").param("f_q", prefix).param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Showing 1–10 of 25")))
                .andExpect(content().string(containsString("Page 1 of 3")))
                .andExpect(content().string(containsString("href=\"/reports/ocr-uploads?f_q=" + prefix + "&amp;size=10&amp;sort=created_at&amp;dir=desc&amp;page=2\"")))
                .andExpect(content().string(containsString("aria-sort=\"descending\"")))
                .andExpect(content().string(containsString("href=\"/ml/ocr/")))
                .andExpect(content().string(containsString("aria-current=\"page\">Global Report</a>")))
                .andExpect(content().string(containsString("<optgroup label=\"ML\">")))
                .andExpect(content().string(not(containsString("addEventListener"))));
    }

    @Test
    void badFilterIsShownNotRun() throws Exception {
        mvc.perform(get("/reports/ocr-uploads").param("f_from", "<script>").param("f_status", "x"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("&quot;From&quot; is not a date")))
                .andExpect(content().string(containsString("&quot;Status&quot; has an unknown value")))
                .andExpect(content().string(not(containsString("<script>"))));
    }
}
