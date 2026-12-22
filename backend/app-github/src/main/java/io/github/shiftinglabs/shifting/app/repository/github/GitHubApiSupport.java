/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.shiftinglabs.shifting.app.repository.github;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.type.LogicalType;
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.core.hosting.WriteAuthorization;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriBuilder;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/**
 * Shared GitHub client mechanics: authenticated requests, PAT guards,
 * readable API error translation, and issue-type response decoding.
 */
final class GitHubApiSupport
{
    private static final Logger log = LoggerFactory.getLogger(GitHubApiSupport.class);
    private static final ObjectMapper ERROR_MAPPER = new ObjectMapper();
    // Matches the RestClient's own decoding: GitHub adds fields to its answers at any time.
    static final ObjectMapper LENIENT_JSON = JsonMapper.builder().addModule(new Jdk8Module()).addModule(new JavaTimeModule())
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    /** Max chars of an error body we log. GitHub's JSON errors are tiny; its
     *  transient 5xx "unicorn" pages are large HTML blobs (inline base64
     *  images and all) that carry nothing actionable, so we collapse those. */
    private static final int MAX_LOGGED_BODY = 1000;

    private static final String WRITE_AUTHORIZATION = WriteAuthorization.class.getName();

    private GitHubApiSupport() {}

    static ClientHttpRequestInterceptor authorizeWrites()
    {
        return (request, body, execution) -> {
            if (request.getAttributes().get(WRITE_AUTHORIZATION) instanceof WriteAuthorization authorization) {
                authorization.beforeWrite();
            }
            return execution.execute(request, body);
        };
    }

    static RestClient.ResponseSpec send(RestClient client, HttpMethod method, String pat, Object body, WriteAuthorization authorization,
            String uri, Object... uriVariables)
    {
        return client.method(method).uri(uri, uriVariables).header("Authorization", authorization(pat)).contentType(MediaType.APPLICATION_JSON)
                .attribute(WRITE_AUTHORIZATION, authorization).body(body).retrieve();
    }

    static RestClient.ResponseSpec graphql(RestClient client, String pat, String query, Object variables, WriteAuthorization authorization)
    {
        return client.post().header("Authorization", authorization(pat)).attribute(WRITE_AUTHORIZATION, authorization)
                .body(ImmutableMap.of("query", query, "variables", variables)).retrieve();
    }

    /**
     * Decodes evidence that must be complete: a missing or null value fails unless its record component is an {@code Optional}, and so
     * does a scalar of the wrong JSON type. Fields GitHub adds are still ignored.
     */
    static JsonMapper.Builder strictJson()
    {
        return JsonMapper.builder().addModule(new Jdk8Module()).addModule(new JavaTimeModule())
                .defaultSetterInfo(JsonSetter.Value.forContentNulls(Nulls.FAIL))
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                .enable(DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES, DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .withCoercionConfig(LogicalType.Boolean, config -> config.setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail))
                .withCoercionConfig(LogicalType.Textual, config -> config.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Float, CoercionAction.Fail).setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
                .withCoercionConfig(Integer.TYPE, config -> config.setCoercion(CoercionInputShape.String, CoercionAction.Fail));
    }

    static String authorization(String pat)
    {
        return "Bearer " + pat;
    }

    /** Starts an authenticated GET; the caller adds any conditional headers before {@code retrieve()}. */
    static RestClient.RequestHeadersSpec<?> get(RestClient client, String pat, String uri, Object... uriVariables)
    {
        return client.get().uri(uri, uriVariables).header("Authorization", authorization(pat));
    }

    static RestClient.RequestHeadersSpec<?> get(RestClient client, String pat, Function<UriBuilder, URI> uri)
    {
        return client.get().uri(uri).header("Authorization", authorization(pat));
    }

    static RestClient.RequestHeadersSpec<?> get(RestClient client, String pat, URI uri)
    {
        return client.get().uri(uri).header("Authorization", authorization(pat));
    }

