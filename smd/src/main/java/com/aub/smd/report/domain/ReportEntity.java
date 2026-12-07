package com.aub.smd.report.domain;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;

import org.hibernate.annotations.Immutable;

/** A report in the catalog ({@code rpt_report}, Flyway V3). Read only: reports are added by migrations. */
@Entity
@Immutable
@Table(name = "rpt_report")
public class ReportEntity {

    @Id
    private Long id;

    @Column(name = "code", nullable = false, length = 50)
    private String code;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "description", length = 500)
    private String description;

    @Column(name = "category", nullable = false, length = 50)
    private String category;

    @Column(name = "procedure_name", nullable = false, length = 63)
    private String procedureName;

    @Column(name = "default_page_size", nullable = false)
    private int defaultPageSize;

    @Column(name = "max_page_size", nullable = false)
    private int maxPageSize;

    @Column(name = "default_sort_key", nullable = false, length = 50)
    private String defaultSortKey;

    @Column(name = "default_sort_dir", nullable = false, length = 4)
    private String defaultSortDir;

    @Column(name = "required_role", nullable = false, length = 20)
    private String requiredRole;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @OneToMany(mappedBy = "report")
    @OrderBy("position ASC")
    private List<ReportColumnEntity> columns = new ArrayList<>();

    @OneToMany(mappedBy = "report")
    @OrderBy("position ASC")
    private List<ReportParamEntity> params = new ArrayList<>();

    protected ReportEntity() {
        // JPA
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public String getCategory() {
        return category;
    }

    public String getProcedureName() {
        return procedureName;
    }

    public int getDefaultPageSize() {
        return defaultPageSize;
    }

    public int getMaxPageSize() {
        return maxPageSize;
    }

    public String getDefaultSortKey() {
        return defaultSortKey;
    }

    public String getDefaultSortDir() {
        return defaultSortDir;
    }

    public String getRequiredRole() {
        return requiredRole;
    }

    public List<ReportColumnEntity> getColumns() {
        return columns;
    }

    public List<ReportParamEntity> getParams() {
        return params;
    }
}
