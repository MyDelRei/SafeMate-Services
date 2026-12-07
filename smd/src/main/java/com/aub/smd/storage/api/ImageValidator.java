package com.aub.smd.storage.api;

import org.springframework.util.unit.DataSize;

import com.aub.smd.storage.infra.ImageDimensions;

/**
 * SMD-side upload checks (CLAUDE.md §5 step 1): not empty, not larger than the limit,
 * real PNG / JPEG / WEBP by magic bytes. Nothing else: e.g. the min-width rule belongs to SML.
 * <p>
 * Width/height are read from the header for display and the DB; if they cannot be read the
 * image is still accepted (SML decides whether it is readable).
 */
public class ImageValidator {

    private final DataSize maxFileSize;

    public ImageValidator(DataSize maxFileSize) {
        this.maxFileSize = maxFileSize;
    }

    public DataSize maxFileSize() {
        return maxFileSize;
    }

    public ImageInfo validate(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw new InvalidImageException(InvalidImageException.Code.EMPTY_FILE,
                    "The file is empty.");
        }
        if (bytes.length > maxFileSize.toBytes()) {
            throw new InvalidImageException(InvalidImageException.Code.IMG_TOO_LARGE,
                    "The file is larger than " + maxFileSize.toMegabytes() + " MB.");
        }
        ImageFormat format = ImageFormat.detect(bytes).orElseThrow(() -> new InvalidImageException(
                InvalidImageException.Code.UNSUPPORTED_FORMAT,
                "The file is not a PNG, JPEG or WEBP image."));

        int[] size = ImageDimensions.read(format, bytes);
        Integer width = size == null ? null : size[0];
        Integer height = size == null ? null : size[1];
        return new ImageInfo(format, bytes.length, width, height);
    }
}
