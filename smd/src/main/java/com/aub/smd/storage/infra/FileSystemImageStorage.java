package com.aub.smd.storage.infra;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.aub.smd.storage.api.ImageFormat;
import com.aub.smd.storage.api.ImageStorage;
import com.aub.smd.storage.api.StorageException;
import com.aub.smd.storage.api.StoredFileNotFoundException;

/** Stores images under {@code <root>/yyyy/MM/dd/<uuid>.<ext>}. */
public class FileSystemImageStorage implements ImageStorage {

    private static final Logger log = LoggerFactory.getLogger(FileSystemImageStorage.class);
    private static final DateTimeFormatter DATE_DIRS = DateTimeFormatter.ofPattern("yyyy/MM/dd");

    private final Path root;
    private final Clock clock;

    public FileSystemImageStorage(Path root, Clock clock) {
        this.root = root.toAbsolutePath().normalize();
        this.clock = clock;
        log.info("Image storage root: {}", this.root);
    }

    @Override
    public String save(byte[] bytes, ImageFormat format) {
        if (bytes == null || bytes.length == 0) {
            throw new StorageException("Refusing to store an empty file");
        }
        String relative = LocalDate.now(clock).format(DATE_DIRS)
                + "/" + UUID.randomUUID() + "." + format.extension();
        Path target = resolveInsideRoot(relative);
        Path tmp = null;
        try {
            Files.createDirectories(target.getParent());
            // Write to a temp file first, then move: a crash never leaves a half-written image.
            tmp = Files.createTempFile(target.getParent(), ".upload-", ".tmp");
            Files.write(tmp, bytes);
            move(tmp, target);
            tmp = null;
        } catch (IOException e) {
            throw new StorageException("Could not store file " + relative, e);
        } finally {
            deleteQuietly(tmp);
        }
        log.debug("Stored image path={} sizeBytes={}", relative, bytes.length);
        return relative;
    }

    @Override
    public byte[] read(String storedPath) {
        Path file = resolveInsideRoot(storedPath);
        try {
            return Files.readAllBytes(file);
        } catch (NoSuchFileException e) {
            throw new StoredFileNotFoundException(storedPath);
        } catch (IOException e) {
            throw new StorageException("Could not read file " + storedPath, e);
        }
    }

    /** Rejects absolute paths and anything that would leave the root (e.g. {@code ../}). */
    private Path resolveInsideRoot(String relative) {
        if (relative == null || relative.isBlank()) {
            throw new StorageException("Stored path is empty");
        }
        Path candidate;
        try {
            candidate = Path.of(relative);
        } catch (RuntimeException e) {
            throw new StorageException("Invalid stored path: " + relative, e);
        }
        if (candidate.isAbsolute()) {
            throw new StorageException("Stored path must be relative: " + relative);
        }
        Path resolved = root.resolve(candidate).normalize();
        if (!resolved.startsWith(root) || resolved.equals(root)) {
            throw new StorageException("Stored path is outside the storage root: " + relative);
        }
        return resolved;
    }

    private static void move(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to);
        }
    }

    private static void deleteQuietly(Path tmp) {
        if (tmp == null) {
            return;
        }
        try {
            Files.deleteIfExists(tmp);
        } catch (IOException e) {
            log.warn("Could not delete temp file {}", tmp.getFileName());
        }
    }
}
