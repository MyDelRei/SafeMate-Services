package com.aub.smd.sml.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.net.ConnectException;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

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

import com.aub.smd.rest.api.RestConnector;
import com.aub.smd.sml.api.SmlClient;
import com.aub.smd.sml.config.SmlProperties;
import com.aub.smd.sml.api.OcrRequest;
import com.aub.smd.sml.api.OcrResult;

/** SML token flow (CLAUDE.md §16) through the real SmlClient + RestConnector, SML mocked. */
class SmlTokenAuthTest {

    static final String BASE = "http://sml.test";
    static final String TOKEN_URL = BASE + "/api/v1/auth/token";
    static final String OCR_URL = BASE + "/api/v1/ocr";
    static final String LOGOUT_URL = BASE + "/api/v1/auth/logout";
    static final OcrRequest REQUEST = OcrRequest.image("QUJD", "web");
    static final String OCR_OK = "{\"status\":0,\"ref_id\":\"r\",\"data\":{\"messages\":[]}}";

    /** A clock the test moves by hand. */
    static final class TestClock extends Clock {
        Instant now = Instant.parse("2026-12-07T09:00:00Z");

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    MockRestServiceServer server;
    TestClock clock = new TestClock();
    SmlTokenAuth auth;
    SmlClient client;

    @BeforeEach
    void setUp() {
        setUp(new SmlProperties.Auth("svc-account@example.test", "pw-123", Duration.ofSeconds(15)));
    }

    void setUp(SmlProperties.Auth credentials) {
        SmlProperties props = new SmlProperties(URI.create(BASE), Duration.ofSeconds(5), Duration.ofSeconds(60), credentials);
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        server = MockRestServiceServer.bindTo(builder).build();
        JsonMapper json = JsonMapper.builder().build();
        RestConnector connector = new RestConnector("sml", builder.build(), json, 10_000_000);
        auth = new SmlTokenAuth(connector, credentials, clock);
        client = new SmlClient(connector, auth, new SmlResponseMapper(json, props));
    }

    @AfterEach
    void verify() {
        server.verify();
    }

    static String token(String value) {
        return "{\"status\":0,\"ref_id\":\"login-ref\",\"data\":{\"accessToken\":\"" + value
                + "\",\"tokenType\":\"Bearer\",\"idleTimeoutSeconds\":300,\"expiresAt\":\"2026-12-07T09:05:00Z\"}}";
    }

    static String error(String code) {
        return "{\"status\":-1,\"ref_id\":\"e\",\"message\":\"" + code + " message\",\"response_code\":\"" + code + "\"}";
    }

