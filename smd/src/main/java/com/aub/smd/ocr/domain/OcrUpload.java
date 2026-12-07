package com.aub.smd.ocr.domain;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.ColumnTransformer;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * One uploaded image and its SML outcome ({@code ocr_upload}, Flyway V1).
 * Never holds base64 or image bytes (CLAUDE.md §5).
 */
@Entity
@Table(name = "ocr_upload")
public class OcrUpload {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Display only: never used in a path. */
    @Column(name = "original_name", nullable = false, length = 255)
    private String originalName;

    /** Relative to the storage root, e.g. 2026/12/06/&lt;uuid&gt;.png. */
    @Column(name = "stored_path", nullable = false, columnDefinition = "text")
    private String storedPath;

    @Column(name = "content_type", nullable = false, length = 50)
    private String contentType;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Column(name = "width_px")
    private Integer widthPx;

    @Column(name = "height_px")
    private Integer heightPx;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "sha256", nullable = false, length = 64)
    private String sha256;

    @Column(name = "source", nullable = false, length = 20)
    private String source;

    @Column(name = "detail", nullable = false)
    private boolean detail;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private OcrStatus status;

    @Column(name = "sml_ref_id", length = 64)
    private String smlRefId;

    @Column(name = "error_code", length = 50)
    private String errorCode;

    @Column(name = "error_message", columnDefinition = "text")
    private String errorMessage;

    /** The SML body exactly as received; the cast lets a plain string go into JSONB. */
    @ColumnTransformer(write = "?::jsonb")
    @Column(name = "response_json", columnDefinition = "jsonb")
    private String responseJson;

    @Column(name = "duration_ms")
    private Integer durationMs;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected OcrUpload() {
        // JPA
    }

    /** A new row in status PENDING (CLAUDE.md §5 step 3). */
    public static OcrUpload pending(String originalName, String storedPath, String contentType, long sizeBytes,
                                    Integer widthPx, Integer heightPx, String sha256, String source,
                                    boolean detail, Instant now) {
        OcrUpload u = new OcrUpload();
        u.originalName = originalName;
        u.storedPath = storedPath;
        u.contentType = contentType;
        u.sizeBytes = sizeBytes;
        u.widthPx = widthPx;
        u.heightPx = heightPx;
        u.sha256 = sha256;
        u.source = source;
        u.detail = detail;
        u.status = OcrStatus.PENDING;
        u.createdAt = now;
        u.updatedAt = now;
        return u;
    }

    public void markSuccess(String smlRefId, String responseJson, long durationMs, Instant now) {
        this.status = OcrStatus.SUCCESS;
        this.smlRefId = smlRefId;
        this.responseJson = responseJson;
        this.errorCode = null;
        this.errorMessage = null;
        this.durationMs = toInt(durationMs);
        this.updatedAt = now;
    }

    public void markFailed(String smlRefId, String errorCode, String errorMessage, String responseJson,
                    long durationMs, Instant now) {
        this.status = OcrStatus.FAILED;
        this.smlRefId = smlRefId;
        this.errorCode = errorCode;
        this.errorMessage = errorMessage;
        this.responseJson = responseJson;
        this.durationMs = toInt(durationMs);
        this.updatedAt = now;
    }

    private static int toInt(long ms) {
        return (int) Math.min(ms, Integer.MAX_VALUE);
    }

    public Long getId() {
        return id;
    }

    public String getOriginalName() {
        return originalName;
    }

    public String getStoredPath() {
        return storedPath;
    }

    public String getContentType() {
        return contentType;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public Integer getWidthPx() {
        return widthPx;
    }

    public Integer getHeightPx() {
        return heightPx;
    }

    public String getSha256() {
        return sha256;
    }

    public String getSource() {
        return source;
    }

    public boolean isDetail() {
        return detail;
    }

    public OcrStatus getStatus() {
        return status;
    }

    public String getSmlRefId() {
        return smlRefId;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public String getResponseJson() {
        return responseJson;
    }

    public Integer getDurationMs() {
        return durationMs;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
