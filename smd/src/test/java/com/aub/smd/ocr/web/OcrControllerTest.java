package com.aub.smd.ocr.web;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.util.unit.DataSize;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import tools.jackson.databind.json.JsonMapper;

import com.aub.smd.sml.api.OcrResponse;
import com.aub.smd.ocr.domain.OcrUpload;
import com.aub.smd.ocr.service.OcrImage;
import com.aub.smd.ocr.service.OcrService;
import com.aub.smd.ocr.service.OcrUploadRejectedException;

@WebMvcTest(OcrController.class)
@WithMockUser(username = "admin", roles = "ADMIN")
class OcrControllerTest {

    private static final Instant NOW = Instant.parse("2026-12-06T03:31:00Z");
    private static final String SUCCESS_JSON = """
            {"status":0,"ref_id":"a90887c6-fd52-46e2-a28b-b8987b4bf25f","data":{
              "messages":[
                {"index":0,"side":"outgoing","text":"i will check more with my team","confidence":0.95},
                {"index":1,"side":"incoming","text":"<script>alert(1)</script>","quote":"hm let's ask","forwarded":true,"confidence":0.98}],
              "textForModel":"okie bong\\n[FILE]","textForModelSource":"incoming",
              "urls":[{"raw":"bit.ly/x","url":"https://bit.ly/x","domain":"bit.ly","validTld":false,"messageIndex":1}],
              "files":[{"name":"260120_STA_EM...ACCOUNT.docx.z","extension":".z","doubleExtension":true,"nameTruncated":true,"size":"22.1 MB","messageIndex":1}],
              "signals":{"unknownContact":true,"forwarded":true,"hasAttachment":true,"hasUrl":false},
              "lang":"en","quality":{"avgConfidence":0.98,"droppedLines":6,"truncated":true,"upscaled":false},
              "meta":{"image":{"width":1290,"height":1747},"totalMs":1503,"model":"anaksor-ocr 0.1.4 / 7b88e650"}}}
            """;

    @Autowired
    MockMvc mvc;

    @MockitoBean
    OcrService service;

    @BeforeEach
    void setUp() {
        when(service.maxUploadSize()).thenReturn(DataSize.ofMegabytes(10));
    }

    // ---------- pages ----------

    @Test
    void emptyPage() throws Exception {
        mvc.perform(get("/ml/ocr"))
                .andExpect(status().isOk())
                .andExpect(view().name("ocr/index"))
                .andExpect(content().string(containsString("Upload image")))
                .andExpect(content().string(containsString("PNG, JPEG or WEBP · max 10 MB")))
                .andExpect(content().string(containsString("Run OCR, or open a past upload from Global Report")))
                .andExpect(content().string(containsString("aria-current=\"page\">OCR</a>")))
                .andExpect(content().string(containsString("<option value=\"web\" selected=\"selected\">web</option>")))
                .andExpect(content().string(containsString("<option value=\"mobile\">mobile</option>")));
    }

    @Test
    void successResultShowsEverySectionAndEscapesOcrText() throws Exception {
        when(service.result(42L)).thenReturn(Optional.of(successView()));

        mvc.perform(get("/ml/ocr/42"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(">Success</span>")))
                .andExpect(content().string(containsString("1,503 ms · en · anaksor-ocr 0.1.4")))
                .andExpect(content().string(containsString("tg_forwarded_file.png · PNG · 1290 × 1747 · 402 KB · web · detail")))
                .andExpect(content().string(containsString("Unknown contact")))
                .andExpect(content().string(containsString("Has attachment")))
                .andExpect(content().string(containsString("No URL")))
                .andExpect(content().string(containsString("i will check more with my team")))
                .andExpect(content().string(containsString("hm let&#39;s ask")))
                .andExpect(content().string(containsString(" · forwarded")))
                .andExpect(content().string(containsString("98%")))
                .andExpect(content().string(containsString("Invalid TLD")))
                .andExpect(content().string(containsString("260120_STA_EM...ACCOUNT.docx.z")))
                .andExpect(content().string(containsString("Double extension")))
                .andExpect(content().string(containsString("Text for model · incoming")))
                .andExpect(content().string(containsString("okie bong\n[FILE]")))
                .andExpect(content().string(containsString("a90887c6-fd52-46e2-a28b-b8987b4bf25f")))
                .andExpect(content().string(containsString("href=\"/ml/ocr/42/raw\"")))
                .andExpect(content().string(containsString("href=\"/ml/ocr/42/image\"")))
                // §11.6: OCR text is escaped, never rendered as HTML
                .andExpect(content().string(containsString("&lt;script&gt;alert(1)&lt;/script&gt;")))
                .andExpect(content().string(not(containsString("<script>alert(1)</script>"))));
    }

