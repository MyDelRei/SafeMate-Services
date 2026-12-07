package com.aub.smd.storage.api;

/**
 * Result of a successful validation.
 *
 * @param format    detected from magic bytes
 * @param sizeBytes file size
 * @param widthPx   from the image header; {@code null} if the header could not be read
 * @param heightPx  from the image header; {@code null} if the header could not be read
 */
public record ImageInfo(ImageFormat format, long sizeBytes, Integer widthPx, Integer heightPx) {
}