    void expectLogin(String tokenValue) {
        server.expect(requestTo(TOKEN_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(headerDoesNotExist("Authorization"))
                .andExpect(content().json("{\"username\":\"svc-account@example.test\",\"password\":\"pw-123\"}", JsonCompareMode.STRICT))
                .andRespond(withSuccess(token(tokenValue), MediaType.APPLICATION_JSON));
    }

    void expectOcr(String tokenValue, HttpStatus status, String body) {
        server.expect(requestTo(OCR_URL))
                .andExpect(header("Authorization", "Bearer " + tokenValue))
                .andRespond(withStatus(status).body(body).contentType(MediaType.APPLICATION_JSON));
    }

    @Test
    void logsInOnceAndReusesTheToken() {
        expectLogin("sml_a");
        expectOcr("sml_a", HttpStatus.OK, OCR_OK);
        expectOcr("sml_a", HttpStatus.OK, OCR_OK);

        assertThat(client.ocr(REQUEST, false)).isInstanceOf(OcrResult.Success.class);
        clock.advance(Duration.ofMinutes(4)); // still inside 300 s - 15 s
        assertThat(client.ocr(REQUEST, false)).isInstanceOf(OcrResult.Success.class);
    }

    @Test
    void logsInAgainBeforeTheIdleTimeoutInsteadOfWastingAnUpload() {
        expectLogin("sml_a");
        expectOcr("sml_a", HttpStatus.OK, OCR_OK);
        expectLogin("sml_b");
        expectOcr("sml_b", HttpStatus.OK, OCR_OK);

        client.ocr(REQUEST, false);
        clock.advance(Duration.ofSeconds(285)); // 300 - 15: renew first
        assertThat(client.ocr(REQUEST, false)).isInstanceOf(OcrResult.Success.class);
    }

    @Test
    void everyUseRestartsTheIdleTimer() {
        expectLogin("sml_a");
        expectOcr("sml_a", HttpStatus.OK, OCR_OK);
        expectOcr("sml_a", HttpStatus.OK, OCR_OK);
        expectOcr("sml_a", HttpStatus.OK, OCR_OK);

        client.ocr(REQUEST, false);
        clock.advance(Duration.ofSeconds(200));
        client.ocr(REQUEST, false);
        clock.advance(Duration.ofSeconds(200)); // 400 s after login, 200 s after last use
        assertThat(client.ocr(REQUEST, false)).isInstanceOf(OcrResult.Success.class);
    }

    @Test
    void tokenExpiredMeansLoginAndRetryOnce() {
        expectLogin("sml_a");
        expectOcr("sml_a", HttpStatus.UNAUTHORIZED, error("TOKEN_EXPIRED"));
        expectLogin("sml_b");
        expectOcr("sml_b", HttpStatus.OK, OCR_OK);

        assertThat(client.ocr(REQUEST, false)).isInstanceOf(OcrResult.Success.class);
    }

    @Test
    void unauthorizedTwiceIsAnSmlErrorWithoutLooping() {
        expectLogin("sml_a");
        expectOcr("sml_a", HttpStatus.UNAUTHORIZED, error("UNAUTHORIZED"));
        expectLogin("sml_b");
        expectOcr("sml_b", HttpStatus.UNAUTHORIZED, error("UNAUTHORIZED"));

        OcrResult.SmlError e = (OcrResult.SmlError) client.ocr(REQUEST, false);
        assertThat(e.code()).isEqualTo("UNAUTHORIZED");
        assertThat(e.httpStatus()).isEqualTo(401);
    }

    @Test
    void forbiddenIsNotRetried() {
        expectLogin("sml_a");
        expectOcr("sml_a", HttpStatus.FORBIDDEN, error("FORBIDDEN"));

        assertThat(((OcrResult.SmlError) client.ocr(REQUEST, false)).code()).isEqualTo("FORBIDDEN");
    }

    @Test
    void wrongCredentialsKeepSmlCodeAndNoOcrIsSent() {
        server.expect(requestTo(TOKEN_URL)).andRespond(withStatus(HttpStatus.UNAUTHORIZED)
                .body(error("INVALID_CREDENTIALS")).contentType(MediaType.APPLICATION_JSON));

        OcrResult.SmlError e = (OcrResult.SmlError) client.ocr(REQUEST, false);
        assertThat(e.code()).isEqualTo("INVALID_CREDENTIALS");
    }

    @Test
    void lockedAccountKeepsSmlCode() {
        server.expect(requestTo(TOKEN_URL)).andRespond(withStatus(HttpStatus.LOCKED)
                .body(error("ACCOUNT_LOCKED")).contentType(MediaType.APPLICATION_JSON));

        OcrResult.SmlError e = (OcrResult.SmlError) client.ocr(REQUEST, false);
        assertThat(e.code()).isEqualTo("ACCOUNT_LOCKED");
        assertThat(e.httpStatus()).isEqualTo(423);
    }

    @Test
    void loginWithoutResponseIsUnavailable() {
        server.expect(requestTo(TOKEN_URL)).andRespond(withException(new ConnectException("refused")));

        OcrResult.Unavailable u = (OcrResult.Unavailable) client.ocr(REQUEST, false);
        assertThat(u.code()).isEqualTo(OcrResult.SML_UNAVAILABLE);
        assertThat(u.message()).contains("Could not connect");
    }

    @Test
    void missingCredentialsSendNothing() {
        setUp(new SmlProperties.Auth("", null, Duration.ofSeconds(15)));

        OcrResult.Unavailable u = (OcrResult.Unavailable) client.ocr(REQUEST, false);
        assertThat(u.message()).contains("SML_USERNAME / SML_PASSWORD");
    }

    @Test
    void closeLogsOutWithTheToken() {
        expectLogin("sml_a");
        expectOcr("sml_a", HttpStatus.OK, OCR_OK);
        server.expect(requestTo(LOGOUT_URL)).andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer sml_a"))
                .andRespond(withSuccess("{\"status\":0,\"ref_id\":\"x\",\"data\":{\"revoked\":true}}", MediaType.APPLICATION_JSON));

        client.ocr(REQUEST, false);
        auth.close();
        auth.close(); // second close: nothing to end, no request
    }

    @Test
    void closeWithoutLoginSendsNothing() {
        auth.close();
    }

    @Test
    void secretsNeverInToString() {
        server.reset();
        SmlProperties.Auth a = new SmlProperties.Auth("svc-account@example.test", "pw-123", Duration.ofSeconds(15));
        assertThat(a.toString()).doesNotContain("pw-123");
        assertThat(new SmlTokenAuth.LoginBody("u", "pw-123").toString()).doesNotContain("pw-123");
    }
}