    @Test
    void failedResultShowsCodeAndMessage() throws Exception {
        OcrUpload u = upload();
        u.markFailed("ref-err", "IMG_TOO_SMALL", "Image is too small",
                "{\"status\":-1,\"response_code\":\"IMG_TOO_SMALL\"}", 12, NOW);
        when(service.result(42L)).thenReturn(Optional.of(new OcrResultView(u, null)));

        mvc.perform(get("/ml/ocr/42"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(">IMG_TOO_SMALL</span>")))
                .andExpect(content().string(containsString("Image is too small")))
                .andExpect(content().string(containsString("12 ms")))
                .andExpect(content().string(containsString("View raw JSON")));
    }

    @Test
    void unavailableResultHasNoRawJsonLink() throws Exception {
        OcrUpload u = upload();
        u.markFailed(null, "SML_UNAVAILABLE", "Could not connect to SML at http://localhost:8000.", null, 3, NOW);
        when(service.result(42L)).thenReturn(Optional.of(new OcrResultView(u, null)));

        mvc.perform(get("/ml/ocr/42"))
                .andExpect(content().string(containsString("SML_UNAVAILABLE")))
                .andExpect(content().string(not(containsString("View raw JSON"))));
    }

    @Test
    void unknownIdIs404() throws Exception {
        when(service.result(999L)).thenReturn(Optional.empty());

        mvc.perform(get("/ml/ocr/999")).andExpect(status().isNotFound());
    }

    @Test
    void pastUploadsLinkToGlobalReport() throws Exception {
        mvc.perform(get("/ml/ocr"))
                .andExpect(content().string(containsString("href=\"/reports/ocr-uploads\"")))
                .andExpect(content().string(not(containsString("Recent uploads"))));
    }

    // ---------- upload ----------

