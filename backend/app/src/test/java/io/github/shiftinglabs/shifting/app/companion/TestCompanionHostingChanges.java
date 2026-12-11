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
package io.github.shiftinglabs.shifting.app.companion;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.CommentChange;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.IssueState;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.MergeChange;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.ReactChange;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.RerunChange;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.ResolveChange;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.ReviewChange;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.ViewedChange;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubPullRequestWriteClient;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingReadSession;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.service.pr.UnsavedPullRequests;
import io.github.shiftinglabs.shifting.core.domain.MergeResult;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccess;
import io.github.shiftinglabs.shifting.core.hosting.HostingInstance;
import io.github.shiftinglabs.shifting.core.hosting.HostingProvider;
import io.github.shiftinglabs.shifting.core.hosting.HostingRepository;
import io.github.shiftinglabs.shifting.core.hosting.MergeStrategy;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestWriter;
import io.github.shiftinglabs.shifting.core.hosting.ReviewVerdict;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestCompanionHostingChanges
{
    private static final String HEAD = "a".repeat(40);
    private static final HostingRepository REPOSITORY = new HostingRepository(1, 1, "1", "owner/repo", URI.create("https://github.com/owner/repo"),
            URI.create("https://github.com/owner/repo.git"), Optional.empty(), Optional.of("main"));
    private final PullRequestService pulls = mock(PullRequestService.class);
    private final GitHubPullRequestWriteClient github = mock(GitHubPullRequestWriteClient.class);
    private final UnsavedPullRequests unsaved = mock(UnsavedPullRequests.class);
    private final CompanionHostingChanges changes = new CompanionHostingChanges(pulls, github, unsaved);

    @Test
    void mergesAsTheMacDoesAndSaysWhetherItMergedOrQueued()
    {
        PullRequestRead route = route(HostingProvider.GITHUB, "https://github.com", "https://api.github.com");
        when(pulls.storedPullRequestId(route)).thenReturn(9L);
        when(pulls.automaticMergeStrategy(route, "main")).thenReturn("queue");
        when(pulls.mergePullRequest(route, 9, "queue", HEAD)).thenReturn(MergeResult.enqueued("Added to merge queue"));
        assertThat(changes.pullRequest(route, HEAD, "main", new MergeChange())).isEqualTo("mergeQueued");

        when(pulls.mergePullRequest(route, 9, "queue", HEAD)).thenReturn(new MergeResult(null, false, "Required checks have not passed"));
        assertThatThrownBy(() -> changes.pullRequest(route, HEAD, "main", new MergeChange())).isInstanceOf(CompanionCommandExecutor.Refused.class)
                .hasMessage("Required checks have not passed");

        assertThat(changes.pullRequest(route, HEAD, "main", new ReviewChange("APPROVE", ""))).isEqualTo("reviewed");
        verify(pulls).submitReview(route, 9, "APPROVE", "", ImmutableList.of(), HEAD);
        assertThat(CompanionHostingChanges.atHead(new MergeChange())).isTrue();
        assertThat(CompanionHostingChanges.atHead(new ResolveChange("PRRT_1", true))).isFalse();
    }

    @Test
    void makesGitHubOnlyChangesWithTheMacsSignIn()
    {
        PullRequestRead route = route(HostingProvider.GITHUB, "https://github.com", "https://api.github.com");
        when(github.pullRequestNodeId("pat", PullRequestRef.of("owner", "repo", 7))).thenReturn(Optional.of("PR_7"));
        assertThat(changes.pullRequest(route, HEAD, null, new ViewedChange("src/app.ts", true))).isEqualTo("viewed");
        verify(github).setFileViewed("pat", "PR_7", "src/app.ts", true);
        assertThat(changes.pullRequest(route, HEAD, null, new RerunChange(77))).isEqualTo("rerun");
        verify(github).rerunJob("pat", RepoRef.of("owner", "repo"), 77);
        assertThat(changes.pullRequest(route, HEAD, null, new ResolveChange("PRRT_1", false))).isEqualTo("unresolved");
        verify(github).setReviewThreadResolved("pat", "PRRT_1", false);
        assertThat(changes.issue(route.target(), 160, new IssueState(Optional.empty()))).isEqualTo("reopened");
        verify(github).setIssueState("pat", PullRequestRef.of("owner", "repo", 160), Optional.empty());
    }

    @Test
    void aRepositoryThePhoneNamesChangesThroughGitHubsOwnCalls()
    {
        PullRequestRead route = route(HostingProvider.GITHUB, "https://github.com", "https://api.github.com");
        UnsavedPullRequests.Repository repository = new UnsavedPullRequests.Repository(5, route.target());
        PullRequestWriter writer = mock(PullRequestWriter.class);
        when(unsaved.writer(repository)).thenReturn(writer);
        when(writer.hasMergeQueue(route.target(), "main")).thenReturn(true);
        when(writer.merge(route.target(), 7, MergeStrategy.QUEUE, HEAD)).thenReturn(MergeResult.enqueued("Added to merge queue"));
        assertThat(changes.named(repository, 7, HEAD, "main", new MergeChange())).isEqualTo("mergeQueued");
        assertThat(changes.named(repository, 7, HEAD, null, new ReviewChange("APPROVE", ""))).isEqualTo("reviewed");
        verify(writer).submitReview(route.target(), 7, ReviewVerdict.APPROVE, "", ImmutableList.of(), HEAD);
        assertThat(changes.named(repository, 7, HEAD, null, new CommentChange("Thanks"))).isEqualTo("commented");
        verify(writer).comment(route.target(), 7, "Thanks");
        when(github.pullRequestNodeId("pat", PullRequestRef.of("owner", "repo", 7))).thenReturn(Optional.of("PR_7"));
        assertThat(changes.named(repository, 7, HEAD, null, new ViewedChange("src/app.ts", true))).isEqualTo("viewed");
        verify(pulls, never()).mergePullRequest(any(), anyLong(), anyString(), anyString());
        verify(pulls, never()).submitReview(any(), anyLong(), anyString(), anyString(), any(), anyString());
    }

    @Test
    void anotherHostKeepsItsChangesOnThePhone()
    {
        PullRequestRead route = route(HostingProvider.GITLAB, "https://gitlab.com", "https://gitlab.com/api/v4");
        assertThatThrownBy(() -> changes.pullRequest(route, HEAD, null, new ReactChange("IC_1", "HEART", true))).isInstanceOf(CompanionCommandExecutor.Refused.class)
                .hasMessage("Make this change from the phone; the Mac makes it only on GitHub");
        verify(github, never()).setReaction(anyString(), anyString(), anyString(), anyBoolean());
        verify(pulls, never()).mergePullRequest(any(), anyLong(), anyString(), anyString());
    }

    private static PullRequestRead route(HostingProvider provider, String web, String api)
    {
        HostingAccess access = new HostingAccess(new HostingInstance(1, provider, URI.create(web), URI.create(api)), "pat");
        return new PullRequestRead(new HostingReadSession(1, "scope", access), REPOSITORY, 7, "octocat");
    }
}
