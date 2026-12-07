package com.aub.smd.report.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

import com.aub.smd.report.service.ReportDefinition.Column;
import com.aub.smd.report.service.ReportDefinition.ColumnType;
import com.aub.smd.report.service.ReportDefinition.Option;
import com.aub.smd.report.service.ReportDefinition.Param;
import com.aub.smd.report.service.ReportDefinition.ParamType;
import com.aub.smd.report.service.ReportPage.Cell;
import com.aub.smd.report.service.ReportCatalog;
import com.aub.smd.report.infra.ReportExecutor;
import com.aub.smd.report.infra.ReportUnavailableException;

class ReportServiceTest {

    static final List<String> ADMIN = List.of("ROLE_ADMIN");

    static final ReportDefinition REPORT = new ReportDefinition("ocr-uploads", "OCR uploads", "d", "ML", "rpt_x",
            20, 100, "created_at", "desc", "ADMIN",
            List.of(new Column("id", "#", ColumnType.NUMBER, "id", null, null),
                    new Column("created_at", "Time", ColumnType.DATETIME, "created_at", null, null),
                    new Column("original_name", "File", ColumnType.TEXT, "original_name", null, "/ml/ocr/{id}"),
                    new Column("result", "Result", ColumnType.PILL, "status", "result_tone", null),
                    new Column("size_bytes", "Size", ColumnType.BYTES, null, null, null),
                    new Column("duration_ms", "Duration", ColumnType.DURATION_MS, "duration_ms", null, null)),
            List.of(new Param("q", "File name", ParamType.TEXT, List.of(), null, 10, null),
                    new Param("status", "Status", ParamType.SELECT,
                            List.of(new Option("SUCCESS", "Success"), new Option("FAILED", "Failed")), null, 100, null),
                    new Param("from", "From", ParamType.DATE, List.of(), null, 100, null),
                    new Param("to", "To", ParamType.DATE, List.of(), null, 100, null)));

    ReportCatalog catalog = mock(ReportCatalog.class);
    ReportExecutor executor = mock(ReportExecutor.class);
    ReportService service = new ReportService(catalog, executor, JsonMapper.builder().build(),
            Clock.fixed(Instant.parse("2026-12-07T00:00:00Z"), ZoneId.of("Asia/Phnom_Penh")));

    @BeforeEach
    void setUp() {
        when(catalog.enabled("ocr-uploads")).thenReturn(Optional.of(REPORT));
        when(catalog.enabled()).thenReturn(List.of(REPORT));
        when(executor.run(anyString(), anyString(), anyString(), anyString(), anyInt(), anyInt()))
                .thenReturn(new ReportExecutor.Result(0, List.of()));
    }

    static ReportRequest request(String page, String size, String sort, String dir, Map<String, String> filters) {
        return new ReportRequest(page, size, sort, dir, filters);
    }

    @Test
    void defaultsWhenNothingGiven() {
        ReportPage page = service.run("ocr-uploads", request(null, null, null, null, Map.of()), ADMIN).orElseThrow();

        verify(executor).run("rpt_x", "{}", "created_at", "desc", 20, 0);
        assertThat(page.paging().page()).isEqualTo(1);
        assertThat(page.problems()).isEmpty();
    }

    @Test
    void sortMustBeASortableColumnAndDirAscOrDesc() {
        service.run("ocr-uploads", request("2", "50", "size_bytes", "DROP", Map.of()), ADMIN); // size_bytes: not sortable
        verify(executor).run("rpt_x", "{}", "created_at", "desc", 50, 50);

        service.run("ocr-uploads", request("1", "10", "duration_ms", "asc", Map.of()), ADMIN);
        verify(executor).run("rpt_x", "{}", "duration_ms", "asc", 10, 0);
    }

    @Test
    void pageSizeAboveMaxOrJunkFallsBackToDefault() {
        service.run("ocr-uploads", request("x", "100000", null, null, Map.of()), ADMIN);
        verify(executor).run("rpt_x", "{}", "created_at", "desc", 20, 0);
    }

    @Test
    void onlyValidFiltersReachTheFunction() {
        ReportPage page = service.run("ocr-uploads", request(null, null, null, null, Map.of(
                "q", "  shot  ", "status", "HACKED", "from", "2026-13-40", "to", "2026-12-01",
                "unknown", "x")), ADMIN).orElseThrow();

        verify(executor).run("rpt_x", "{\"q\":\"shot\",\"to\":\"2026-12-01\"}", "created_at", "desc", 20, 0);
        assertThat(page.problems()).containsExactly(
                "\"Status\" has an unknown value: ignored.",
                "\"From\" is not a date (YYYY-MM-DD): ignored.");
        // The form keeps what was typed so it can be fixed
        assertThat(page.filters()).extracting(ReportPage.Filter::value).containsExactly("shot", "HACKED", "2026-13-40", "2026-12-01");
    }

    @Test
    void tooLongTextIsIgnored() {
        ReportPage page = service.run("ocr-uploads", request(null, null, null, null, Map.of("q", "x".repeat(11))), ADMIN)
                .orElseThrow();
        verify(executor).run("rpt_x", "{}", "created_at", "desc", 20, 0);
        assertThat(page.problems()).hasSize(1);
    }

