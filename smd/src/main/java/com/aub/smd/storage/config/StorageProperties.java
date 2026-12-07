package com.aub.smd.storage.config;

import java.nio.file.Path;

import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

/**
 * {@code smd.storage.*} settings.
 *
 * @param root        folder for uploaded images
 * @param maxFileSize largest accepted upload (keep in line with spring.servlet.multipart.max-file-size)
 */
@Validated
@ConfigurationProperties("smd.storage")
public record StorageProperties(@NotNull Path root, @NotNull DataSize maxFileSize) {
}
