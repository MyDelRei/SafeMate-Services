package com.aub.smd.rest.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import tools.jackson.databind.json.JsonMapper;

class RestConnectorTest {

    static final String BASE = "http://api.test";

    MockRestServiceServer server;
    RestConnector connector;

    record Item(String name, int qty) {
    }

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        server = MockRestServiceServer.bindTo(builder).build();
        connector = new RestConnector("test", builder.build(), JsonMapper.builder().build(), 1000);
    }

    @AfterEach
    void verify() {
        server.verify();
    }

    // ---------- URL, params, headers, bodies ----------

    @Test
    void pathVariablesAndQueryAreEncoded() {
        server.expect(requestTo(BASE + "/items/a%2Fb%20c?q=x%26y%3Dz&tag=1&tag=2"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-Request-Id", "rid-1"))
                .andExpect(header("Accept", "application/json"))
                .andExpect(headerDoesNotExist(HttpHeaders.AUTHORIZATION))
                .andRespond(withSuccess("{\"ok\":true}", MediaType.APPLICATION_JSON));

        RestResponse r = connector.exec(RestRequest.get("/items/{id}")
                .pathVar("id", "a/b c")
                .query("q", "x&y=z").query("tag", 1).query("tag", 2).query("skipped", null)
                .header("X-Request-Id", "rid-1")
                .build());

        assertThat(r.status()).isEqualTo(200);
        assertThat(r.is2xx()).isTrue();
        assertThat(r.bodyAsJson().path("ok").asBoolean()).isTrue();
        assertThat(r.attempts()).isEqualTo(1);
    }

    @Test
    void jsonBody() {
        server.expect(requestTo(BASE + "/items"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json("{\"name\":\"pen\",\"qty\":2}", JsonCompareMode.STRICT))
                .andRespond(withStatus(HttpStatus.CREATED).body("{\"name\":\"pen\",\"qty\":2}")
                        .contentType(MediaType.APPLICATION_JSON));

        RestResponse r = connector.exec(RestRequest.post("/items").jsonBody(new Item("pen", 2)).build());

        assertThat(r.status()).isEqualTo(201);
        assertThat(r.bodyAs(Item.class)).isEqualTo(new Item("pen", 2));
    }

    @Test
    void formAndBytesBodies() {
        server.expect(requestTo(BASE + "/form"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(content().string("a=1&b=x+y"))
                .andRespond(withSuccess());
        server.expect(requestTo(BASE + "/raw"))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(content().contentType(MediaType.IMAGE_PNG))
                .andExpect(content().bytes(new byte[] {1, 2, 3}))
                .andRespond(withSuccess());

        Map<String, String> form = new LinkedHashMap<>();
        form.put("a", "1");
        form.put("b", "x y");
        connector.exec(RestRequest.post("/form").formBody(form).build());
        connector.exec(RestRequest.put("/raw").bytesBody(new byte[] {1, 2, 3}, MediaType.IMAGE_PNG).build());
    }

    @Test
    void errorStatusesAreResponsesNotExceptions() {
        server.expect(requestTo(BASE + "/x")).andRespond(withStatus(HttpStatus.NOT_FOUND).body("nope"));

        RestResponse r = connector.exec(RestRequest.get("/x").build());

        assertThat(r.isClientError()).isTrue();
        assertThat(r.bodyAsString()).isEqualTo("nope");
        assertThat(r.bodyAsJson()).isNull();
    }

    // ---------- auth ----------

    @Test
    void builtInAuths() {
        server.expect(requestTo(BASE + "/a")).andExpect(header("Authorization", "Bearer t0k")).andRespond(withSuccess());
        server.expect(requestTo(BASE + "/b")).andExpect(header("Authorization", "Basic dXNlcjpwYXNz")).andRespond(withSuccess());
        server.expect(requestTo(BASE + "/c")).andExpect(header("X-API-Key", "k1")).andRespond(withSuccess());

        connector.exec(RestRequest.get("/a").build(), RestAuth.bearer("t0k"));
        connector.exec(RestRequest.get("/b").build(), RestAuth.basic("user", "pass"));
        connector.exec(RestRequest.get("/c").build(), RestAuth.apiKey("X-API-Key", "k1"));
    }

    /** Test auth: token "old" until renewed, then "new". */
    static final class RenewingAuth implements RestAuth {
        String token = "old";
        final AtomicInteger renewals = new AtomicInteger();

        @Override
        public void apply(HttpHeaders headers) {
            headers.setBearerAuth(token);
        }

        @Override
        public boolean renewAfterUnauthorized(HttpHeaders sent, RestResponse unauthorized) {
            renewals.incrementAndGet();
            token = "new";
            return true;
        }
    }

    @Test
    void unauthorizedRenewsAndRetriesOnce() {
        server.expect(requestTo(BASE + "/p")).andExpect(header("Authorization", "Bearer old"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        server.expect(requestTo(BASE + "/p")).andExpect(header("Authorization", "Bearer new"))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
        RenewingAuth auth = new RenewingAuth();

        RestResponse r = connector.exec(RestRequest.post("/p").jsonBody(Map.of("k", "v")).build(), auth);

        assertThat(r.status()).isEqualTo(200);
        assertThat(r.attempts()).isEqualTo(2);
        assertThat(auth.renewals).hasValue(1);
    }

    @Test
    void secondUnauthorizedIsReturnedNotLooped() {
        server.expect(ExpectedCount.times(2), requestTo(BASE + "/p")).andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        RenewingAuth auth = new RenewingAuth();

        RestResponse r = connector.exec(RestRequest.get("/p").build(), auth);

        assertThat(r.status()).isEqualTo(401);
        assertThat(auth.renewals).hasValue(1);
    }

    @Test
    void unauthorizedWithoutAuthIsNotRetried() {
        server.expect(ExpectedCount.once(), requestTo(BASE + "/p")).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertThat(connector.exec(RestRequest.get("/p").build(), RestAuth.bearer("x")).status()).isEqualTo(401);
    }

    // ---------- retries and transport errors ----------

    @Test
    void serverErrorRetriedAsConfigured() {
        server.expect(ExpectedCount.times(3), requestTo(BASE + "/s")).andRespond(withStatus(HttpStatus.BAD_GATEWAY));

        RestResponse r = connector.exec(RestRequest.get("/s").retryOnServerError(2).build());

        assertThat(r.status()).isEqualTo(502);
        assertThat(r.attempts()).isEqualTo(3);
    }

    @Test
    void serverErrorNotRetriedByDefault() {
        server.expect(ExpectedCount.once(), requestTo(BASE + "/s")).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThat(connector.exec(RestRequest.get("/s").build()).attempts()).isEqualTo(1);
    }

    @Test
    void transportErrorsAreClassifiedAndNotRetried() {
        server.expect(ExpectedCount.once(), requestTo(BASE + "/t1")).andRespond(withException(new ConnectException("refused")));
        server.expect(ExpectedCount.once(), requestTo(BASE + "/t2")).andRespond(withException(new SocketTimeoutException("slow")));
        server.expect(ExpectedCount.once(), requestTo(BASE + "/t3")).andRespond(withException(new IOException("reset")));

        assertThatThrownBy(() -> connector.exec(RestRequest.get("/t1").retryOnServerError(1).build()))
                .isInstanceOfSatisfying(RestTransportException.class, e -> {
                    assertThat(e.kind()).isEqualTo(RestTransportException.Kind.CONNECT);
                    assertThat(e.rootCauseName()).isEqualTo("ConnectException");
                });
        assertThatThrownBy(() -> connector.exec(RestRequest.get("/t2").build()))
                .isInstanceOfSatisfying(RestTransportException.class,
                        e -> assertThat(e.kind()).isEqualTo(RestTransportException.Kind.READ_TIMEOUT));
        assertThatThrownBy(() -> connector.exec(RestRequest.get("/t3").build()))
                .isInstanceOfSatisfying(RestTransportException.class,
                        e -> assertThat(e.kind()).isEqualTo(RestTransportException.Kind.OTHER));
    }

    @Test
    void responseOverTheLimitIsRefused() {
        server.expect(requestTo(BASE + "/big")).andRespond(withSuccess("x".repeat(1001), MediaType.TEXT_PLAIN));
        server.expect(requestTo(BASE + "/fits")).andRespond(withSuccess("x".repeat(1000), MediaType.TEXT_PLAIN));

        assertThatThrownBy(() -> connector.exec(RestRequest.get("/big").build()))
                .isInstanceOfSatisfying(RestTransportException.class,
                        e -> assertThat(e.kind()).isEqualTo(RestTransportException.Kind.RESPONSE_TOO_LARGE));
        assertThat(connector.exec(RestRequest.get("/fits").build()).body()).hasSize(1000);
    }

    // ---------- request rules ----------

    @Test
    void requestRules() {
        server.reset();
        assertThatThrownBy(() -> RestRequest.get("http://evil.test/x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RestRequest.get("//evil.test/x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RestRequest.get("x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RestRequest.get("/x").header("Authorization", "Bearer t"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RestRequest.get("/x").jsonBody(Map.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RestRequest.get("/x").retryOnServerError(9)).isInstanceOf(IllegalArgumentException.class);

        RestRequest r = RestRequest.post("/login").name("svc.login").query("token", "SECRET")
                .header("X-Key", "SECRET").jsonBody(Map.of("password", "SECRET")).build();
        assertThat(r.toString()).isEqualTo("RestRequest[svc.login: POST /login]").doesNotContain("SECRET");
    }
}
