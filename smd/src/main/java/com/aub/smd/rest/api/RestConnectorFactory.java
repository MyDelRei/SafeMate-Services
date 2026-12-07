package com.aub.smd.rest.api;

import java.net.http.HttpClient;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import tools.jackson.databind.json.JsonMapper;

/** Creates one {@link RestConnector} per remote service, with Boot's JSON setup and the given timeouts. */
@Component
public class RestConnectorFactory {

    private final RestClient.Builder builder;
    private final JsonMapper json;

    public RestConnectorFactory(RestClient.Builder builder, JsonMapper json) {
        this.builder = builder;
        this.json = json;
    }

    public RestConnector create(RestConnectorSettings settings) {
        return new RestConnector(settings.name(), restClient(builder, settings), json, settings.maxResponseBytes());
    }

    /**
     * JDK HttpClient with the connect and read timeouts. HTTP/1.1 only: avoids the h2c upgrade header on
     * plain http (uvicorn does not speak HTTP/2). Redirects are not followed.
     */
    public static RestClient restClient(RestClient.Builder builder, RestConnectorSettings settings) {
        HttpClient http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(settings.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(settings.readTimeout());
        return builder.clone()
                .baseUrl(settings.baseUrl().toString())
                .requestFactory(factory)
                .defaultHeaders(h -> settings.defaultHeaders().forEach(h::set))
                .build();
    }
}
