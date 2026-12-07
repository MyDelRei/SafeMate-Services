package com.aub.smd.report.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import org.hibernate.annotations.Immutable;

/** {@code rpt_report_column}. */
@Entity
@Immutable
@Table(name = "rpt_report_column")
public class ReportColumnEntity {

    @Id
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "report_id", nullable = false)
    private ReportEntity report;

    @Column(name = "column_key", nullable = false, length = 50)
    private String columnKey;

    @Column(name = "label", nullable = false, length = 100)
    private String label;

    @Column(name = "data_type", nullable = false, length = 20)
    private String dataType;

    @Column(name = "sort_key", length = 50)
    private String sortKey;

    @Column(name = "tone_key", length = 50)
    private String toneKey;

    @Column(name = "link_pattern", length = 200)
    private String linkPattern;

    @Column(name = "position", nullable = false)
    private int position;

    protected ReportColumnEntity() {
        // JPA
    }

    public String getColumnKey() {
        return columnKey;
    }

    public String getLabel() {
        return label;
    }

    public String getDataType() {
        return dataType;
    }

    public String getSortKey() {
        return sortKey;
    }

    public String getToneKey() {
        return toneKey;
    }

    public String getLinkPattern() {
        return linkPattern;
    }
}
