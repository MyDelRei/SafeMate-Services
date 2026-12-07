package com.aub.smd.report.service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import com.aub.smd.report.service.ReportDefinition.Column;
import com.aub.smd.report.service.ReportDefinition.Param;
import com.aub.smd.report.service.ReportPage.Cell;
import com.aub.smd.report.service.ReportPage.Choice;
import com.aub.smd.report.service.ReportPage.Filter;
import com.aub.smd.report.service.ReportPage.Group;
import com.aub.smd.report.service.ReportPage.Header;
import com.aub.smd.report.service.ReportPage.PageLink;
import com.aub.smd.report.service.ReportPage.Paging;
import com.aub.smd.report.service.ReportCatalog;
import com.aub.smd.report.infra.ReportExecutor;
import com.aub.smd.report.infra.ReportUnavailableException;

/**
 * Global Report. Validates the request against the report's catalog entry, lets the report's database
 * function filter, sort and page, then formats the rows and builds every link. Nothing is sorted or
 * filtered in Java or in the browser.
 */
@Service
public class ReportService {

    static final List<Integer> PAGE_SIZES = List.of(10, 20, 50, 100, 200, 500);
    /** Page numbers shown on each side of the current page. */
    static final int PAGE_WINDOW = 2;

    private static final Logger log = LoggerFactory.getLogger(ReportService.class);

    private final ReportCatalog catalog;
    private final ReportExecutor executor;
    private final JsonMapper json;
    private final Clock clock;

    public ReportService(ReportCatalog catalog, ReportExecutor executor, JsonMapper json, Clock clock) {
        this.catalog = catalog;
        this.executor = executor;
        this.json = json;
        this.clock = clock;
    }

    /** Reports this user may open, in picker order. @param authorities e.g. ROLE_ADMIN */
    public List<ReportDefinition> available(Collection<String> authorities) {
        return catalog.enabled().stream().filter(r -> allowed(r, authorities)).toList();
    }

    /** @return empty if the report does not exist, is disabled or this user may not open it */
    public Optional<ReportPage> run(String code, ReportRequest request, Collection<String> authorities) {
        Optional<ReportDefinition> found = catalog.enabled(code).filter(r -> allowed(r, authorities));
        if (found.isEmpty()) {
            return Optional.empty();
        }
        ReportDefinition report = found.get();
        List<String> problems = new ArrayList<>();

        // ---- validate input against the catalog ----
        Map<String, String> shown = new LinkedHashMap<>();   // what the form shows (raw, trimmed)
        Map<String, String> applied = new LinkedHashMap<>(); // what is sent to the function (valid only)
        for (Param p : report.params()) {
            String raw = request.filters().containsKey(p.key()) ? request.filters().get(p.key()) : p.defaultValue();
            String value = raw == null ? "" : raw.strip();
            shown.put(p.key(), value);
            if (!value.isEmpty()) {
                String error = validate(p, value);
                if (error == null) {
                    applied.put(p.key(), value);
                } else {
                    problems.add(error);
                }
            }
        }
        if (applied.containsKey("from") && applied.containsKey("to")
                && LocalDate.parse(applied.get("from")).isAfter(LocalDate.parse(applied.get("to")))) {
            problems.add("\"From\" is after \"To\": no rows can match.");
        }

        String sort = report.columnBySortKey(request.sort()).isPresent() ? request.sort() : report.defaultSortKey();
        String dir = "asc".equals(request.dir()) || "desc".equals(request.dir()) ? request.dir() : report.defaultSortDir();
        int size = parseInt(request.size(), report.defaultPageSize());
        if (size < 1 || size > report.maxPageSize()) {
            size = report.defaultPageSize();
        }
        int page = Math.max(1, parseInt(request.page(), 1));

        // ---- query (database filters, sorts and pages) ----
        String paramsJson = toJson(applied);
        List<String> rawRows = List.of();
        long total = 0;
        String error = null;
        try {
            ReportExecutor.Result result = executor.run(report.procedureName(), paramsJson, sort, dir, size,
                    offset(page, size));
            if (result.rows().isEmpty() && page > 1) {
                // Past the last page (e.g. old link after filters changed): show the last page instead.
                long count = executor.run(report.procedureName(), paramsJson, sort, dir, 1, 0).totalCount();
                page = Math.max(1, totalPages(count, size));
                result = count == 0 ? result
                        : executor.run(report.procedureName(), paramsJson, sort, dir, size, offset(page, size));
            }
            rawRows = result.rows();
            total = result.totalCount();
        } catch (ReportUnavailableException e) {
            log.warn("Report {} failed procedure={} error={}", code, report.procedureName(), e.getMessage());
            error = "This report could not be loaded (REPORT_ERROR). Please try again or contact the team.";
            page = 1;
        }

        // ---- page model (links built here, not in the browser) ----
        Map<String, String> base = new LinkedHashMap<>();
        shown.forEach((k, v) -> {
            if (!v.isEmpty()) {
                base.put(ReportRequest.FILTER_PREFIX + k, v);
            }
        });
        base.put("size", String.valueOf(size));

        List<Header> headers = new ArrayList<>();
        for (Column c : report.columns()) {
            String url = null;
            String sortedDir = null;
            if (c.sortable()) {
                boolean current = c.sortKey().equals(sort);
                sortedDir = current ? dir : null;
                String nextDir = current ? ("asc".equals(dir) ? "desc" : "asc") : defaultDir(c);
                url = url(code, base, c.sortKey(), nextDir, 1);
            }
            headers.add(new Header(c.label(), url, sortedDir, c.numeric()));
        }

        List<List<Cell>> rows = new ArrayList<>(rawRows.size());
        for (String raw : rawRows) {
            JsonNode row = parse(raw);
            rows.add(report.columns().stream().map(c -> ReportFormat.cell(c, row, clock.getZone())).toList());
        }

        int pages = Math.max(1, totalPages(total, size));
        final String s = sort;
        final String d = dir;
        long fromRow = rows.isEmpty() ? 0 : offset(page, size) + 1L;
        long toRow = rows.isEmpty() ? 0 : offset(page, size) + (long) rows.size();
        List<PageLink> links = new ArrayList<>();
        Integer last = null;
        for (int n : pageNumbers(page, pages)) {
            if (last != null && n > last + 1) {
                links.add(new PageLink(null, null, false));
            }
            links.add(new PageLink(n, url(code, base, s, d, n), n == page));
            last = n;
        }
        Paging paging = new Paging(page, size, total, pages, fromRow, toRow,
                page > 1 ? url(code, base, s, d, 1) : null,
                page > 1 ? url(code, base, s, d, page - 1) : null,
                page < pages ? url(code, base, s, d, page + 1) : null,
                page < pages ? url(code, base, s, d, pages) : null,
                links);

        final int pageSize = size;
        List<Integer> sizes = PAGE_SIZES.stream().filter(n -> n <= report.maxPageSize()).collect(Collectors.toList());
        if (!sizes.contains(pageSize)) {
            sizes.add(pageSize);
            sizes.sort(Integer::compare);
        }

        return Optional.of(new ReportPage(report, picker(code, authorities), headers, filters(report, shown), rows,
                paging, List.copyOf(sizes), sort, dir, List.copyOf(problems), error));
    }

