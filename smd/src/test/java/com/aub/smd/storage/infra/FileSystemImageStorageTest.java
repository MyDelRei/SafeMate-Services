package com.aub.smd.storage.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.aub.smd.storage.api.ImageFormat;
import com.aub.smd.storage.api.StorageException;
import com.aub.smd.storage.api.StoredFileNotFoundException;

class FileSystemImageStorageTest {

    private static final byte[] BYTES = {1, 2, 3, 4, 5};
    // 2026-12-05 23:30 UTC is already 2026-12-06 in Phnom Penh: the folder follows the clock's zone.
    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-12-05T23:30:00Z"), ZoneId.of("Asia/Phnom_Penh"));

    @TempDir
    Path tmp;

    private Path root;
    private FileSystemImageStorage storage;

    @BeforeEach
    void setUp() {
        root = tmp.resolve("uploads"); // does not exist yet: save must create it
        storage = new FileSystemImageStorage(root, CLOCK);
    }

    @Test
    void savesUnderDateFolderWithUuidName() throws IOException {
        String path = storage.save(BYTES, ImageFormat.PNG);

        assertThat(path).matches("2026/12/06/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.png");
        assertThat(Files.readAllBytes(root.resolve(path))).isEqualTo(BYTES);
    }

    @Test
    void usesTheFormatExtension() {
        assertThat(storage.save(BYTES, ImageFormat.JPEG)).endsWith(".jpg");
        assertThat(storage.save(BYTES, ImageFormat.WEBP)).endsWith(".webp");
    }

    @Test
    void everySaveGetsANewFile() {
        assertThat(storage.save(BYTES, ImageFormat.PNG)).isNotEqualTo(storage.save(BYTES, ImageFormat.PNG));
    }

    @Test
    void leavesNoTempFilesBehind() throws IOException {
        storage.save(BYTES, ImageFormat.PNG);

        try (Stream<Path> files = Files.walk(root)) {
            assertThat(files.filter(Files::isRegularFile).map(p -> p.getFileName().toString()))
                    .singleElement().asString().doesNotStartWith(".upload-");
        }
    }

    @Test
    void readReturnsWhatWasSaved() {
        String path = storage.save(BYTES, ImageFormat.PNG);
        assertThat(storage.read(path)).isEqualTo(BYTES);
    }

    @Test
    void readMissingFile() {
        assertThatThrownBy(() -> storage.read("2026/12/06/missing.png"))
                .isInstanceOf(StoredFileNotFoundException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"../secret.txt", "2026/../../secret.txt", "", " ", "."})
    void readRejectsPathsOutsideTheRoot(String path) throws IOException {
        Files.writeString(tmp.resolve("secret.txt"), "secret");

        assertThatThrownBy(() -> storage.read(path))
                .isInstanceOf(StorageException.class)
                .isNotInstanceOf(StoredFileNotFoundException.class);
    }

    @Test
    void readRejectsAbsolutePaths() throws IOException {
        Path outside = Files.writeString(tmp.resolve("secret.txt"), "secret");

        assertThatThrownBy(() -> storage.read(outside.toString()))
                .isInstanceOf(StorageException.class)
                .hasMessageContaining("must be relative");
    }

    @Test
    void refusesEmptyFiles() {
        assertThatThrownBy(() -> storage.save(new byte[0], ImageFormat.PNG))
                .isInstanceOf(StorageException.class);
    }

    @Test
    void writeFailureIsAStorageException() throws IOException {
        Path rootIsAFile = Files.writeString(tmp.resolve("not-a-dir"), "x");
        FileSystemImageStorage broken = new FileSystemImageStorage(rootIsAFile, CLOCK);

        assertThatThrownBy(() -> broken.save(BYTES, ImageFormat.PNG))
                .isInstanceOf(StorageException.class)
                .hasMessageStartingWith("Could not store file 2026/12/06/");
    }
}
