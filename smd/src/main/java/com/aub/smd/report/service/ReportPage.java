package com.aub.smd.report.service;

import java.util.List;

/**
 * Everything the Global Report page shows. Built entirely on the server: rows are already
 * filtered, sorted and paged by the database; every link (sort, page) is a ready URL.
 *
 * @param error message when the report could not run (rows empty), else null
 */
public record ReportPage(ReportDefinition report, List<Group> picker, List<Header> headers, List<Filter> filters,
                         List<List<Cell>> rows, Paging paging, List<Integer> pageSizes, String sort, String dir,
                         List<String> problems, String error) {

    /** Picker &lt;optgroup&gt;. */
    public record Group(String category, List<Choice> reports) {
    }

    public record Choice(String code, String name, boolean selected) {
    }

    /** @param sortUrl null if not sortable; @param sortedDir "asc"/"desc" when the table is sorted by it */
    public record Header(String label, String sortUrl, String sortedDir, boolean numeric) {
    }

    public record Filter(String key, String inputName, String label, ReportDefinition.ParamType type, String value,
                         List<Option> options, String placeholder, int maxLength) {
    }

    public record Option(String value, String label, boolean selected) {
    }

    /**
     * @param tone    PILL only: safe | warn | danger | neutral
     * @param link    SMD page or null
     * @param numeric right-aligned; @param nowrap kept on one line (dates, pills, numbers)
     */
    public record Cell(String text, String tone, String link, boolean numeric, boolean nowrap) {
    }

    /**
     * @param fromRow 1-based index of the first row shown (0 when empty)
     * @param links   page numbers around the current page; number null = gap ("…")
     */
    public record Paging(int page, int size, long totalRows, int totalPages, long fromRow, long toRow,
                         String firstUrl, String prevUrl, String nextUrl, String lastUrl, List<PageLink> links) {
    }

    public record PageLink(Integer number, String url, boolean current) {
    }
}
