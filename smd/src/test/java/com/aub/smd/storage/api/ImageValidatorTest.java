package com.aub.smd.storage.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.util.unit.DataSize;

import com.aub.smd.storage.api.InvalidImageException.Code;

class ImageValidatorTest {

    private final ImageValidator validator = new ImageValidator(DataSize.ofMegabytes(10));

    @ParameterizedTest
    @CsvSource({
            "sample-321x123.png,             PNG",
            "sample-321x123.jpg,             JPEG",
            "sample-321x123-progressive.jpg, JPEG",
            "sample-321x123-lossy.webp,      WEBP",
            "sample-321x123-lossless.webp,   WEBP",
            "sample-321x123-extended.webp,   WEBP",
    })
    void acceptsRealImagesAndReadsTheirSize(String file, ImageFormat expected) throws IOException {
        byte[] bytes = load(file);

        ImageInfo info = validator.validate(bytes);

        assertThat(info.format()).isEqualTo(expected);
        assertThat(info.sizeBytes()).isEqualTo(bytes.length);
        assertThat(info.widthPx()).isEqualTo(321);
        assertThat(info.heightPx()).isEqualTo(123);
    }

    @Test
    void rejectsNullAndEmpty() {
        assertCode(null, Code.EMPTY_FILE);
        assertCode(new byte[0], Code.EMPTY_FILE);
    }

    @Test
    void rejectsFileOverTheLimit() {
        byte[] png = new byte[(int) DataSize.ofMegabytes(10).toBytes() + 1];
        System.arraycopy(pngSignature(), 0, png, 0, 8);
        assertCode(png, Code.IMG_TOO_LARGE);
    }

    @Test
    void acceptsFileExactlyAtTheLimit() {
        byte[] png = new byte[(int) DataSize.ofMegabytes(10).toBytes()];
        System.arraycopy(pngSignature(), 0, png, 0, 8);
        assertThat(validator.validate(png).format()).isEqualTo(ImageFormat.PNG);
    }

    @Test
    void rejectsTextFileEvenIfNamedPng() {
        // Content-Type and file name are never trusted: only the bytes count.
        assertCode("hello, I am not an image".getBytes(StandardCharsets.UTF_8), Code.UNSUPPORTED_FORMAT);
    }

    @Test
    void rejectsOtherImageFormats() {
        assertCode("GIF89a........".getBytes(StandardCharsets.US_ASCII), Code.UNSUPPORTED_FORMAT);
        assertCode(new byte[]{'B', 'M', 0, 0, 0, 0, 0, 0}, Code.UNSUPPORTED_FORMAT);
        // RIFF container that is not WEBP (a WAV file)
        assertCode("RIFF\0\0\0\0WAVEfmt ".getBytes(StandardCharsets.US_ASCII), Code.UNSUPPORTED_FORMAT);
    }

    @Test
    void rejectsFilesShorterThanAnyMagic() {
        assertCode(new byte[]{(byte) 0x89, 'P'}, Code.UNSUPPORTED_FORMAT);
    }

    @Test
    void truncatedImageWithValidMagicIsAcceptedWithoutSize() throws IOException {
        // Decided rule: SMD checks magic bytes only; SML judges whether the image is readable.
        byte[] truncated = Arrays.copyOf(load("sample-321x123.png"), 14);

        ImageInfo info = validator.validate(truncated);

        assertThat(info.format()).isEqualTo(ImageFormat.PNG);
        assertThat(info.widthPx()).isNull();
        assertThat(info.heightPx()).isNull();
    }

    @Test
    void smallImagesAreNotRejectedBySmd() {
        // The 200 px minimum belongs to SML (IMG_TOO_SMALL), not SMD.
        byte[] tinyPng = Arrays.copyOf(pngSignature(), 24);
        byte[] ihdr = {0, 0, 0, 13, 'I', 'H', 'D', 'R', 0, 0, 0, 10, 0, 0, 0, 10};
        System.arraycopy(ihdr, 0, tinyPng, 8, ihdr.length);

        ImageInfo info = validator.validate(tinyPng);

        assertThat(info.widthPx()).isEqualTo(10);
        assertThat(info.heightPx()).isEqualTo(10);
    }

    @Test
    void errorMessagesAreSafeToShow() {
        assertThatThrownBy(() -> validator.validate("x".getBytes(StandardCharsets.UTF_8)))
                .hasMessage("The file is not a PNG, JPEG or WEBP image.");
        assertThatThrownBy(() -> validator.validate(new byte[0]))
                .hasMessage("The file is empty.");
    }

    @Test
    void contentTypesAndExtensions() {
        assertThat(ImageFormat.PNG.contentType()).isEqualTo("image/png");
        assertThat(ImageFormat.JPEG.contentType()).isEqualTo("image/jpeg");
        assertThat(ImageFormat.WEBP.contentType()).isEqualTo("image/webp");
        assertThat(ImageFormat.JPEG.extension()).isEqualTo("jpg");
    }

    private void assertCode(byte[] bytes, Code code) {
        assertThatThrownBy(() -> validator.validate(bytes))
                .isInstanceOf(InvalidImageException.class)
                .extracting(e -> ((InvalidImageException) e).code())
                .isEqualTo(code);
    }

    private static byte[] pngSignature() {
        return new byte[]{(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
    }

    static byte[] load(String name) throws IOException {
        try (InputStream in = ImageValidatorTest.class.getResourceAsStream("/images/" + name)) {
            assertThat(in).as("test image " + name).isNotNull();
            return in.readAllBytes();
        }
    }
}
