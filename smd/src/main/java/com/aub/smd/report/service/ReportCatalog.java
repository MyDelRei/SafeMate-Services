package com.aub.smd.report.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import com.aub.smd.report.service.ReportDefinition;
import com.aub.smd.report.service.ReportDefinition.Column;
import com.aub.smd.report.service.ReportDefinition.ColumnType;
import com.aub.smd.report.service.ReportDefinition.Option;
import com.aub.smd.report.service.ReportDefinition.Param;
import com.aub.smd.report.service.ReportDefinition.ParamType;
import com.aub.smd.report.domain.ReportEntity;
import com.aub.smd.report.domain.ReportEntityRepository;
import com.aub.smd.report.domain.ReportParamEntity;

/** Reads the report catalog (rpt_report*) into {@link ReportDefinition} values. */
@Component
public class ReportCatalog {

    private static final Logger log = LoggerFactory.getLogger(ReportCatalog.class);

    private final ReportEntityRepository repository;
    private final JsonMapper json;

    ReportCatalog(ReportEntityRepository repository, JsonMapper json) {
        this.repository = repository;
        this.json = json;
    }

    /** Enabled reports, in picker order. */
    @Transactional(readOnly = true)
    public List<ReportDefinition> enabled() {
        return repository.findByEnabledTrueOrderBySortOrderAscNameAsc().stream().map(this::toDefinition).toList();
    }

    @Transactional(readOnly = true)
    public Optional<ReportDefinition> enabled(String code) {
        return repository.findByCodeAndEnabledTrue(code).map(this::toDefinition);
    }

    private ReportDefinition toDefinition(ReportEntity e) {
        List<Column> columns = e.getColumns().stream()
                .map(c -> new Column(c.getColumnKey(), c.getLabel(), ColumnType.valueOf(c.getDataType()),
                        c.getSortKey(), c.getToneKey(), c.getLinkPattern()))
                .toList();
        List<Param> params = e.getParams().stream()
                .map(p -> new Param(p.getParamKey(), p.getLabel(), ParamType.valueOf(p.getParamType()),
                        options(e.getCode(), p), p.getPlaceholder(), p.getMaxLength(), p.getDefaultValue()))
                .toList();
        return new ReportDefinition(e.getCode(), e.getName(), e.getDescription(), e.getCategory(), e.getProcedureName(),
                e.getDefaultPageSize(), e.getMaxPageSize(), e.getDefaultSortKey(), e.getDefaultSortDir(),
                e.getRequiredRole(), columns, params);
    }

    private List<Option> options(String reportCode, ReportParamEntity p) {
        if (p.getOptions() == null) {
            return List.of();
        }
        try {
            List<Option> options = new ArrayList<>();
            for (JsonNode o : json.readTree(p.getOptions())) {
                String value = o.path("value").asString("");
                if (!value.isEmpty()) {
                    options.add(new Option(value, o.path("label").asString(value)));
                }
            }
            return List.copyOf(options);
        } catch (JacksonException ex) {
            log.warn("Report {} param {} has unreadable options", reportCode, p.getParamKey());
            return List.of();
        }
    }
}