    // ------------------------------------------------------------------

    private static boolean allowed(ReportDefinition r, Collection<String> authorities) {
        return authorities.contains("ROLE_" + r.requiredRole());
    }

    private List<Group> picker(String selected, Collection<String> authorities) {
        Map<String, List<Choice>> groups = new LinkedHashMap<>();
        for (ReportDefinition r : available(authorities)) {
            groups.computeIfAbsent(r.category(), k -> new ArrayList<>())
                    .add(new Choice(r.code(), r.name(), r.code().equals(selected)));
        }
        return groups.entrySet().stream().map(e -> new Group(e.getKey(), List.copyOf(e.getValue()))).toList();
    }

    private static List<Filter> filters(ReportDefinition report, Map<String, String> shown) {
        return report.params().stream().map(p -> {
            String value = shown.getOrDefault(p.key(), "");
            List<ReportPage.Option> options = p.options().stream()
                    .map(o -> new ReportPage.Option(o.value(), o.label(), o.value().equals(value))).toList();
            return new Filter(p.key(), ReportRequest.FILTER_PREFIX + p.key(), p.label(), p.type(), value, options,
                    p.placeholder(), p.maxLength());
        }).toList();
    }

    /** @return a message for the page, or null if valid */
    static String validate(Param p, String value) {
        return switch (p.type()) {
            case TEXT -> value.length() > p.maxLength()
                    ? "\"" + p.label() + "\" is too long (max " + p.maxLength() + " characters): ignored." : null;
            case SELECT -> p.options().stream().anyMatch(o -> o.value().equals(value))
                    ? null : "\"" + p.label() + "\" has an unknown value: ignored.";
            case DATE -> {
                try {
                    LocalDate.parse(value);
                    yield null;
                } catch (DateTimeParseException e) {
                    yield "\"" + p.label() + "\" is not a date (YYYY-MM-DD): ignored.";
                }
            }
        };
    }

    /** Dates and amounts read best newest/biggest first; names A→Z. */
    private static String defaultDir(Column c) {
        return switch (c.type()) {
            case TEXT, PILL -> "asc";
            default -> "desc";
        };
    }

    static List<Integer> pageNumbers(int page, int pages) {
        List<Integer> numbers = new ArrayList<>();
        numbers.add(1);
        IntStream.rangeClosed(Math.max(2, page - PAGE_WINDOW), Math.min(pages - 1, page + PAGE_WINDOW))
                .forEach(numbers::add);
        if (pages > 1) {
            numbers.add(pages);
        }
        return numbers;
    }

    private static int totalPages(long total, int size) {
        return (int) Math.min(Integer.MAX_VALUE, (total + size - 1) / size);
    }

    private static int offset(int page, int size) {
        long offset = (long) (page - 1) * size;
        return (int) Math.min(offset, Integer.MAX_VALUE);
    }

    private static int parseInt(String value, int fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(value.strip());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** /reports/{code}?f_..=..&size=..&sort=..&dir=..&page=.. (form-encoded, like the browser sends). */
    static String url(String code, Map<String, String> base, String sort, String dir, int page) {
        Map<String, String> q = new LinkedHashMap<>(base);
        q.put("sort", sort);
        q.put("dir", dir);
        if (page > 1) {
            q.put("page", String.valueOf(page));
        }
        return "/reports/" + URLEncoder.encode(code, StandardCharsets.UTF_8) + "?" + q.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }

    private String toJson(Map<String, String> applied) {
        ObjectNode node = json.createObjectNode();
        applied.forEach(node::put);
        return node.toString();
    }

    private JsonNode parse(String raw) {
        try {
            return raw == null ? json.createObjectNode() : json.readTree(raw);
        } catch (JacksonException e) {
            return json.createObjectNode();
        }
    }
}
