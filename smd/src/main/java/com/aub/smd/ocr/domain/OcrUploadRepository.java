package com.aub.smd.ocr.domain;

import org.springframework.data.jpa.repository.JpaRepository;

public interface OcrUploadRepository extends JpaRepository<OcrUpload, Long> {
    // Listing, filters and paging: Global Report "ocr-uploads" (rpt_ocr_uploads, Flyway V3).
}
