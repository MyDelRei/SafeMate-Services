package com.aub.smd.report.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import org.hibernate.annotations.Immutable;

/** {@code rpt_report_param}. */
@Entity
@Immutable
@Table(name = "rpt_report_param")
public class ReportParamEntity {

    @Id
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "report_id", nullable = false)
    private ReportEntity report;

    @Column(name = "param_key", nullable = false, length = 50)
    private String paramKey;

    @Column(name = "label", nullable = false, length = 100)
    private String label;

    @Column(name = "param_type", nullable = false, length = 20)
    private String paramType;

    /** SELECT only: [{"value": "...", "label": "..."}]. */
    @Column(name = "options", columnDefinition = "jsonb")
    private String options;

    @Column(name = "placeholder", length = 100)
    private String placeholder;

    @Column(name = "max_length", nullable = false)
    private int maxLength;

    @Column(name = "default_value", length = 100)
    private String defaultValue;

    @Column(name = "position", nullable = false)
    private int position;

    protected ReportParamEntity() {
        // JPA
    }

    public String getParamKey() {
        return paramKey;
    }

    public String getLabel() {
        return label;
    }

    public String getParamType() {
        return paramType;
    }

    public String getOptions() {
        return options;
    }

    public String getPlaceholder() {
        return placeholder;
    }

    public int getMaxLength() {
        return maxLength;
    }

    public String getDefaultValue() {
        return defaultValue;
    }
}
