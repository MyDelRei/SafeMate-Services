package com.aub.smd.sml.infra;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.json.JsonMapper;

import com.aub.smd.rest.api.RestAuth;
import com.aub.smd.rest.api.RestConnector;
import com.aub.smd.rest.api.RestConnectorFactory;
import com.aub.smd.rest.api.RestConnectorSettings;
import com.aub.smd.sml.api.SmlClient;
import com.aub.smd.sml.config.SmlProperties;
import com.aub.smd.sml.api.OcrRequest;
import com.aub.smd.sml.api.OcrResult;

/**
 * Uses a real local HTTP server and the real {@code RestConnectorFactory#restClient} setup,
 * so timeouts, connection refused and HTTP/1.1 are tested on actual sockets.
 */
class SmlClientHttpTest {

    private static final String SUCCESS = "{\"status\":0,\"ref_id\":\"r\",\"data\":{\"messages\":[]}}";

    private HttpServer server;
    private final AtomicInteger hits = new AtomicInteger();
    private final List<String> seen = new CopyOnWriteArrayList<>();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void realRoundTripUsesHttp11AndJson() {
        server.createContext("/api/v1/ocr", ex -> {
            hits.incrementAndGet();
            seen.add(ex.getRequestMethod() + " " + ex.getRequestURI()
                    + " ct=" + ex.getRequestHeaders().getFirst("Content-Type")
                    + " upgrade=" + ex.getRequestHeaders().getFirst("Upgrade")
                    + " body=" + new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(ex, 200, SUCCESS);
        });

        OcrResult result = client(Duration.ofSeconds(5)).ocr(OcrRequest.image("QUJD", "web"), true);

        assertThat(result).isInstanceOf(OcrResult.Success.class);
        assertThat(seen).singleElement().asString()
                .startsWith("POST /api/v1/ocr?detail=true ct=application/json")
                .contains("upgrade=null")
                .contains("body={\"type\":\"img\",\"req\":\"QUJD\",\"source\":\"web\"}");
    }

    @Test
    void readTimeoutGivesUpWithoutRetry() {
        server.createContext("/api/v1/ocr", ex -> {
            hits.incrementAndGet();
            sleep(2_000);
            respond(ex, 200, SUCCESS);
        });
        long start = System.nanoTime();

        OcrResult result = client(Duration.ofMillis(300)).ocr(OcrRequest.image("QUJD", "web"), false);

        long ms = (System.nanoTime() - start) / 1_000_000;
        assertThat(result).isInstanceOf(OcrResult.Unavailable.class);
        assertThat(((OcrResult.Unavailable) result).message()).isEqualTo("SML did not answer within 300 ms.");
        assertThat(hits.get()).isEqualTo(1);
        assertThat(ms).isLessThan(1_500);
    }

    @Test
    void connectionRefusedGivesUpWithoutRetry() throws IOException {
        int closedPort;
        try (ServerSocket s = new ServerSocket(0)) {
            closedPort = s.getLocalPort();
        }
        SmlProperties props = new SmlProperties(URI.create("http://127.0.0.1:" + closedPort),
                Duration.ofSeconds(5), Duration.ofSeconds(5), new SmlProperties.Auth(null, null, Duration.ofSeconds(15)));

        OcrResult result = client(props).ocr(OcrRequest.image("QUJD", "web"), false);

        assertThat(result).isInstanceOf(OcrResult.Unavailable.class);
        assertThat(((OcrResult.Unavailable) result).message())
                .isEqualTo("Could not connect to SML at http://127.0.0.1:" + closedPort + ".");
    }

    @Test
    void serverErrorIsRetriedOnceOnTheWire() {
        server.createContext("/api/v1/ocr", ex -> {
            ex.getRequestBody().readAllBytes();
            if (hits.incrementAndGet() == 1) {
                respond(ex, 500, "{\"status\":-1,\"ref_id\":\"r1\",\"message\":\"Internal error\",\"response_code\":\"INTERNAL_ERROR\"}");
            } else {
                respond(ex, 200, SUCCESS);
            }
        });

        OcrResult result = client(Duration.ofSeconds(5)).ocr(OcrRequest.image("QUJD", "web"), false);

        assertThat(result).isInstanceOf(OcrResult.Success.class);
        assertThat(hits.get()).isEqualTo(2);
    }

    private SmlClient client(Duration readTimeout) {
        return client(new SmlProperties(
                URI.create("http://127.0.0.1:" + server.getAddress().getPort()), Duration.ofSeconds(5), readTimeout,
                new SmlProperties.Auth(null, null, Duration.ofSeconds(15))));
    }

    private static SmlClient client(SmlProperties props) {
        JsonMapper json = JsonMapper.builder().build();
        RestClient rest = RestConnectorFactory.restClient(RestClient.builder(), props.connectorSettings());
        return new SmlClient(new RestConnector("sml", rest, json, RestConnectorSettings.DEFAULT_MAX_RESPONSE_BYTES),
                RestAuth.bearer("test-token"), new SmlResponseMapper(json, props));
    }

    private static void respond(HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
