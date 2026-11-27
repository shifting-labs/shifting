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

import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccess;
import io.github.shiftinglabs.shifting.core.hosting.HostingInstance;
import io.github.shiftinglabs.shifting.core.hosting.HostingRepository;
import io.github.shiftinglabs.shifting.core.hosting.HostingTarget;
import io.github.shiftinglabs.shifting.core.hosting.MergeStrategy;
import io.github.shiftinglabs.shifting.core.hosting.WriteAuthorization;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.time.Clock;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static io.github.shiftinglabs.shifting.core.hosting.HostingServer.GITHUB_COM;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class TestGitHubWriteAuthorization
        extends AbstractGitHubClientTest
{
    private final GitHubPullRequestWriteClient client = new GitHubPullRequestWriteClient(restClient, graphQlClient);
    private final PullRequestRef ref = PullRequestRef.of("sample", "project", 7);
    private final HostingTarget target = new HostingTarget(
            new HostingAccess(new HostingInstance(1, GITHUB_COM.provider(), GITHUB_COM.webBaseUrl(), GITHUB_COM.apiBaseUrl()), "pat"),
            new HostingRepository(2, 1, "3", "sample/project", URI.create("https://github.com/sample/project"), URI.create("https://github.com/sample/project.git"),
                    Optional.empty(), Optional.of("main")));

    @Test
    void expiryDuringNodeLookupPreventsTheFollowingAutoMergeMutation()
    {
        AtomicBoolean current = new AtomicBoolean(true);
        graphServer.expect(requestTo("https://api.github.test/graphql")).andRespond(request -> {
            current.set(false);
            return withSuccess("{\"data\":{\"repository\":{\"pullRequest\":{\"id\":\"PR_7\"}}}}", MediaType.APPLICATION_JSON).createResponse(request);
        });
        var writer = new GitHubPullRequestWriter(mock(GitHubPullRequestReadClient.class), client, mock(GitHubActionsClient.class),
                mock(GitHubAccountClient.class), Clock.systemUTC());
        assertThatThrownBy(() -> writer.merge(target, 7, MergeStrategy.WHEN_READY, "head", authorization(current)))
                .isInstanceOf(WriteAuthorization.Refused.class);
    }

    @Test
    void revocationDuringFallbackLookupDoesNotCallTheQueueOrClaimNoWriteWasAttempted()
    {
        AtomicBoolean current = new AtomicBoolean(true);
        // A default merge first reads which methods the repository allows.
        graphServer.expect(requestTo("https://api.github.test/graphql"))
                .andRespond(withSuccess("{\"data\":{\"repository\":{\"rebaseMergeAllowed\":true,\"squashMergeAllowed\":true,\"mergeCommitAllowed\":true}}}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://api.github.test/repos/sample/project/pulls/7/merge"))
                .andRespond(withStatus(HttpStatus.METHOD_NOT_ALLOWED).contentType(MediaType.APPLICATION_JSON).body("{\"message\":\"Use merge queue\"}"));
        graphServer.expect(requestTo("https://api.github.test/graphql")).andRespond(request -> {
            current.set(false);
            return withSuccess("{\"data\":{\"repository\":{\"pullRequest\":{\"id\":\"PR_7\"}}}}", MediaType.APPLICATION_JSON).createResponse(request);
        });
        var writer = new GitHubPullRequestWriter(mock(GitHubPullRequestReadClient.class), client, mock(GitHubActionsClient.class),
                mock(GitHubAccountClient.class), Clock.systemUTC());
        assertThatThrownBy(() -> writer.merge(target, 7, MergeStrategy.DEFAULT, "head", authorization(current)))
                .isInstanceOf(IllegalStateException.class).isNotInstanceOf(WriteAuthorization.Refused.class);
    }

    @Test
    void refusalAfterAnEarlierWriteAttemptIsNeverASafeRejection()
    {
        AtomicBoolean current = new AtomicBoolean(true);
        WriteAuthorization authorization = authorization(current);
        server.expect(requestTo("https://api.github.test/repos/sample/project/pulls/7")).andRespond(withSuccess());
        client.closePullRequest("pat", ref, authorization);
        current.set(false);
        assertThatThrownBy(() -> client.closePullRequest("pat", ref, authorization))
                .isInstanceOf(IllegalStateException.class).isNotInstanceOf(WriteAuthorization.Refused.class);
    }

    @Test
    void revocationWhileWaitingForGitHubCapacityPreventsHttpExecution()
            throws Exception
    {
        CountDownLatch reading = new CountDownLatch(1);
        CountDownLatch closing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean current = new AtomicBoolean(true);
        RestClient.Builder builder = RestClient.builder().baseUrl("https://api.github.test")
                .requestInterceptor((request, body, execution) -> {
                    if (request.getMethod() == HttpMethod.PATCH) {
                        closing.countDown();
                    }
                    return execution.execute(request, body);
                }).requestInterceptor(new GitHubRateLimitInterceptor(Clock.systemUTC(), 1));
        MockRestServiceServer bounded = MockRestServiceServer.bindTo(builder).build();
        bounded.expect(requestTo("https://api.github.test/held-read")).andRespond(request -> {
            reading.countDown();
            try {
                assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            }
            catch (InterruptedException failure) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(failure);
            }
            return withSuccess("read", MediaType.TEXT_PLAIN).createResponse(request);
        });
        RestClient rest = builder.build();
        var writes = new GitHubPullRequestWriteClient(rest, graphQlClient);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var held = executor.submit(() -> rest.get().uri("/held-read").header("Authorization", "Bearer pat").retrieve().body(String.class));
            assertThat(reading.await(10, TimeUnit.SECONDS)).isTrue();
            var write = executor.submit(() -> writes.closePullRequest("pat", ref, authorization(current)));
            try {
                assertThat(closing.await(10, TimeUnit.SECONDS)).isTrue();
                current.set(false);
            }
            finally {
                release.countDown();
            }
            assertThat(held.get(10, TimeUnit.SECONDS)).isEqualTo("read");
            assertThatThrownBy(() -> write.get(10, TimeUnit.SECONDS)).hasCauseInstanceOf(WriteAuthorization.Refused.class);
        }
        finally {
            release.countDown();
        }
        bounded.verify();
    }

    private static WriteAuthorization authorization(AtomicBoolean current)
    {
        return new WriteAuthorization(() -> {
            if (!current.get()) {
                throw new IllegalStateException("Expired or revoked");
            }
        });
    }
}