    /** Sends an authenticated JSON write; the caller decodes the response. */
    static RestClient.ResponseSpec send(RestClient client, HttpMethod method, String pat, Object body, String uri, Object... uriVariables)
    {
        return client.method(method).uri(uri, uriVariables).header("Authorization", authorization(pat)).contentType(MediaType.APPLICATION_JSON).body(body).retrieve();
    }

    /** A decoded GraphQL answer. GitHub can answer 200 with errors beside partial or null data; an empty body carries neither. */
    record GraphQlResponse<T>(Optional<T> data, List<GraphQlError> errors)
    {
        GraphQlResponse
        {
            requireNonNull(data, "data is null");
            errors = Optional.ofNullable(errors).map(ImmutableList::copyOf).orElse(ImmutableList.of());
        }
    }

    record GraphQlError(Optional<String> type, Optional<String> message, List<Object> path)
    {
        GraphQlError
        {
            requireNonNull(type, "type is null");
            requireNonNull(message, "message is null");
            path = Optional.ofNullable(path).map(ImmutableList::copyOf).orElse(ImmutableList.of());
        }

        /** The top-level field that failed, such as one aliased repository of a batched query. */
        Optional<String> field()
        {
            return path.stream().findFirst().filter(String.class::isInstance).map(String.class::cast);
        }
    }

    /** Posts one GraphQL document with its variables; the caller decodes the response. */
    static RestClient.ResponseSpec graphql(RestClient client, String pat, String query, Object variables)
    {
        return client.post().header("Authorization", authorization(pat)).body(ImmutableMap.of("query", query, "variables", variables)).retrieve();
    }

    /**
     * Decodes a GraphQL answer whose {@code data} has the given shape; each caller keeps its own policy for errors and missing data.
     * An answer that cannot be read has no data and one empty error, so no caller mistakes it for a complete one.
     */
    static <T> GraphQlResponse<T> graphqlData(RestClient.ResponseSpec response, Class<T> dataType)
    {
        Optional<JsonNode> body = Optional.ofNullable(response.body(JsonNode.class));
        if (body.isEmpty()) {
            return new GraphQlResponse<>(Optional.empty(), ImmutableList.of());
        }
        try {
            if (!body.orElseThrow().path("errors").isNull()) {
                return LENIENT_JSON.treeToValue(body.orElseThrow(), LENIENT_JSON.getTypeFactory().constructParametricType(GraphQlResponse.class, dataType));
            }
        }
        catch (JsonProcessingException | IllegalArgumentException ignored) {
            // Falls through to the unreadable answer.
        }
        return new GraphQlResponse<>(Optional.empty(), ImmutableList.of(new GraphQlError(Optional.empty(), Optional.empty(), ImmutableList.of())));
    }

    /** A GraphQL list without the nulls GitHub leaves for items it could not read; a missing list has none. */
    static <T> List<T> presentNodes(List<T> nodes)
    {
        return Optional.ofNullable(nodes).stream().flatMap(List::stream).filter(Objects::nonNull).collect(toImmutableList());
    }

    /** Text GitHub sends blank where it has none. */
    static Optional<String> nonBlank(Optional<String> text)
    {
        return text.filter(value -> !value.isBlank());
    }

    /** GitHub answered with no body where one was required. */
    static <T> T requireBody(T body, String message)
    {
        if (body == null) {
            throw new ResponseStatusException(HttpStatusCode.valueOf(502), message);
        }
        return body;
    }

    static void requirePat(String pat)
    {
        if (pat == null || pat.isBlank()) {
            throw new ResponseStatusException(HttpStatusCode.valueOf(401), "GitHub PAT missing");
        }
    }

    /** GitHub names an issue type with a string or an object, depending on the endpoint; the field is absent where types are off. */
    static Optional<String> issueTypeName(JsonNode type)
    {
        return Optional.ofNullable(type).filter(value -> !value.isNull()).map(value -> value.isTextual() ? value.asText() : value.path("name").textValue());
    }

