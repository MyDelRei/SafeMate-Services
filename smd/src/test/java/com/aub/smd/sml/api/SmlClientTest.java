package com.aub.smd.sml.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpConnectTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import tools.jackson.databind.json.JsonMapper;

import com.aub.smd.rest.api.RestAuth;
import com.aub.smd.rest.api.RestConnector;
import com.aub.smd.sml.api.OcrRequest;
import com.aub.smd.sml.api.OcrResponse;
import com.aub.smd.sml.api.OcrResult;
import com.aub.smd.sml.infra.SmlResponseMapper;
import com.aub.smd.sml.config.SmlProperties;

/** CLAUDE.md §6: request shape, DTO mapping and the decided error/retry table. */
class SmlClientTest {

    private static final String BASE = "http://sml.test";
    private static final String OCR_URL = BASE + "/api/v1/ocr";
    private static final OcrRequest REQUEST = OcrRequest.image("QUJD", "web");

    private MockRestServiceServer server;
    private SmlClient client;

    @BeforeEach
    void setUp() {
        SmlProperties props = new SmlProperties(URI.create(BASE), Duration.ofSeconds(5), Duration.ofSeconds(60),
                new SmlProperties.Auth(null, null, Duration.ofSeconds(15)));
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        server = MockRestServiceServer.bindTo(builder).build();
        JsonMapper json = JsonMapper.builder().build();
        // Fixed token here; the login / renew flow is tested in SmlTokenAuthTest.
        client = new SmlClient(new RestConnector("sml", builder.build(), json, 10_000_000),
                RestAuth.bearer("test-token"), new SmlResponseMapper(json, props));
    }

    @AfterEach
    void verifyNoMoreRequests() {
        // Fails the test if fewer requests were made than expected; extra ones fail immediately.
        server.verify();
    }

    // ---------- success ----------

    @Test
    void sendsSmlRequestShapeAndMapsSuccess() throws IOException {
        String body = load("ocr-success.json");
        server.expect(requestTo(OCR_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer test-token"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json("{\"type\":\"img\",\"req\":\"QUJD\",\"source\":\"web\"}", JsonCompareMode.STRICT))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));

        OcrResult result = client.ocr(REQUEST, false);

