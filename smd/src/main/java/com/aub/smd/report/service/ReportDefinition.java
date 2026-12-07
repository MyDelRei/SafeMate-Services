package com.aub.smd.report.service;

import java.util.List;
import java.util.Optional;

/**
 * A report from the catalog (rpt_report + its columns and filters), as plain values.
 *
 * @param procedureName database function that returns the rows (contract in V3__report.sql)
 */
public record ReportDefinition(String code, String name, String description, String category, String procedureName,
                               int defaultPageSize, int maxPageSize, String defaultSortKey, String defaultSortDir,
                               String requiredRole, List<Column> columns, List<Param> params) {

    public enum ColumnType { TEXT, NUMBER, DATETIME, DATE, BYTES, DURATION_MS, PILL }

    public enum ParamType { TEXT, SELECT, DATE }

    /** @param sortKey null = not sortable; @param toneKey PILL colour field; @param linkPattern e.g. /ml/ocr/{id} */
    public record Column(String key, String label, ColumnType type, String sortKey, String toneKey, String linkPattern) {

        public boolean sortable() {
            return sortKey != null;
        }

        public boolean numeric() {
            return type == ColumnType.NUMBER || type == ColumnType.BYTES || type == ColumnType.DURATION_MS;
        }
    }

    public record Option(String value, String label) {
    }

    public record Param(String key, String label, ParamType type, List<Option> options, String placeholder,
                        int maxLength, String defaultValue) {
    }

    public Optional<Column> columnBySortKey(String sortKey) {
        return columns.stream().filter(c -> c.sortKey() != null && c.sortKey().equals(sortKey)).findFirst();
    }
}
