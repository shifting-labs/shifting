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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.domain.CreatedPullRequest;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccess;
import io.github.shiftinglabs.shifting.core.hosting.HostingInstance;
import io.github.shiftinglabs.shifting.core.hosting.HostingRepository;
import io.github.shiftinglabs.shifting.core.hosting.HostingTarget;
import io.github.shiftinglabs.shifting.core.hosting.MergeStrategy;
import io.github.shiftinglabs.shifting.core.hosting.ReviewVerdict;
import io.github.shiftinglabs.shifting.core.hosting.WriteAuthorization;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.core.hosting.HostingServer.GITHUB_COM;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class TestGitHubPullRequestWriter
        extends AbstractGitHubClientTest
{
    private static final RepoRef UPSTREAM = RepoRef.of("upstream", "project");
    private static final CreatedPullRequest CREATED = new CreatedPullRequest(900, 12, "https://github.com/upstream/project/pull/12");
    private static final Instant REVIEW_ATTEMPT = Instant.ofEpochSecond(1730000000L);
    private static final String REVIEWS_URL = "https://api.github.test/repos/upstream/project/pulls/12/reviews";
    private static final Clock CLOCK = Clock.fixed(REVIEW_ATTEMPT.plusMillis(250), ZoneOffset.UTC);

    private final GitHubPullRequestWriteClient writes = mock(GitHubPullRequestWriteClient.class);
    private final GitHubPullRequestWriter writer = new GitHubPullRequestWriter(mock(GitHubPullRequestReadClient.class), writes, mock(GitHubActionsClient.class),
            mock(GitHubAccountClient.class), CLOCK);
    private final HostingTarget target = new HostingTarget(
            new HostingAccess(new HostingInstance(1, GITHUB_COM.provider(), GITHUB_COM.webBaseUrl(), GITHUB_COM.apiBaseUrl()), "pat"),
            new HostingRepository(2, 1, "3", "upstream/project", URI.create("https://github.com/upstream/project"), URI.create("https://github.com/upstream/project.git"),
                    Optional.empty(), Optional.of("main")));

    @Test
    void keepsAnAuthorizedMergeOnGitHubWhenNativeAutoMergeIsUnavailable()
    {
        graphServer.expect(requestTo("https://api.github.test/graphql")).andRespond(withSuccess("""
                {"data":{"repository":{"pullRequest":{"id":"PR_1"}}}}
                """, MediaType.APPLICATION_JSON));
        graphServer.expect(requestTo("https://api.github.test/graphql")).andRespond(withSuccess("""
                {"data":{"enablePullRequestAutoMerge":null},"errors":[{"type":"UNPROCESSABLE","message":"Pull request is in unstable status"}]}
                """, MediaType.APPLICATION_JSON));
        Runnable guard = mock(Runnable.class);

        assertThatThrownBy(() -> writerWithHttpClients().merge(target, 12, MergeStrategy.WHEN_READY, "head", new WriteAuthorization(guard)))
                .isExactlyInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("GitHub enablePullRequestAutoMerge failed");
        verify(guard).run();
    }

    @Test
    void namesABranchOfTheTargetRepositoryByItself()
    {
        when(writes.createPullRequest("pat", UPSTREAM, "feature", "main", "Title", "Body", true)).thenReturn(CREATED);

        assertThat(writer.create(target, RepoRef.of("Upstream", "Project"), "feature", "main", "Title", "Body", true)).isEqualTo(CREATED);
    }

    @Test
    void createsABranchOnceAndRefusesOneAtAnotherCommit()
    {
        RepoRef fork = RepoRef.of("contributor", "project");
        when(writes.branchHead("pat", fork, "fix-cache")).thenReturn(Optional.empty(), Optional.of("abc"), Optional.of("def"));

        writer.createBranch(target, fork, "fix-cache", "abc");
        writer.createBranch(target, fork, "fix-cache", "abc");
        assertThatThrownBy(() -> writer.createBranch(target, fork, "fix-cache", "abc"))
                .hasMessageContaining("contributor/project already has a branch fix-cache at another commit");

        verify(writes, times(1)).createBranch("pat", fork, "fix-cache", "abc");
    }

    @Test
    void namesAForkBranchByItsOwner()
    {
        when(writes.createPullRequest("pat", UPSTREAM, "contributor:feature", "release", "Title", "Body", false)).thenReturn(CREATED);

        assertThat(writer.create(target, RepoRef.of("contributor", "project"), "feature", "release", "Title", "Body", false)).isEqualTo(CREATED);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void confirmsAnApprovalThatGitHubSavedBeforeReturningBadGateway(boolean authorized)
    {
        server.expect(requestTo(REVIEWS_URL))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.BAD_GATEWAY).contentType(MediaType.APPLICATION_JSON).body("""
                        {"message":"Server Error"}
                        """));
        expectReviewRead(review("Reviewer", "head", REVIEW_ATTEMPT, "APPROVED", ""));
        GitHubPullRequestWriter remote = writerWithHttpClients();

        var submitted = authorized
                ? remote.approve(target, 12, "head", new WriteAuthorization(() -> {}))
                : remote.submitReview(target, 12, ReviewVerdict.APPROVE, "", ImmutableList.of(), "head");

        assertThat(submitted.review()).hasValueSatisfying(review -> {
            assertThat(review.remoteId()).isEqualTo(3_000_000_007L);
            assertThat(review.state()).isEqualTo("APPROVED");
            assertThat(review.commitId()).isEqualTo("head");
        });
    }

    @ParameterizedTest
    @CsvSource({
            "reviewer, head, -1, APPROVED, ''",
            "reviewer, other-head, 0, APPROVED, ''",
            "someone-else, head, 0, APPROVED, ''",
            "reviewer, head, 0, DISMISSED, ''",
            "reviewer, head, 0, APPROVED, 'Has a comment'",
    })
    void retainsTheWriteErrorWhenTheRemoteReviewDoesNotConfirmTheAttempt(String author, String commit, long secondsFromAttempt, String state, String body)
    {
        server.expect(requestTo(REVIEWS_URL))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        expectReviewRead(review(author, commit, REVIEW_ATTEMPT.plusSeconds(secondsFromAttempt), state, body));

        assertThatThrownBy(() -> writerWithHttpClients().submitReview(target, 12, ReviewVerdict.APPROVE, "", ImmutableList.of(), "head"))
                .isInstanceOfSatisfying(ResponseStatusException.class, failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR));
    }

    @Test
    void retainsTheWriteErrorWhenGitHubHasNoViewerReview()
    {
        server.expect(requestTo(REVIEWS_URL)).andExpect(method(HttpMethod.POST)).andRespond(withStatus(HttpStatus.BAD_GATEWAY));
        expectReviewRead("[]");

        assertThatThrownBy(() -> writerWithHttpClients().submitReview(target, 12, ReviewVerdict.APPROVE, "", ImmutableList.of(), "head"))
                .isInstanceOfSatisfying(ResponseStatusException.class, failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY));
    }

    private GitHubPullRequestWriter writerWithHttpClients()
    {
        return new GitHubPullRequestWriter(new GitHubPullRequestReadClient(restClient, graphQlClient), new GitHubPullRequestWriteClient(restClient, graphQlClient),
                mock(GitHubActionsClient.class), new GitHubAccountClient(restClient, graphQlClient), CLOCK);
    }

    private void expectReviewRead(String response)
    {
        server.expect(requestTo("https://api.github.test/user"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer pat"))
                .andRespond(withSuccess("""
                        {"id":7,"login":"reviewer","type":"User"}
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo(REVIEWS_URL + "?per_page=100&page=1"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer pat"))
                .andRespond(withSuccess(response, MediaType.APPLICATION_JSON));
    }

    private static String review(String author, String commit, Instant submittedAt, String state, String body)
    {
        return """
                [{"id":3000000007,"state":"%s","body":"%s","submitted_at":"%s","commit_id":"%s","user":{"login":"%s","type":"User"}}]
                """.formatted(state, body, submittedAt, commit, author);
    }
}
