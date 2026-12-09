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

import com.google.common.base.Throwables;
import io.github.shiftinglabs.shifting.core.hosting.HostingFailure;
import io.github.shiftinglabs.shifting.core.hosting.HostingTransport;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import javax.net.ssl.SSLSession;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.hosting.HostingFailure.Kind.RATE_LIMITED;
import static java.util.Objects.requireNonNull;

/** Sends the hosting plugin's GitHub reads through the request budget, compression and accounting the app's own clients share. */
@Component
public final class GitHubHostingTransport
        implements HostingTransport
{
    private final RestClient client;
    private final Clock clock;

    @Autowired
    public GitHubHostingTransport(GitHubRateLimitInterceptor rateLimit, Clock clock)
    {
        this(RestClient.builder().requestFactory(requestFactory()), rateLimit, clock);
    }

    GitHubHostingTransport(RestClient.Builder client, GitHubRateLimitInterceptor rateLimit, Clock clock)
    {
        this.client = client.requestInterceptor(requireNonNull(rateLimit, "rateLimit is null")).build();
        this.clock = requireNonNull(clock, "clock is null");
    }

    private static ClientHttpRequestFactory requestFactory()
    {
        // The request carries the account's token, so a redirect is answered to the plugin, never followed.
        HttpClient http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(30));
        return factory;
    }

    @Override
    public HttpResponse<byte[]> send(HttpRequest request)
            throws IOException
    {
        checkArgument(request.method().equals("GET"), "only reads go through the hosting transport");
        try {
            return client.get()
                    .uri(request.uri())
                    .headers(headers -> request.headers().map().forEach(headers::addAll))
                    .exchange((ignored, response) -> new Response(request, response.getStatusCode().value(),
                            HttpHeaders.of(response.getHeaders(), (name, value) -> true), response.getBody().readAllBytes()));
        }
        catch (ResourceAccessException failure) {
            throw Optional.ofNullable(failure.getCause()).filter(IOException.class::isInstance).map(IOException.class::cast).orElseGet(() -> new IOException(failure));
        }
        catch (RuntimeException failure) {
            Optional<GitHubRateLimitException> limit = Throwables.getCausalChain(failure).stream()
                    .filter(GitHubRateLimitException.class::isInstance).map(GitHubRateLimitException.class::cast).findFirst();
            if (limit.isEmpty()) {
                throw failure;
            }
            Duration wait = Duration.between(clock.instant(), limit.orElseThrow().resetAt());
            throw new HostingFailure(RATE_LIMITED, "GitHub rate limit reached", Optional.of(wait.isNegative() ? Duration.ZERO : wait));
        }
    }

    private record Response(HttpRequest request, int statusCode, HttpHeaders headers, byte[] body)
            implements HttpResponse<byte[]>
    {
        @Override
        public Optional<HttpResponse<byte[]>> previousResponse()
        {
            return Optional.empty();
        }

        @Override
        public Optional<SSLSession> sslSession()
        {
            return Optional.empty();
        }

        @Override
        public URI uri()
        {
            return request.uri();
        }

        @Override
        public HttpClient.Version version()
        {
            return HttpClient.Version.HTTP_1_1;
        }
    }
}
