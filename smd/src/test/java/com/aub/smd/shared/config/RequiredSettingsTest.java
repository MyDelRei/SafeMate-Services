package com.aub.smd.shared.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class RequiredSettingsTest {

    static MockEnvironment complete() {
        MockEnvironment env = new MockEnvironment();
        RequiredSettings.REQUIRED.forEach(k -> env.setProperty(k, "value"));
        RequiredSettings.PRESENT.forEach(k -> env.setProperty(k, "value"));
        return env;
    }

    @Test
    void completeFilePasses() {
        new RequiredSettings().postProcessEnvironment(complete(), null);
    }

    @Test
    void adminKeysMayBeEmptyButNotAbsent() {
        MockEnvironment env = complete();
        env.setProperty("SMD_ADMIN_PASSWORD", "");
        assertThat(RequiredSettings.missing(env)).isEmpty();
    }

    @Test
    void missingAndBlankKeysAreAllReportedWithoutValues() {
        MockEnvironment withoutDb = new MockEnvironment();
        RequiredSettings.REQUIRED.stream().filter(k -> !k.equals("DB_PASSWORD"))
                .forEach(k -> withoutDb.setProperty(k, k.equals("SML_PASSWORD") ? " " : "secret-value"));

        assertThatThrownBy(() -> new RequiredSettings().postProcessEnvironment(withoutDb, null))
                .isInstanceOfSatisfying(RequiredSettings.MissingSettingsException.class, e -> {
                    assertThat(e.keys()).containsExactly("DB_PASSWORD", "SML_PASSWORD",
                            "SMD_ADMIN_USERNAME", "SMD_ADMIN_PASSWORD");
                    assertThat(e.file()).isEqualTo("~/.safemate/smd.config");
                    assertThat(e.getMessage()).doesNotContain("secret-value");
                });
    }

    @Test
    void failureMessageNamesKeysAndFile() {
        var analysis = new MissingSettingsFailureAnalyzer().analyze(
                new RequiredSettings.MissingSettingsException(java.util.List.of("SML_PASSWORD"), "/x/smd.config"));
        assertThat(analysis.getDescription()).contains("SML_PASSWORD", "/x/smd.config");
        assertThat(analysis.getAction()).contains("CLAUDE.md §10");
    }
}
