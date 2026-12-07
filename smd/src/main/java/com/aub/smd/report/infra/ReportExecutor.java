package com.aub.smd.report.infra;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import javax.sql.DataSource;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import com.aub.smd.report.config.ReportProperties;

/**
 * Calls a report function (contract in V3__report.sql). The function name comes from the catalog,
 * is checked against a strict pattern and must exist with the exact signature before it is called.
 * Runs in a READ ONLY transaction with a query timeout.
 */
@Component
@EnableConfigurationProperties(ReportProperties.class)
public class ReportExecutor {

    static final String SIGNATURE = "(jsonb,text,text,integer,integer)";
    private static final Pattern NAME = Pattern.compile("^[a-z_][a-z0-9_]{0,62}$");

    /** One page of rows: each row is the function's row_data as JSON text. */
    public record Result(long totalCount, List<String> rows) {
    }

    private final JdbcTemplate jdbc;

    ReportExecutor(DataSource dataSource, ReportProperties properties) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.jdbc.setQueryTimeout((int) Math.max(1, properties.queryTimeout().toSeconds()));
    }

    /**
     * @throws ReportUnavailableException the function name is invalid or missing, or the call failed
     */
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW) // own read-only tx, never a caller's
    public Result run(String procedureName, String paramsJson, String sort, String dir, int limit, int offset) {
        if (procedureName == null || !NAME.matcher(procedureName).matches()) {
            throw new ReportUnavailableException("invalid procedure name");
        }
        try {
            jdbc.execute("SET TRANSACTION READ ONLY");
            Boolean exists = jdbc.queryForObject("SELECT to_regprocedure(?) IS NOT NULL", Boolean.class,
                    procedureName + SIGNATURE);
            if (!Boolean.TRUE.equals(exists)) {
                throw new ReportUnavailableException("procedure not found: " + procedureName + SIGNATURE);
            }
            long[] total = {0};
            List<String> rows = new ArrayList<>();
            // Safe to concatenate: name matched NAME and exists; all values are bind parameters.
            jdbc.query("SELECT total_count, row_data::text FROM \"" + procedureName + "\"(?::jsonb, ?, ?, ?, ?)",
                    rs -> {
                        total[0] = rs.getLong(1);
                        rows.add(rs.getString(2));
                    },
                    paramsJson, sort, dir, limit, offset);
            return new Result(total[0], List.copyOf(rows));
        } catch (ReportUnavailableException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ReportUnavailableException(e.getClass().getSimpleName(), e);
        }
    }
}
