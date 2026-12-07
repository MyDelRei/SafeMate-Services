package com.aub.smd.report.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/** Safety of the function call, against the real DB. */
@SpringBootTest
class ReportExecutorTest {

    @Autowired ReportExecutor executor;
    @Autowired JdbcTemplate jdbc;

    @Test
    void rejectsNamesThatAreNotPlainIdentifiers() {
        for (String name : new String[] {"rpt_x; DROP TABLE bo_user", "public.rpt_ocr_uploads", "Rpt", "", "a\"b"}) {
            assertThatThrownBy(() -> executor.run(name, "{}", "id", "asc", 1, 0))
                    .isInstanceOf(ReportUnavailableException.class).hasMessageContaining("invalid");
        }
    }

    @Test
    void rejectsMissingFunction() {
        assertThatThrownBy(() -> executor.run("rpt_does_not_exist", "{}", "id", "asc", 1, 0))
                .isInstanceOf(ReportUnavailableException.class).hasMessageContaining("not found");
    }

    @Test
    void runsTheCatalogFunction() {
        ReportExecutor.Result r = executor.run("rpt_ocr_uploads", "{}", "id", "desc", 1, 0);
        assertThat(r.rows().size()).isLessThanOrEqualTo(1);
    }

    @Test
    void reportFunctionsCannotWrite() {
        jdbc.execute("""
                CREATE OR REPLACE FUNCTION rpt_it_writer(p jsonb, s text, d text, l int, o int)
                RETURNS TABLE (total_count bigint, row_data jsonb) LANGUAGE plpgsql AS $$
                BEGIN
                    UPDATE ocr_upload SET updated_at = updated_at WHERE false;
                    RETURN;
                END $$""");
        try {
            assertThatThrownBy(() -> executor.run("rpt_it_writer", "{}", "id", "asc", 1, 0))
                    .isInstanceOf(ReportUnavailableException.class)
                    .rootCause().hasMessageContaining("read-only transaction");
        } finally {
            jdbc.execute("DROP FUNCTION rpt_it_writer(jsonb, text, text, int, int)");
        }
    }
}
