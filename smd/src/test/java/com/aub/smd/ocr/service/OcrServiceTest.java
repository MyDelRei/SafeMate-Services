package com.aub.smd.ocr.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.unit.DataSize;

import tools.jackson.databind.json.JsonMapper;

import com.aub.smd.sml.api.SmlClient;
import com.aub.smd.sml.api.OcrRequest;
import com.aub.smd.sml.api.OcrResponse;
import com.aub.smd.sml.api.OcrResult;
import com.aub.smd.storage.api.ImageFormat;
import com.aub.smd.storage.api.ImageStorage;
import com.aub.smd.storage.api.ImageValidator;
import com.aub.smd.storage.api.StorageException;
import com.aub.smd.storage.api.StoredFileNotFoundException;
import com.aub.smd.ocr.domain.OcrStatus;
import com.aub.smd.ocr.domain.OcrUpload;
import com.aub.smd.ocr.domain.OcrUploadRepository;
import com.aub.smd.ocr.web.OcrResultView;

/** CLAUDE.md §5 flow with storage, SML client and repository mocked. */
class OcrServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-06T03:31:00Z"), ZoneId.of("Asia/Phnom_Penh"));
    private static final String PATH = "2026/12/06/abc.png";
    private static final String SUCCESS_JSON = "{\"status\":0,\"ref_id\":\"ref-ok\",\"data\":{\"messages\":["
            + "{\"index\":0,\"side\":\"incoming\",\"text\":\"hi\",\"confidence\":0.9},"
            + "{\"index\":1,\"side\":\"outgoing\",\"text\":\"yo\",\"confidence\":0.8}],"
            + "\"meta\":{\"model\":\"anaksor-ocr 0.1.4 / 7b88e650\"}}}";

    private ImageStorage storage;
    private SmlClient sml;
    private OcrUploadRepository repository;
    private OcrService service;
    private byte[] png;
    /** Snapshot of every row state passed to save(), in order. */
    private final List<String> saves = new ArrayList<>();

    @BeforeEach
    void setUp() throws IOException {
        storage = mock(ImageStorage.class);
        sml = mock(SmlClient.class);
        repository = mock(OcrUploadRepository.class);
        JsonMapper json = JsonMapper.builder().build();
        service = new OcrService(new ImageValidator(DataSize.ofMegabytes(10)), storage, sml, repository, json, CLOCK);
        png = load("sample-321x123.png");

        when(storage.save(any(), any())).thenReturn(PATH);
        when(storage.read(PATH)).thenReturn(png);
        when(repository.save(any(OcrUpload.class))).thenAnswer(inv -> {
            OcrUpload u = inv.getArgument(0);
            if (u.getId() == null) {
                ReflectionTestUtils.setField(u, "id", 42L);
            }
            saves.add(u.getStatus() + "|" + u.getErrorCode() + "|" + (u.getResponseJson() != null));
            return u;
        });
    }

    // ---------- happy path and order ----------

    @Test
    void successFlowRunsInTheDocumentedOrder() {
        when(sml.ocr(any(), anyBoolean())).thenReturn(new OcrResult.Success(response(), SUCCESS_JSON, 1503));

        long id = service.upload("C:\\fakepath\\tg_forwarded_file.png", png, "web", true);

        assertThat(id).isEqualTo(42L);
        InOrder order = inOrder(storage, repository, sml);
        order.verify(storage).save(png, ImageFormat.PNG);              // 2. file first
        order.verify(repository).save(any(OcrUpload.class));           // 3. PENDING row
        order.verify(storage).read(PATH);                              // 4. base64 of the stored bytes
        order.verify(sml).ocr(any(), eq(true));                        // 5. SML
        order.verify(repository).save(any(OcrUpload.class));           // 6. update
        assertThat(saves).containsExactly("PENDING|null|false", "SUCCESS|null|true");
    }

    @Test
    void pendingRowHoldsFileFactsButNoImageData() {
        when(sml.ocr(any(), anyBoolean())).thenReturn(new OcrResult.Success(response(), SUCCESS_JSON, 1503));

        service.upload("C:\\fakepath\\tg_forwarded_file.png", png, "mobile", false);

        OcrUpload u = lastSaved();
        assertThat(u.getOriginalName()).isEqualTo("tg_forwarded_file.png"); // display name only
        assertThat(u.getStoredPath()).isEqualTo(PATH);
        assertThat(u.getContentType()).isEqualTo("image/png");
        assertThat(u.getSizeBytes()).isEqualTo(png.length);
        assertThat(u.getWidthPx()).isEqualTo(321);
        assertThat(u.getHeightPx()).isEqualTo(123);
        assertThat(u.getSha256()).hasSize(64).matches("[0-9a-f]{64}");
        assertThat(u.getSource()).isEqualTo("mobile");
        assertThat(u.isDetail()).isFalse();
        assertThat(u.getCreatedAt()).isEqualTo(CLOCK.instant());
        String base64 = Base64.getEncoder().encodeToString(png);
        assertThat(u.getResponseJson()).doesNotContain(base64);
        assertThat(u.getErrorMessage()).isNull();
    }

    @Test
    void sendsBase64OfStoredBytesWithSource() {
        when(sml.ocr(any(), anyBoolean())).thenReturn(new OcrResult.Success(response(), SUCCESS_JSON, 10));
        ArgumentCaptor<OcrRequest> request = ArgumentCaptor.forClass(OcrRequest.class);

        service.upload("a.png", png, "mobile", false);

        verify(sml).ocr(request.capture(), eq(false));
        assertThat(request.getValue().type()).isEqualTo("img");
        assertThat(request.getValue().source()).isEqualTo("mobile");
        assertThat(Base64.getDecoder().decode(request.getValue().req())).isEqualTo(png);
    }

    @Test
    void successRowGetsRefIdJsonAndDuration() {
        when(sml.ocr(any(), anyBoolean())).thenReturn(new OcrResult.Success(response(), SUCCESS_JSON, 1503));

        service.upload("a.png", png, "web", false);

        OcrUpload u = lastSaved();
        assertThat(u.getStatus()).isEqualTo(OcrStatus.SUCCESS);
        assertThat(u.getSmlRefId()).isEqualTo("ref-ok");
        assertThat(u.getResponseJson()).isEqualTo(SUCCESS_JSON);
        assertThat(u.getDurationMs()).isEqualTo(1503);
        assertThat(u.getErrorCode()).isNull();
    }

    // ---------- SML failures are recorded ----------

    @Test
    void smlErrorIsRecordedWithSmlCodeAndJson() {
        String raw = "{\"status\":-1,\"ref_id\":\"ref-err\",\"message\":\"Image is too small\",\"response_code\":\"IMG_TOO_SMALL\"}";
        when(sml.ocr(any(), anyBoolean())).thenReturn(
                new OcrResult.SmlError(422, "ref-err", "IMG_TOO_SMALL", "Image is too small", raw, 12));

        long id = service.upload("tiny.png", png, "web", false);

        assertThat(id).isEqualTo(42L);
        OcrUpload u = lastSaved();
        assertThat(u.getStatus()).isEqualTo(OcrStatus.FAILED);
        assertThat(u.getErrorCode()).isEqualTo("IMG_TOO_SMALL");
        assertThat(u.getErrorMessage()).isEqualTo("Image is too small");
        assertThat(u.getSmlRefId()).isEqualTo("ref-err");
        assertThat(u.getResponseJson()).isEqualTo(raw);
        assertThat(u.getDurationMs()).isEqualTo(12);
    }

    @Test
    void smlUnavailableIsRecordedWithoutJson() {
        when(sml.ocr(any(), anyBoolean())).thenReturn(
                new OcrResult.Unavailable(null, "Could not connect to SML at http://localhost:8000.", 3));

        service.upload("a.png", png, "web", false);

        OcrUpload u = lastSaved();
        assertThat(u.getStatus()).isEqualTo(OcrStatus.FAILED);
        assertThat(u.getErrorCode()).isEqualTo("SML_UNAVAILABLE");
        assertThat(u.getErrorMessage()).startsWith("Could not connect to SML");
        assertThat(u.getResponseJson()).isNull();
        assertThat(u.getSmlRefId()).isNull();
    }

    @Test
    void unexpectedErrorAfterInsertStillEndsTheRow() {
        when(sml.ocr(any(), anyBoolean())).thenThrow(new IllegalStateException("boom"));

        long id = service.upload("a.png", png, "web", false);

        assertThat(id).isEqualTo(42L);
        assertThat(saves).containsExactly("PENDING|null|false", "FAILED|SMD_ERROR|false");
    }

    @Test
    void storedFileMissingBeforeSmlEndsTheRow() {
        when(storage.read(PATH)).thenThrow(new StoredFileNotFoundException(PATH));

        service.upload("a.png", png, "web", false);

        verifyNoInteractions(sml);
        assertThat(saves).containsExactly("PENDING|null|false", "FAILED|SMD_ERROR|false");
    }

    // ---------- rejected before anything is stored ----------

    @Test
    void invalidImageStoresNothing() {
        assertThatThrownBy(() -> service.upload("x.png", "not an image".getBytes(), "web", false))
                .isInstanceOf(OcrUploadRejectedException.class)
                .hasMessage("The file is not a PNG, JPEG or WEBP image.")
                .extracting(e -> ((OcrUploadRejectedException) e).code()).isEqualTo("UNSUPPORTED_FORMAT");

        verifyNoInteractions(storage, sml, repository);
    }

    @Test
    void emptyFileStoresNothing() {
        assertThatThrownBy(() -> service.upload("x.png", new byte[0], "web", false))
                .extracting(e -> ((OcrUploadRejectedException) e).code()).isEqualTo("EMPTY_FILE");
        verifyNoInteractions(storage, sml, repository);
    }

    @Test
    void unknownSourceStoresNothing() {
        assertThatThrownBy(() -> service.upload("a.png", png, "telegram", false))
                .extracting(e -> ((OcrUploadRejectedException) e).code()).isEqualTo("INVALID_SOURCE");
        verifyNoInteractions(storage, sml, repository);
    }

    @Test
    void diskFailureStoresNoRowAndSkipsSml() {
        when(storage.save(any(), any())).thenThrow(new StorageException("disk full"));

        assertThatThrownBy(() -> service.upload("a.png", png, "web", false))
                .isInstanceOf(OcrUploadRejectedException.class)
                .hasMessage("The image could not be saved. Please try again.");

        verify(repository, never()).save(any());
        verifyNoInteractions(sml);
    }

    // ---------- reads ----------

    @Test
    void resultParsesStoredJson() {
        OcrUpload u = row(OcrStatus.SUCCESS, SUCCESS_JSON);
        when(repository.findById(42L)).thenReturn(Optional.of(u));

        OcrResultView view = service.result(42L).orElseThrow();

        assertThat(view.isSuccess()).isTrue();
        assertThat(view.data().messages()).hasSize(2);
        assertThat(view.modelLabel()).isEqualTo("anaksor-ocr 0.1.4");
        assertThat(view.formatLabel()).isEqualTo("PNG");
    }

    @Test
    void resultOfFailedUploadHasNoData() {
        when(repository.findById(42L)).thenReturn(Optional.of(row(OcrStatus.FAILED, null)));

        assertThat(service.result(42L).orElseThrow().data()).isNull();
    }

    @Test
    void rawJsonIsPrettyPrinted() {
        when(repository.findById(42L)).thenReturn(Optional.of(row(OcrStatus.SUCCESS, SUCCESS_JSON)));

        assertThat(service.rawJson(42L)).hasValueSatisfying(s -> assertThat(s).contains("\n").contains("\"ref_id\""));
    }

    @Test
    void rawJsonIsEmptyWhenSmlNeverAnswered() {
        when(repository.findById(42L)).thenReturn(Optional.of(row(OcrStatus.FAILED, null)));

        assertThat(service.rawJson(42L)).isEmpty();
    }

    @Test
    void imageIsEmptyWhenFileIsGone() {
        when(repository.findById(42L)).thenReturn(Optional.of(row(OcrStatus.SUCCESS, SUCCESS_JSON)));
        when(storage.read(PATH)).thenThrow(new StoredFileNotFoundException(PATH));

        assertThat(service.image(42L)).isEmpty();
    }

    @Test
    void imageUsesStoredContentType() {
        when(repository.findById(42L)).thenReturn(Optional.of(row(OcrStatus.SUCCESS, SUCCESS_JSON)));

        OcrImage image = service.image(42L).orElseThrow();

        assertThat(image.contentType()).isEqualTo("image/png");
        assertThat(image.bytes()).isEqualTo(png);
    }

    // ---------- helpers ----------

    private OcrUpload lastSaved() {
        ArgumentCaptor<OcrUpload> captor = ArgumentCaptor.forClass(OcrUpload.class);
        verify(repository, org.mockito.Mockito.atLeastOnce()).save(captor.capture());
        return captor.getValue();
    }

    private OcrUpload row(OcrStatus status, String json) {
        OcrUpload u = OcrUpload.pending("a.png", PATH, "image/png", 445, 321, 123, "0".repeat(64), "web", false,
                CLOCK.instant());
        ReflectionTestUtils.setField(u, "id", 42L);
        if (status == OcrStatus.SUCCESS) {
            u.markSuccess("ref-ok", json, 1503, CLOCK.instant());
        } else if (status == OcrStatus.FAILED) {
            u.markFailed(null, "SML_UNAVAILABLE", "down", json, 3, CLOCK.instant());
        }
        return u;
    }

    private static OcrResponse response() {
        return new OcrResponse(0, "ref-ok", null);
    }

    private static byte[] load(String name) throws IOException {
        try (InputStream in = OcrServiceTest.class.getResourceAsStream("/images/" + name)) {
            return in.readAllBytes();
        }
    }
}
