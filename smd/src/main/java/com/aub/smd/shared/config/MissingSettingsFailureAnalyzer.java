package com.aub.smd.shared.config;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;

/** Turns a missing setting into Boot's short "APPLICATION FAILED TO START" message instead of a stack trace. */
public class MissingSettingsFailureAnalyzer extends AbstractFailureAnalyzer<RequiredSettings.MissingSettingsException> {

    @Override
    protected FailureAnalysis analyze(Throwable root, RequiredSettings.MissingSettingsException e) {
        return new FailureAnalysis(
                "SMD settings are missing or empty: " + String.join(", ", e.keys()) + " (config file: " + e.file() + ").",
                "Add the keys to " + e.file() + " (key list: CLAUDE.md §10), "
                        + "or set them as environment variables. Then start again.",
                e);
    }
}
