package com.aub.smd.ocr.service;

/** A stored upload, for {@code GET /ml/ocr/{id}/image}. */
public record OcrImage(byte[] bytes, String contentType) {
}