    @Test
    void pastTheLastPageShowsTheLastPage() {
        when(executor.run("rpt_x", "{}", "created_at", "desc", 20, 180)).thenReturn(new ReportExecutor.Result(0, List.of()));
        when(executor.run("rpt_x", "{}", "created_at", "desc", 1, 0)).thenReturn(new ReportExecutor.Result(45, List.of("{}")));
        when(executor.run("rpt_x", "{}", "created_at", "desc", 20, 40))
                .thenReturn(new ReportExecutor.Result(45, List.of("{\"id\":41}", "{\"id\":42}", "{\"id\":43}", "{\"id\":44}", "{\"id\":45}")));

        ReportPage page = service.run("ocr-uploads", request("10", null, null, null, Map.of()), ADMIN).orElseThrow();

        assertThat(page.paging().page()).isEqualTo(3);
        assertThat(page.paging().totalPages()).isEqualTo(3);
        assertThat(page.paging().fromRow()).isEqualTo(41);
        assertThat(page.paging().toRow()).isEqualTo(45);
        assertThat(page.paging().nextUrl()).isNull();
    }

    @Test
    void functionFailureShowsGenericError() {
        when(executor.run(anyString(), anyString(), anyString(), anyString(), anyInt(), anyInt()))
                .thenThrow(new ReportUnavailableException("procedure not found"));

        ReportPage page = service.run("ocr-uploads", request(null, null, null, null, Map.of()), ADMIN).orElseThrow();

        assertThat(page.error()).contains("REPORT_ERROR").doesNotContain("procedure");
        assertThat(page.rows()).isEmpty();
    }

    @Test
    void roleIsChecked() {
        assertThat(service.run("ocr-uploads", request(null, null, null, null, Map.of()), List.of("ROLE_USER"))).isEmpty();
        assertThat(service.available(List.of())).isEmpty();
        assertThat(service.available(ADMIN)).hasSize(1);
    }

    @Test
    void cellsAreFormattedOnTheServer() {
        when(executor.run(anyString(), anyString(), anyString(), anyString(), anyInt(), anyInt()))
                .thenReturn(new ReportExecutor.Result(1, List.of("""
                        {"id": 1234, "created_at": "2026-12-06T03:31:00.123456+00:00", "original_name": "a b/c.png",
                         "result": "IMG_TOO_SMALL", "result_tone": "danger", "size_bytes": 1258291, "duration_ms": null}""")));

        List<Cell> row = service.run("ocr-uploads", request(null, null, null, null, Map.of()), ADMIN).orElseThrow()
                .rows().getFirst();

        assertThat(row).extracting(Cell::text)
                .containsExactly("1,234", "6 Dec 2026, 10:31", "a b/c.png", "IMG_TOO_SMALL", "1.2 MB", "–");
        assertThat(row.get(2).link()).isEqualTo("/ml/ocr/1234");
        assertThat(row.get(3).tone()).isEqualTo("danger");
        assertThat(row.get(0).numeric()).isTrue();
    }

    @Test
    void linkValuesAreEncodedAndOnlyLocal() {
        var json = JsonMapper.builder().build();
        assertThat(ReportFormat.link("/x/{id}", json.readTree("{\"id\":\"a/b c\"}"))).isEqualTo("/x/a%2Fb%20c");
        assertThat(ReportFormat.link("//evil.com/{id}", json.readTree("{\"id\":1}"))).isNull();
        assertThat(ReportFormat.link("https://evil.com", json.readTree("{}"))).isNull();
        assertThat(ReportFormat.link("/x/{id}", json.readTree("{}"))).isNull();
    }

    @Test
    void linksKeepFiltersSortAndSizeAndAreEncoded() {
        when(executor.run(anyString(), anyString(), anyString(), anyString(), anyInt(), anyInt()))
                .thenReturn(new ReportExecutor.Result(200, List.of("{}")));

        ReportPage page = service.run("ocr-uploads",
                request("5", "10", "duration_ms", "asc", Map.of("q", "a+b&c=d")), ADMIN).orElseThrow();

        String base = "/reports/ocr-uploads?f_q=a%2Bb%26c%3Dd&size=10";
        assertThat(page.paging().nextUrl()).isEqualTo(base + "&sort=duration_ms&dir=asc&page=6");
        assertThat(page.paging().firstUrl()).isEqualTo(base + "&sort=duration_ms&dir=asc");
        // Current sort column toggles; another column starts with its natural direction; both reset to page 1
        assertThat(page.headers().get(5).sortUrl()).isEqualTo(base + "&sort=duration_ms&dir=desc");
        assertThat(page.headers().get(5).sortedDir()).isEqualTo("asc");
        assertThat(page.headers().get(2).sortUrl()).isEqualTo(base + "&sort=original_name&dir=asc");
        assertThat(page.headers().get(4).sortUrl()).isNull(); // not sortable
        assertThat(page.paging().links()).extracting(ReportPage.PageLink::number)
                .containsExactly(1, null, 3, 4, 5, 6, 7, null, 20);
    }

    @Test
    void pageNumbersWindow() {
        assertThat(ReportService.pageNumbers(1, 1)).containsExactly(1);
        assertThat(ReportService.pageNumbers(1, 3)).containsExactly(1, 2, 3);
        assertThat(ReportService.pageNumbers(1, 10)).containsExactly(1, 2, 3, 10);
    }
}