    /** Runs one GitHub call, translating API failures into readable exceptions. */
    static <T> T translating(Supplier<T> call)
    {
        try {
            return call.get();
        }
        catch (RestClientResponseException e) {
            throw toReadableException(e);
        }
    }

    static ResponseStatusException toReadableException(RestClientResponseException failure)
    {
        HttpStatusCode status = HttpStatusCode.valueOf(failure.getStatusCode().value());
        String fallback = switch (failure.getStatusCode().value()) {
            case 401 -> "GitHub rejected the PAT. Check that the token is valid and not expired.";
            case 403 -> "GitHub denied the request. The token may be missing scopes or you may be rate limited.";
            // 422 is reused across many endpoints (search query syntax, review
            // validation, "Can not approve your own pull request", etc.), so
            // fall back to GitHub's own message rather than guessing.
            default -> "GitHub API request failed with status " + failure.getStatusCode().value() + ".";
        };
        String responseBody = failure.getResponseBodyAsString();
        // Log GitHub's response so the real reason is recoverable even when
        // GitHub only sends a generic top-level message — but summarize HTML
        // error pages and oversized bodies so a transient 5xx doesn't dump a
        // whole markup blob into the log.
        if (failure.getStatusCode().value() == 404) {
            log.debug("GitHub API 404: {}", summarizeErrorBody(responseBody));
        }
        else {
            String requestId = Optional.ofNullable(failure.getResponseHeaders()).map(headers -> headers.getFirst("X-GitHub-Request-Id")).orElse("unavailable");
            log.warn("GitHub API {} failed: {} (GitHub request ID: {})", failure.getStatusCode().value(), summarizeErrorBody(responseBody), requestId);
        }
        Optional<String> githubMessage = extractGitHubErrorMessage(responseBody);
        String message = githubMessage.orElse(fallback);
        if (failure.getStatusCode().value() == 403 && githubMessage.filter("Resource not accessible by personal access token"::equals).isPresent()) {
            message = "The configured GitHub token cannot perform this action. "
                    + "Grant it access to this repository and the required write permissions, "
                    + "then update it in Settings → Credentials.";
        }
        return new ResponseStatusException(status, message, failure);
    }

    /**
     * Render an error body for the log: GitHub's small JSON errors verbatim,
     * but HTML error pages (transient 5xx "unicorn" pages) and anything
     * oversized collapsed to a one-line summary so the log stays readable.
     */
    static String summarizeErrorBody(String body)
    {
        if (body == null || body.isBlank()) {
            return "(empty body)";
        }
        String trimmed = body.strip();
        if (trimmed.startsWith("<")) {
            return "(HTML error page, " + body.length() + " bytes)";
        }
        if (trimmed.length() > MAX_LOGGED_BODY) {
            return trimmed.substring(0, MAX_LOGGED_BODY) + "… (truncated, " + trimmed.length() + " bytes)";
        }
        return trimmed;
    }

    /**
     * Pulls the human-readable message out of a GitHub error response. GitHub
     * returns {@code {"message": "...", "errors": [...], "documentation_url": "..."}};
     * we surface {@code message} and the first entry of {@code errors} when
     * present, whether that entry is a string or an object with a message.
     */
    static Optional<String> extractGitHubErrorMessage(String body)
    {
        if (body == null || body.isBlank()) {
            return Optional.empty();
        }
        try {
            JsonNode root = ERROR_MAPPER.readTree(body);
            Optional<String> top = Optional.ofNullable(root.path("message").asText(null)).filter(value -> !value.isBlank());
            JsonNode first = root.path("errors").path(0);
            // Review validation answers with plain strings ("Path could not be resolved"); most
            // other endpoints answer with objects carrying a message.
            Optional<String> detail = Optional.ofNullable(first.isTextual() ? first.textValue() : first.path("message").asText(null)).filter(value -> !value.isBlank());
            return top.map(message -> detail.map(value -> message + ": " + value).orElse(message));
        }
        catch (IOException | RuntimeException ignored) {
            return Optional.empty();
        }
    }
}
