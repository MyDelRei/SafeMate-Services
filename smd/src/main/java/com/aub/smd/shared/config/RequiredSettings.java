package com.aub.smd.shared.config;

import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * Stops startup when a key of the SMD config file (~/.safemate/smd.config, CLAUDE.md §10) is missing or empty.
 * <p>
 * Needed because Spring keeps an unresolved {@code ${KEY}} as literal text when binding settings: without this
 * check a missing SML_PASSWORD would be sent to SML as the string "${SML_PASSWORD}".
 * Runs right after the config file is loaded (registered in META-INF/spring.factories). Never prints values.
 */
public class RequiredSettings implements EnvironmentPostProcessor, Ordered {

    /** Must be present and not empty. */
    static final List<String> REQUIRED = List.of(
            "DB_URL", "DB_USER", "DB_PASSWORD",
            "SML_BASE_URL", "SML_USERNAME", "SML_PASSWORD",
            "SMD_STORAGE_ROOT", "SMD_COOKIE_SECURE");

    /** Must be present; may be empty (the first admin is only created once, then the password can be removed). */
    static final List<String> PRESENT = List.of("SMD_ADMIN_USERNAME", "SMD_ADMIN_PASSWORD");

    static final String DEFAULT_FILE = "~/.safemate/smd.config";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        List<String> missing = missing(environment);
        if (!missing.isEmpty()) {
            throw new MissingSettingsException(missing, environment.getProperty("SMD_CONFIG", DEFAULT_FILE));
        }
    }

    static List<String> missing(ConfigurableEnvironment environment) {
        List<String> missing = new ArrayList<>();
        for (String key : REQUIRED) {
            String value = environment.getProperty(key);
            if (value == null || value.isBlank()) {
                missing.add(key);
            }
        }
        for (String key : PRESENT) {
            if (!environment.containsProperty(key)) {
                missing.add(key);
            }
        }
        return missing;
    }

    /** After ConfigDataEnvironmentPostProcessor, so the imported file is already loaded. */
    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }

    /** Lists key names only, never values. */
    public static class MissingSettingsException extends RuntimeException {

        private final List<String> keys;
        private final String file;

        public MissingSettingsException(List<String> keys, String file) {
            super("Missing settings " + keys + " in " + file);
            this.keys = List.copyOf(keys);
            this.file = file;
        }

        public List<String> keys() {
            return keys;
        }

        public String file() {
            return file;
        }
    }
}
