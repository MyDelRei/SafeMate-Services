package com.aub.smd.ocr.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

/**
 * Entity ↔ real Postgres schema (jsonb, char(64), timestamptz). Needs the sma-dev DB,
 * like contextLoads. {@code @Transactional}: every test is rolled back, nothing stays in the DB.
 */
@SpringBootTest
@Transactional
class OcrUploadRepositoryTest {

    @Autowired
    OcrUploadRepository repository;

    @Autowired
    EntityManager em;

    @Test
    void roundTripsJsonbAndAllColumns() {
        Instant now = Instant.parse("2026-12-06T03:31:00Z");
        OcrUpload u = OcrUpload.pending("tg.png", "2026/12/06/x.png", "image/png", 412_000L, 1290, 1747,
                "a".repeat(64), "web", true, now);
        u = repository.save(u);
        u.markSuccess("ref-1", "{\"status\": 0, \"ref_id\": \"ref-1\", \"data\": {\"messages\": []}}", 1503, now);
        repository.saveAndFlush(u);
        em.clear();

        OcrUpload loaded = repository.findById(u.getId()).orElseThrow();

        assertThat(loaded.getStatus()).isEqualTo(OcrStatus.SUCCESS);
        assertThat(loaded.getSha256()).isEqualTo("a".repeat(64));
        assertThat(loaded.getWidthPx()).isEqualTo(1290);
        assertThat(loaded.isDetail()).isTrue();
        assertThat(loaded.getCreatedAt()).isEqualTo(now);
        assertThat(loaded.getResponseJson()).contains("\"ref_id\": \"ref-1\""); // stored as real jsonb
        Object type = em.createNativeQuery("select jsonb_typeof(response_json) from ocr_upload where id = :id")
                .setParameter("id", u.getId()).getSingleResult();
        assertThat(type).isEqualTo("object");
    }

    @Test
    void failedRowWithoutJson() {
        OcrUpload u = OcrUpload.pending("a.png", "p.png", "image/png", 1, null, null, "b".repeat(64), "mobile",
                false, Instant.now());
        u = repository.save(u);
        u.markFailed(null, "SML_UNAVAILABLE", "down", null, 5, Instant.now());
        repository.saveAndFlush(u);
        em.clear();

        OcrUpload loaded = repository.findById(u.getId()).orElseThrow();
        assertThat(loaded.getResponseJson()).isNull();
        assertThat(loaded.getErrorCode()).isEqualTo("SML_UNAVAILABLE");
        assertThat(loaded.getWidthPx()).isNull();
    }
}