    @Test
    void uploadRedirectsToResult() throws Exception {
        byte[] bytes = {1, 2, 3};
        when(service.upload(anyString(), any(), anyString(), anyBoolean())).thenReturn(42L);

        mvc.perform(multipart("/ml/ocr").with(csrf())
                        .file(new MockMultipartFile("file", "shot.png", "image/png", bytes))
                        .param("source", "mobile")
                        .param("detail", "true"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/ml/ocr/42"));

        verify(service).upload(eq("shot.png"), eq(bytes), eq("mobile"), eq(true));
    }

    @Test
    void rejectedUploadRedirectsBackWithError() throws Exception {
        when(service.upload(any(), any(), anyString(), anyBoolean()))
                .thenThrow(new OcrUploadRejectedException("UNSUPPORTED_FORMAT", "The file is not a PNG, JPEG or WEBP image."));

        mvc.perform(multipart("/ml/ocr").with(csrf())
                        .file(new MockMultipartFile("file", "a.txt", "text/plain", "hi".getBytes())))
                .andExpect(redirectedUrl("/ml/ocr"))
                .andExpect(flash().attribute("uploadErrorCode", "UNSUPPORTED_FORMAT"))
                .andExpect(flash().attribute("uploadError", "The file is not a PNG, JPEG or WEBP image."))
                .andExpect(flash().attribute("selectedSource", "web"));
    }

    @Test
    void uploadErrorIsShownOnThePage() throws Exception {
        mvc.perform(get("/ml/ocr")
                        .flashAttr("uploadErrorCode", "EMPTY_FILE")
                        .flashAttr("uploadError", "The file is empty.")
                        .flashAttr("selectedSource", "mobile"))
                .andExpect(content().string(containsString("role=\"alert\"")))
                .andExpect(content().string(containsString(">EMPTY_FILE</span>")))
                .andExpect(content().string(containsString("The file is empty.")))
                .andExpect(content().string(containsString("<option value=\"mobile\" selected=\"selected\">")));
    }

    @Test
    void missingFileGoesToServiceAsEmpty() throws Exception {
        when(service.upload(any(), any(), anyString(), anyBoolean()))
                .thenThrow(new OcrUploadRejectedException("EMPTY_FILE", "The file is empty."));

        mvc.perform(multipart("/ml/ocr").with(csrf()).param("source", "web"))
                .andExpect(redirectedUrl("/ml/ocr"))
                .andExpect(flash().attribute("uploadErrorCode", "EMPTY_FILE"));

        verify(service).upload(eq(null), eq(new byte[0]), eq("web"), eq(false));
    }

    @Test
    void tooLargeUploadRedirectsWithError() throws Exception {
        when(service.upload(any(), any(), anyString(), anyBoolean()))
                .thenThrow(new MaxUploadSizeExceededException(10 * 1024 * 1024));

        mvc.perform(multipart("/ml/ocr").with(csrf()).file(new MockMultipartFile("file", "big.png", "image/png", new byte[]{1})))
                .andExpect(redirectedUrl("/ml/ocr"))
                .andExpect(flash().attribute("uploadErrorCode", "IMG_TOO_LARGE"))
                .andExpect(flash().attribute("uploadError", "The file is larger than 10 MB."));
    }

    // ---------- raw JSON and image ----------

    @Test
    void rawJson() throws Exception {
        when(service.rawJson(42L)).thenReturn(Optional.of("{\n  \"status\" : 0\n}"));

        mvc.perform(get("/ml/ocr/42/raw"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/json;charset=UTF-8"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(content().string("{\n  \"status\" : 0\n}"));
    }

    @Test
    void rawJsonMissingIs404() throws Exception {
        when(service.rawJson(42L)).thenReturn(Optional.empty());

        mvc.perform(get("/ml/ocr/42/raw")).andExpect(status().isNotFound());
    }

    @Test
    void imageUsesStoredContentType() throws Exception {
        when(service.image(42L)).thenReturn(Optional.of(new OcrImage(new byte[]{9, 8}, "image/webp")));

        mvc.perform(get("/ml/ocr/42/image"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/webp"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(content().bytes(new byte[]{9, 8}));
    }

    @Test
    void imageMissingIs404() throws Exception {
        when(service.image(42L)).thenReturn(Optional.empty());

        mvc.perform(get("/ml/ocr/42/image")).andExpect(status().isNotFound());
    }

    // ---------- helpers ----------

    private static OcrUpload upload() {
        OcrUpload u = OcrUpload.pending("tg_forwarded_file.png", "2026/12/06/x.png", "image/png", 412_000L,
                1290, 1747, "0".repeat(64), "web", true, NOW);
        ReflectionTestUtils.setField(u, "id", 42L);
        return u;
    }

    private static OcrResultView successView() {
        OcrUpload u = upload();
        u.markSuccess("a90887c6-fd52-46e2-a28b-b8987b4bf25f", SUCCESS_JSON, 1503, NOW);
        OcrResponse response = JsonMapper.builder().build().readValue(SUCCESS_JSON, OcrResponse.class);
        return new OcrResultView(u, response.data());
    }
}
