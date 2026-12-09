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

import io.github.shiftinglabs.shifting.core.hosting.HostingFailure;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.zip.GZIPOutputStream;

import static io.github.shiftinglabs.shifting.core.hosting.HostingFailure.Kind.RATE_LIMITED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.MockRestServiceServer.bindTo;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class TestGitHubHostingTransport
{
    private static final Instant NOW = Instant.parse("2026-12-09T00:00:00Z");
    private static final String PULL = "https://api.github.com/repos/owner/repo/pulls/7";

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final GitHubRateLimitInterceptor interceptor = new GitHubRateLimitInterceptor(clock, 4);
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = bindTo(builder).build();
    private final GitHubHostingTransport transport = new GitHubHostingTransport(builder, interceptor, clock);

    @Test
    void sendsPluginReadsCompressedAndCountsThemWithTheAppsOwnRequests()
            throws Exception
    {
        server.expect(once(), requestTo(PULL))
                .andExpect(header("Accept-Encoding", "gzip"))
                .andExpect(header("If-None-Match", "\"tag\""))
                .andRespond(withSuccess(gzip("{\"number\":7}"), MediaType.APPLICATION_JSON).header("Content-Encoding", "gzip").header("ETag", "\"next\""));

        HttpResponse<byte[]> response = transport.send(read().header("If-None-Match", "\"tag\"").build());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).asString(StandardCharsets.UTF_8).isEqualTo("{\"number\":7}");
        assertThat(response.headers().firstValue("etag")).contains("\"next\"");
        assertThat(interceptor.snapshot("pat").requests()).singleElement().satisfies(count -> {
            assertThat(count.family()).isEqualTo("pr-details");
            assertThat(count.count()).isEqualTo(1);
        });
        server.verify();
    }

    @Test
    void aRefusalPausesLaterPluginReadsWithoutSendingThem()
            throws Exception
    {
        server.expect(once(), requestTo(PULL)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "30"));

        assertThatThrownBy(() -> transport.send(read().build()))
                .isInstanceOfSatisfying(HostingFailure.class, failure -> {
                    assertThat(failure.kind()).isEqualTo(RATE_LIMITED);
                    assertThat(failure.retryAfter()).contains(Duration.ofSeconds(30));
                });
        assertThatThrownBy(() -> transport.send(read().build()))
                .isInstanceOfSatisfying(HostingFailure.class, failure -> assertThat(failure.kind()).isEqualTo(RATE_LIMITED));
        assertThat(interceptor.snapshot("pat").cooldowns()).containsKey("secondary");
        server.verify();
    }

    private static HttpRequest.Builder read()
    {
        return HttpRequest.newBuilder(URI.create(PULL)).header("Authorization", "Bearer pat").GET();
    }

    private static byte[] gzip(String body)
            throws IOException
    {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream out = new GZIPOutputStream(bytes)) {
            out.write(body.getBytes(StandardCharsets.UTF_8));
        }
        return bytes.toByteArray();
    }
}
