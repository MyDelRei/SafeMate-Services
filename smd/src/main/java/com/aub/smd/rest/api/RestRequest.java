package com.aub.smd.rest.api;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

/**
 * One REST call, independent of the connector. Immutable; build with {@link #get}, {@link #post}, ...
 * <pre>
 * RestRequest.post("/api/v1/items/{id}")
 *     .name("items.update").pathVar("id", 42).query("detail", true)
 *     .header("X-Request-Id", rid).jsonBody(dto).retryOnServerError(1).build();
 * </pre>
 * {@link #toString()} shows method, name and path template only: never the body, header values or query values.
 */
public final class RestRequest {

    /** What kind of body is sent. */
    public enum BodyType { NONE, JSON, FORM, BYTES }

    private final String name;
    private final HttpMethod method;
    private final String path;
    private final Map<String, Object> pathVariables;
    private final MultiValueMap<String, String> query;
    private final HttpHeaders headers;
    private final BodyType bodyType;
    private final Object body;
    private final MediaType contentType;
    private final List<MediaType> accept;
    private final int retryOnServerError;

    private RestRequest(Builder b) {
        this.name = b.name == null ? b.method.name() + " " + b.path : b.name;
        this.method = b.method;
        this.path = b.path;
        this.pathVariables = Map.copyOf(b.pathVariables);
        this.query = new LinkedMultiValueMap<>(b.query);
        this.headers = HttpHeaders.readOnlyHttpHeaders(b.headers);
        this.bodyType = b.bodyType;
        this.body = b.body;
        this.contentType = b.contentType;
        this.accept = List.copyOf(b.accept);
        this.retryOnServerError = b.retryOnServerError;
    }

    public static Builder get(String path) {
        return new Builder(HttpMethod.GET, path);
    }

    public static Builder post(String path) {
        return new Builder(HttpMethod.POST, path);
    }

    public static Builder put(String path) {
        return new Builder(HttpMethod.PUT, path);
    }

    public static Builder patch(String path) {
        return new Builder(HttpMethod.PATCH, path);
    }

    public static Builder delete(String path) {
        return new Builder(HttpMethod.DELETE, path);
    }

    public static Builder of(HttpMethod method, String path) {
        return new Builder(method, path);
    }

    /** Operation name for logs, e.g. "sml.ocr". */
    public String name() {
        return name;
    }

    public HttpMethod method() {
        return method;
    }

    /** Path template relative to the base URL, e.g. /api/v1/items/{id}. */
    public String path() {
        return path;
    }

    public Map<String, Object> pathVariables() {
        return pathVariables;
    }

    public MultiValueMap<String, String> query() {
        return new LinkedMultiValueMap<>(query);
    }

    public HttpHeaders headers() {
        return headers;
    }

    public BodyType bodyType() {
        return bodyType;
    }

    public Object body() {
        return body;
    }

    public MediaType contentType() {
        return contentType;
    }

    public List<MediaType> accept() {
        return accept;
    }

    /** Extra attempts after an HTTP 5xx (0 = never retry). Timeouts and refused connections are never retried. */
    public int retryOnServerError() {
        return retryOnServerError;
    }

    @Override
    public String toString() {
        return "RestRequest[" + name + ": " + method + " " + path + "]";
    }

    public static final class Builder {

        private String name;
        private final HttpMethod method;
        private final String path;
        private final Map<String, Object> pathVariables = new LinkedHashMap<>();
        private final MultiValueMap<String, String> query = new LinkedMultiValueMap<>();
        private final HttpHeaders headers = new HttpHeaders();
        private BodyType bodyType = BodyType.NONE;
        private Object body;
        private MediaType contentType;
        private List<MediaType> accept = List.of(MediaType.APPLICATION_JSON);
        private int retryOnServerError;

        private Builder(HttpMethod method, String path) {
            this.method = Objects.requireNonNull(method, "method");
            Objects.requireNonNull(path, "path");
            if (!path.startsWith("/") || path.startsWith("//") || path.contains("://")) {
                throw new IllegalArgumentException("path must be relative to the base URL and start with one '/'");
            }
            this.path = path;
        }

        public Builder name(String name) {
            this.name = name;
            return this;
        }

        /** Fills {name} in the path; the value is URL-encoded. */
        public Builder pathVar(String name, Object value) {
            pathVariables.put(name, Objects.requireNonNull(value, () -> "path variable " + name));
            return this;
        }

        /** Adds ?name=value (URL-encoded). A null value is skipped, so optional params need no if. */
        public Builder query(String name, Object value) {
            if (value != null) {
                query.add(name, String.valueOf(value));
            }
            return this;
        }

        public Builder queryAll(Map<String, ?> params) {
            params.forEach(this::query);
            return this;
        }

        public Builder header(String name, String value) {
            if (HttpHeaders.AUTHORIZATION.equalsIgnoreCase(name)) {
                throw new IllegalArgumentException("Use RestAuth for the Authorization header");
            }
            if (value != null) {
                headers.add(name, value);
            }
            return this;
        }

        public Builder accept(MediaType... types) {
            this.accept = Arrays.asList(types);
            return this;
        }

        /** JSON body: any object Jackson can write (records, maps, ...). */
        public Builder jsonBody(Object value) {
            return body(BodyType.JSON, Objects.requireNonNull(value, "body"), MediaType.APPLICATION_JSON);
        }

        /** application/x-www-form-urlencoded body. */
        public Builder formBody(Map<String, String> fields) {
            LinkedMultiValueMap<String, String> form = new LinkedMultiValueMap<>();
            fields.forEach(form::add);
            return body(BodyType.FORM, form, MediaType.APPLICATION_FORM_URLENCODED);
        }

        /** Raw bytes with their content type. */
        public Builder bytesBody(byte[] value, MediaType type) {
            return body(BodyType.BYTES, Objects.requireNonNull(value, "body").clone(), Objects.requireNonNull(type));
        }

        private Builder body(BodyType type, Object value, MediaType mediaType) {
            if (method == HttpMethod.GET || method == HttpMethod.HEAD) {
                throw new IllegalArgumentException(method + " requests have no body");
            }
            this.bodyType = type;
            this.body = value;
            this.contentType = mediaType;
            return this;
        }

        public Builder retryOnServerError(int extraAttempts) {
            if (extraAttempts < 0 || extraAttempts > 3) {
                throw new IllegalArgumentException("retryOnServerError must be 0..3");
            }
            this.retryOnServerError = extraAttempts;
            return this;
        }

        public RestRequest build() {
            return new RestRequest(this);
        }
    }
}
