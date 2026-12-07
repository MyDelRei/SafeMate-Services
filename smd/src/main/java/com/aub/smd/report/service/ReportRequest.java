package com.aub.smd.report.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.util.MultiValueMap;

/**
 * What the browser asked for, as raw strings (validated by {@link ReportService}).
 *
 * @param filters filter values by param key (query parameters {@code f_<key>}); a present empty value = "no filter"
 */
public record ReportRequest(String page, String size, String sort, String dir, Map<String, String> filters) {

    /** Query parameter prefix for filters, so they never clash with page/size/sort/dir. */
    public static final String FILTER_PREFIX = "f_";

    public static ReportRequest from(MultiValueMap<String, String> query) {
        Map<String, String> filters = new LinkedHashMap<>();
        query.forEach((name, values) -> {
            if (name.startsWith(FILTER_PREFIX) && name.length() > FILTER_PREFIX.length()) {
                filters.put(name.substring(FILTER_PREFIX.length()), first(values));
            }
        });
        return new ReportRequest(query.getFirst("page"), query.getFirst("size"), query.getFirst("sort"),
                query.getFirst("dir"), filters);
    }

    private static String first(List<String> values) {
        return values == null || values.isEmpty() || values.getFirst() == null ? "" : values.getFirst();
    }
}
