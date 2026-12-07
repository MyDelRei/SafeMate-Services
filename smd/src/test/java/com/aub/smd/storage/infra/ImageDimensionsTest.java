package com.aub.smd.storage.infra;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.aub.smd.storage.api.ImageFormat;

/** Broken headers must give {@code null}, never an exception. Real files are covered in ImageValidatorTest. */
class ImageDimensionsTest {

    @Test
    void pngWithoutIhdrChunk() {
        byte[] b = new byte[24];
        b[12] = 'X';
        assertThat(ImageDimensions.read(ImageFormat.PNG, b)).isNull();
    }

    @Test
    void pngWithZeroWidth() {
        byte[] b = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n',
                0, 0, 0, 13, 'I', 'H', 'D', 'R', 0, 0, 0, 0, 0, 0, 0, 5};
        assertThat(ImageDimensions.read(ImageFormat.PNG, b)).isNull();
    }

    @Test
    void jpegThatEndsBeforeAFrameHeader() {
        byte[] b = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xD9};
        assertThat(ImageDimensions.read(ImageFormat.JPEG, b)).isNull();
    }

    @Test
    void jpegWithGarbageAfterSoi() {
        byte[] b = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x12, 0x34, 0x56, 0x78};
        assertThat(ImageDimensions.read(ImageFormat.JPEG, b)).isNull();
    }

    @Test
    void jpegSkipsHuffmanTableMarkerThatLooksLikeSof() {
        // FF C4 (DHT) is in the SOF range but is not a frame header; FF C0 after it is.
        byte[] b = {
                (byte) 0xFF, (byte) 0xD8,
                (byte) 0xFF, (byte) 0xC4, 0, 4, 1, 2,
                (byte) 0xFF, (byte) 0xC0, 0, 11, 8, 0, 50, 0, 100, 3, 0, 0, 0
        };
        assertThat(ImageDimensions.read(ImageFormat.JPEG, b)).containsExactly(100, 50);
    }

    @Test
    void webpTruncatedHeader() {
        byte[] b = "RIFF\0\0\0\0WEBPVP8X".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        assertThat(ImageDimensions.read(ImageFormat.WEBP, b)).isNull();
    }

    @Test
    void webpUnknownChunk() {
        byte[] b = "RIFF\0\0\0\0WEBPABCD0000000000000000".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        assertThat(ImageDimensions.read(ImageFormat.WEBP, b)).isNull();
    }
}
