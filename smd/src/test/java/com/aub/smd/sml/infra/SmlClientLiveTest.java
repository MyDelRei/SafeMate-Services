package com.aub.smd.sml.infra;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.web.client.RestClient;

import tools.jackson.databind.json.JsonMapper;

import com.aub.smd.rest.api.RestConnector;
import com.aub.smd.rest.api.RestConnectorFactory;
import com.aub.smd.rest.api.RestConnectorSettings;
import com.aub.smd.sml.api.SmlClient;
import com.aub.smd.sml.config.SmlProperties;
import com.aub.smd.sml.api.OcrRequest;
import com.aub.smd.sml.api.OcrResult;

/**
 * Opt-in check against a running SML. Skipped unless {@code SML_LIVE=1}.
 * <pre>
 * SML_LIVE=1 ./gradlew test --tests '*SmlClientLiveTest'
 * </pre>
 * Needs {@code SML_USERNAME} / {@code SML_PASSWORD}: {@code set -a; . ~/.safemate/smd.config; set +a} first.
 * Optional: {@code SML_BASE_URL} (default http://localhost:8000),
 * {@code SML_SAMPLES} (default ../SML/tests/fixtures/images).
 * Prints ids, codes, counts and durations only, never extracted text.
 */
@EnabledIfEnvironmentVariable(named = "SML_LIVE", matches = "1")
class SmlClientLiveTest {

    private static final Path SAMPLES = Path.of(env("SML_SAMPLES", "../SML/tests/fixtures/images"));

    private final SmlClient client;

    SmlClientLiveTest() {
        SmlProperties props = new SmlProperties(URI.create(env("SML_BASE_URL", "http://localhost:8000")),
                Duration.ofSeconds(5), Duration.ofSeconds(60),
                new SmlProperties.Auth(System.getenv("SML_USERNAME"), System.getenv("SML_PASSWORD"),
                        Duration.ofSeconds(15)));
        JsonMapper json = JsonMapper.builder().build();
        RestConnector connector = new RestConnector("sml",
                RestConnectorFactory.restClient(RestClient.builder(), props.connectorSettings()), json,
                RestConnectorSettings.DEFAULT_MAX_RESPONSE_BYTES);
        client = new SmlClient(connector, new SmlTokenAuth(connector, props.auth(), java.time.Clock.systemUTC()),
                new SmlResponseMapper(json, props));
    }

    static Stream<Path> samples() throws IOException {
        return Files.list(SAMPLES).filter(p -> p.toString().endsWith(".png")).sorted();
    }

    @ParameterizedTest
    @MethodSource("samples")
    void sampleScreenshotsGetAnSmlAnswer(Path image) throws IOException {
        OcrResult result = client.ocr(OcrRequest.image(base64(Files.readAllBytes(image)), "web"), false);

        System.out.println(image.getFileName() + " -> " + summary(result));
        assertThat(result).isNotInstanceOf(OcrResult.Unavailable.class);
    }

    @Test
    void detailFlagIsAccepted() throws IOException {
        Path first = samples().findFirst().orElseThrow();
        OcrResult result = client.ocr(OcrRequest.image(base64(Files.readAllBytes(first)), "mobile"), true);

        System.out.println("detail=true " + first.getFileName() + " -> " + summary(result));
        assertThat(result).isNotInstanceOf(OcrResult.Unavailable.class);
        if (result instanceof OcrResult.Success s) {
            assertThat(s.rawJson()).contains("\"rawText\"");
        }
    }

    @Test
    void tinyImageIsRejectedBySml() throws IOException {
        OcrResult result = client.ocr(OcrRequest.image(base64(tinyPng()), "web"), false);

        System.out.println("10x10 png -> " + summary(result));
        assertThat(result).isInstanceOf(OcrResult.SmlError.class);
        assertThat(((OcrResult.SmlError) result).code()).isEqualTo("IMG_TOO_SMALL");
    }

    @Test
    void badBase64IsRejectedBySml() {
        OcrResult result = client.ocr(OcrRequest.image("not base64 !!!", "web"), false);

        System.out.println("bad base64 -> " + summary(result));
        assertThat(result).isInstanceOf(OcrResult.SmlError.class);
        assertThat(((OcrResult.SmlError) result).code()).isEqualTo("INVALID_BASE64");
    }

    private static String summary(OcrResult r) {
        return switch (r) {
            case OcrResult.Success s -> "SUCCESS refId=" + s.response().refId()
                    + " messages=" + s.response().data().messages().size()
                    + " lang=" + s.response().data().lang() + " ms=" + s.durationMs();
            case OcrResult.SmlError e -> "ERROR http=" + e.httpStatus() + " code=" + e.code()
                    + " refId=" + e.refId() + " ms=" + e.durationMs();
            case OcrResult.Unavailable u -> u.code() + " " + u.message();
        };
    }

    private static byte[] tinyPng() throws IOException {
        var img = new java.awt.image.BufferedImage(10, 10, java.awt.image.BufferedImage.TYPE_INT_RGB);
        var out = new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private static String base64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }

    private static String env(String name, String fallback) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? fallback : v;
    }
}