        assertThat(result).isInstanceOf(OcrResult.Success.class);
        OcrResult.Success success = (OcrResult.Success) result;
        assertThat(success.rawJson()).isEqualTo(body);
        OcrResponse r = success.response();
        assertThat(r.refId()).isEqualTo("a90887c6-fd52-46e2-a28b-b8987b4bf25f");
        assertThat(r.data().messages()).hasSize(2);
        assertThat(r.data().messages().get(1).side()).isEqualTo("incoming");
        assertThat(r.data().messages().get(1).quote()).isEqualTo("hm let's ask");
        assertThat(r.data().messages().get(1).confidence()).isEqualTo(0.98);
        assertThat(r.data().textForModel()).isEqualTo("okie bong\n[FILE]");
        assertThat(r.data().urls()).singleElement()
                .satisfies(u -> {
                    assertThat(u.domain()).isEqualTo("bit.ly");
                    assertThat(u.validTld()).isTrue();
                    assertThat(u.messageIndex()).isEqualTo(1);
                });
        assertThat(r.data().files().getFirst().doubleExtension()).isTrue();
        assertThat(r.data().signals().unknownContact()).isTrue();
        assertThat(r.data().signals().hasUrl()).isFalse();
        assertThat(r.data().quality().droppedLines()).isEqualTo(6);
        assertThat(r.data().meta().image().width()).isEqualTo(1290);
        assertThat(r.data().meta().model()).isEqualTo("anaksor-ocr 0.1.4 / 7b88e650");
    }

    @Test
    void detailAddsQueryParameter() throws IOException {
        server.expect(requestTo(OCR_URL + "?detail=true"))
                .andRespond(withSuccess(load("ocr-success.json"), MediaType.APPLICATION_JSON));

        assertThat(client.ocr(REQUEST, true)).isInstanceOf(OcrResult.Success.class);
    }

    // ---------- 4xx: SML's code, no retry ----------

    @Test
    void clientErrorKeepsSmlCodeAndDoesNotRetry() {
        server.expect(requestTo(OCR_URL))
                .andRespond(withStatus(HttpStatus.UNPROCESSABLE_CONTENT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(error("IMG_TOO_SMALL", "Image is too small")));

        OcrResult.SmlError e = (OcrResult.SmlError) client.ocr(REQUEST, false);

        assertThat(e.httpStatus()).isEqualTo(422);
        assertThat(e.code()).isEqualTo("IMG_TOO_SMALL");
        assertThat(e.message()).isEqualTo("Image is too small");
        assertThat(e.refId()).isEqualTo("ref-1");
        assertThat(e.rawJson()).contains("IMG_TOO_SMALL");
    }

    @Test
    void errorWithoutMessageFallsBackToCode() {
        server.expect(requestTo(OCR_URL))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"status\":-1,\"ref_id\":\"r\",\"response_code\":\"INVALID_BASE64\"}"));

        OcrResult.SmlError e = (OcrResult.SmlError) client.ocr(REQUEST, false);

        assertThat(e.code()).isEqualTo("INVALID_BASE64");
        assertThat(e.message()).isEqualTo("INVALID_BASE64");
    }

    @Test
    void clientErrorWithHtmlBodyIsUnavailableWithoutRetry() {
        // e.g. wrong SML_BASE_URL hits some other server
        server.expect(requestTo(OCR_URL))
                .andRespond(withStatus(HttpStatus.NOT_FOUND).contentType(MediaType.TEXT_HTML).body("<h1>404</h1>"));

        OcrResult.Unavailable u = (OcrResult.Unavailable) client.ocr(REQUEST, false);

        assertThat(u.code()).isEqualTo("SML_UNAVAILABLE");
        assertThat(u.httpStatus()).isEqualTo(404);
        assertThat(u.message()).isEqualTo("SML returned an unreadable response (HTTP 404).");
    }

    // ---------- 5xx: retry once ----------

    @Test
    void serverErrorThenSuccessIsSuccess() throws IOException {
        server.expect(requestTo(OCR_URL)).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR)
                .contentType(MediaType.APPLICATION_JSON).body(error("INTERNAL_ERROR", "Internal error")));
        server.expect(requestTo(OCR_URL)).andRespond(withSuccess(load("ocr-success.json"), MediaType.APPLICATION_JSON));

        assertThat(client.ocr(REQUEST, false)).isInstanceOf(OcrResult.Success.class);
    }

    @Test
    void serverErrorTwiceKeepsSmlCode() {
        server.expect(requestTo(OCR_URL)).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR)
                .contentType(MediaType.APPLICATION_JSON).body(error("INTERNAL_ERROR", "first")));
        server.expect(requestTo(OCR_URL)).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR)
                .contentType(MediaType.APPLICATION_JSON).body(error("INTERNAL_ERROR", "Internal error")));

        OcrResult.SmlError e = (OcrResult.SmlError) client.ocr(REQUEST, false);

        assertThat(e.httpStatus()).isEqualTo(500);
        assertThat(e.code()).isEqualTo("INTERNAL_ERROR");
        assertThat(e.message()).isEqualTo("Internal error"); // from the last attempt
    }

    @Test
    void gatewayErrorWithHtmlTwiceIsUnavailable() {
        server.expect(requestTo(OCR_URL)).andRespond(withStatus(HttpStatus.BAD_GATEWAY).body("<html>bad gateway</html>"));
        server.expect(requestTo(OCR_URL)).andRespond(withStatus(HttpStatus.BAD_GATEWAY).body("<html>bad gateway</html>"));

        OcrResult.Unavailable u = (OcrResult.Unavailable) client.ocr(REQUEST, false);

        assertThat(u.httpStatus()).isEqualTo(502);
    }

    @Test
    void serverErrorThenTimeoutIsUnavailable() {
        server.expect(requestTo(OCR_URL)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        server.expect(requestTo(OCR_URL)).andRespond(withException(new SocketTimeoutException("Read timed out")));

        OcrResult.Unavailable u = (OcrResult.Unavailable) client.ocr(REQUEST, false);

        assertThat(u.httpStatus()).isNull();
        assertThat(u.message()).isEqualTo("SML did not answer within 60 s.");
    }

    // ---------- no response: no retry ----------

    @Test
    void readTimeoutIsUnavailableWithoutRetry() {
        server.expect(requestTo(OCR_URL)).andRespond(withException(new SocketTimeoutException("Read timed out")));

        OcrResult.Unavailable u = (OcrResult.Unavailable) client.ocr(REQUEST, false);

        assertThat(u.code()).isEqualTo("SML_UNAVAILABLE");
        assertThat(u.httpStatus()).isNull();
        assertThat(u.message()).isEqualTo("SML did not answer within 60 s.");
    }

    @Test
    void connectionRefusedIsUnavailableWithoutRetry() {
        server.expect(requestTo(OCR_URL)).andRespond(withException(new ConnectException("Connection refused")));

        OcrResult.Unavailable u = (OcrResult.Unavailable) client.ocr(REQUEST, false);

        assertThat(u.message()).isEqualTo("Could not connect to SML at http://sml.test.");
    }

    @Test
    void connectTimeoutCountsAsConnectFailure() {
        server.expect(requestTo(OCR_URL)).andRespond(withException(new HttpConnectTimeoutException("timed out")));

        OcrResult.Unavailable u = (OcrResult.Unavailable) client.ocr(REQUEST, false);

        assertThat(u.message()).startsWith("Could not connect to SML");
    }

    @Test
    void otherIoErrorIsUnavailable() {
        server.expect(requestTo(OCR_URL)).andRespond(withException(new IOException("Connection reset")));

        OcrResult.Unavailable u = (OcrResult.Unavailable) client.ocr(REQUEST, false);

        assertThat(u.message()).isEqualTo("Connection to SML failed (IOException).");
    }

    // ---------- 2xx but not SML's JSON ----------

    @Test
    void okWithNonJsonBodyIsUnavailable() {
        server.expect(requestTo(OCR_URL)).andRespond(withSuccess("not json", MediaType.TEXT_PLAIN));

        OcrResult.Unavailable u = (OcrResult.Unavailable) client.ocr(REQUEST, false);

        assertThat(u.httpStatus()).isEqualTo(200);
    }

    @Test
    void okWithEmptyBodyIsUnavailable() {
        server.expect(requestTo(OCR_URL)).andRespond(withSuccess());

        assertThat(client.ocr(REQUEST, false)).isInstanceOf(OcrResult.Unavailable.class);
    }

    @Test
    void okWithJsonArrayIsUnavailable() {
        server.expect(requestTo(OCR_URL)).andRespond(withSuccess("[1,2]", MediaType.APPLICATION_JSON));

        assertThat(client.ocr(REQUEST, false)).isInstanceOf(OcrResult.Unavailable.class);
    }

    @Test
    void okWithWrongDataShapeIsUnavailable() {
        server.expect(requestTo(OCR_URL)).andRespond(withSuccess(
                "{\"status\":0,\"ref_id\":\"r\",\"data\":{\"messages\":\"oops\"}}", MediaType.APPLICATION_JSON));

        assertThat(client.ocr(REQUEST, false)).isInstanceOf(OcrResult.Unavailable.class);
    }

    @Test
    void okWithErrorBodyIsSmlError() {
        server.expect(requestTo(OCR_URL)).andRespond(withSuccess(error("NO_TEXT_FOUND", "No text found in image"),
                MediaType.APPLICATION_JSON));

        OcrResult.SmlError e = (OcrResult.SmlError) client.ocr(REQUEST, false);

        assertThat(e.code()).isEqualTo("NO_TEXT_FOUND");
    }

    // ---------- privacy ----------

    @Test
    void requestToStringNeverContainsBase64() {
        server.reset(); // no HTTP in this test
        OcrRequest request = OcrRequest.image("SECRETBASE64DATA", "mobile");

        assertThat(request.toString())
                .doesNotContain("SECRETBASE64DATA")
                .contains("source=mobile", "req=<16 chars>");
    }

    private static String error(String code, String message) {
        return "{\"status\":-1,\"ref_id\":\"ref-1\",\"message\":\"" + message + "\",\"response_code\":\"" + code + "\"}";
    }

    private static String load(String name) throws IOException {
        try (InputStream in = SmlClientTest.class.getResourceAsStream("/sml/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
