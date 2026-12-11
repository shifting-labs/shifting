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

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.CheckJob;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.Commit;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.FoundPullRequest;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.Issue;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.JobStep;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.PullRequestCommits;
import io.github.shiftinglabs.shifting.app.repository.github.ConditionalList;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubActionsClient;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubActionsClient.JobTail;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubFinder;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubFinder.CheckCounts;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubFinder.FoundIssue;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubFinder.IssueComment;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubFinder.IssueDetail;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubFinder.PullRequestInvolvement;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubFinder.PullRequestPage;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubPullRequestReadClient;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.core.domain.DiffCommit;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

final class TestCompanionGitHubReader
{
    private static final Instant NOW = Instant.parse("2026-12-11T10:00:00Z");

    private final GitHubFinder finder = mock(GitHubFinder.class);
    private final GitHubPullRequestReadClient pullRequests = mock(GitHubPullRequestReadClient.class);
    private final GitHubActionsClient actions = mock(GitHubActionsClient.class);
    private final CredentialService credentials = mock(CredentialService.class);
    private final CompanionGitHubReader reader = new CompanionGitHubReader(finder, pullRequests, actions, credentials, new ObjectMapper().findAndRegisterModules(),
            Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void searchesWithTheHostsOwnSignInAndRefusesWhatAPhoneNeverAsks()
    {
        when(credentials.resolveGitHubToken()).thenReturn("pat");
        when(finder.pullRequests(eq("pat"), eq(List.of("owner/app")), eq(PullRequestInvolvement.AUTHORED), eq(false), eq("fix"), eq(false), eq(Optional.empty())))
                .thenReturn(new PullRequestPage("alex", List.of(new GitHubFinder.FoundPullRequest("owner/app", 7, "x".repeat(3000), "sam", "merged", false,
                        Instant.parse("2026-12-01T10:00:00Z"), Optional.of(Instant.parse("2026-12-02T10:00:00Z")), "abc", List.of(), false, Optional.empty(),
                        Optional.of("passing"), Optional.of(new CheckCounts(2, 0, 0)), Optional.of(1), List.of("bug"), Optional.empty())), Optional.of("bmV4dA")));
        FoundPullRequest row = reader.pullRequests(List.of("owner/app"), "authored", false, "fix", false, Optional.empty()).pullRequests().getFirst();
        assertThat(row.title()).hasSize(2000);
        assertThat(row.endedAt()).contains(Instant.parse("2026-12-02T10:00:00Z").toEpochMilli());
        assertThat(row.checkCounts()).contains(new CompanionReadContract.CheckCounts(2, 0, 0));

        GitHubFinder untouched = mock(GitHubFinder.class);
        GitHubPullRequestReadClient untouchedPullRequests = mock(GitHubPullRequestReadClient.class);
        GitHubActionsClient untouchedActions = mock(GitHubActionsClient.class);
        CompanionGitHubReader refusing = new CompanionGitHubReader(untouched, untouchedPullRequests, untouchedActions, credentials, new ObjectMapper(),
                Clock.fixed(NOW, ZoneOffset.UTC));
        for (List<String> repositories : List.of(List.<String>of(), List.of("owner/.."), List.of("../app"), List.of("owner"), List.of("owner/app/extra"))) {
            assertThatThrownBy(() -> refusing.pullRequests(repositories, "any", false, "", false, Optional.empty())).isInstanceOf(ResponseStatusException.class);
        }
        assertThatThrownBy(() -> refusing.pullRequests(List.of("owner/app"), "everyone", false, "", false, Optional.empty())).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> refusing.issues(List.of("owner/app"), "assigned", false, "a\nb", Optional.empty())).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> refusing.issues(List.of("owner/app"), "assigned", false, "", Optional.of(""))).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> refusing.issue("owner/app", 0)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> refusing.commits("owner/..", 7)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> refusing.job("owner/app", 7, 0)).isInstanceOf(ResponseStatusException.class);
        for (String path : List.of("", "../secrets", "src//a", "src/./a", "a\nb")) {
            assertThatThrownBy(() -> refusing.codeLines("owner/app", path, "main", 1, 1)).isInstanceOf(ResponseStatusException.class);
        }
        assertThatThrownBy(() -> refusing.codeLines("owner/app", "a", "main\n", 1, 1)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> refusing.codeLines("owner/app", "a", "main", 5, 4)).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(untouched, untouchedPullRequests, untouchedActions);
    }

    @Test
    void readsAPullRequestsCommitsACheckJobAndALinksLines()
    {
        when(credentials.resolveGitHubToken()).thenReturn("pat");
        PullRequestRef pullRequest = PullRequestRef.of("owner", "app", 7);
        when(pullRequests.fetchPrDiffCommits(eq("pat"), eq(pullRequest), any(), eq(Optional.empty())))
                .thenReturn(new ConditionalList<>(Optional.of(List.of(new DiffCommit("abc", "000", "Fix the upload\n\nLarge files failed.", null, NOW))), Optional.empty()));
        assertThat(reader.commits("owner/app", 7)).isEqualTo(new PullRequestCommits(1, NOW.toEpochMilli(), "owner/app", 7,
                List.of(new Commit("abc", "Fix the upload", "ghost", Optional.of(NOW.toEpochMilli()))), false));

        when(actions.jobTail("pat", pullRequest, 99, 8192)).thenReturn(new JobTail(List.of(new JobTail.Step("Test", "completed", Optional.of("failure"),
                Optional.of(NOW), Optional.empty())), "error: tests failed"));
        assertThat(reader.job("owner/app", 7, 99)).isEqualTo(new CheckJob(1, NOW.toEpochMilli(), "owner/app", 7, 99,
                List.of(new JobStep("Test", "completed", Optional.of("failure"), Optional.of(NOW.toEpochMilli()), Optional.empty())), "error: tests failed", false));

        // At most 4 lines, as the phone embeds them.
        when(pullRequests.fetchRepositoryFileLines("pat", RepoRef.of("owner", "app"), "src/Upload.java", "4f50ae6", 141, 144))
                .thenReturn(Optional.of(List.of("a", "b", "c", "x".repeat(3000))));
        assertThat(reader.codeLines("owner/app", "src/Upload.java", "4f50ae6", 141, 150).lines()).containsExactly("a", "b", "c", "x".repeat(2048));
    }

    @Test
    void aLongCommitListFitsOneAnswerByDroppingItsOldestCommits()
    {
        when(credentials.resolveGitHubToken()).thenReturn("pat");
        List<DiffCommit> commits = IntStream.range(0, 250).mapToObj(index -> new DiffCommit("sha" + index, null, "\"".repeat(256), "sam", NOW))
                .collect(toImmutableList());
        when(pullRequests.fetchPrDiffCommits(any(), any(), any(), any())).thenReturn(new ConditionalList<>(Optional.of(commits), Optional.empty()));
        PullRequestCommits answer = reader.commits("owner/app", 7);
        assertThat(answer.truncated()).isTrue();
        assertThat(answer.commits()).hasSizeBetween(1, 249);
        assertThat(answer.commits().getLast().sha()).isEqualTo("sha249");
    }

    @Test
    void anIssuePageFitsOneAnswerByDroppingItsOldestComments()
    {
        // Quotes double when written as JSON, so 30 long comments outgrow one answer.
        when(credentials.resolveGitHubToken()).thenReturn("pat");
        FoundIssue issue = new FoundIssue("owner/app", 12, "Uploads fail", "ghost", false, NOW, List.of(), Optional.of(30), Optional.empty());
        List<IssueComment> comments = IntStream.range(0, 30).mapToObj(index -> new IssueComment("sam", Optional.of(NOW), index + " " + "\"".repeat(5000)))
                .collect(toImmutableList());
        when(finder.issue("pat", "owner/app", 12)).thenReturn(Optional.of(new IssueDetail(issue, "\"".repeat(40_000), Optional.of("https://github.com/owner/app/issues/12"),
                comments, List.of("alex"), Optional.empty(), List.of())));
        Issue page = reader.issue("owner/app", 12);
        assertThat(page.truncated()).isTrue();
        assertThat(page.body()).hasSize(16 * 1024);
        assertThat(page.comments()).hasSizeBetween(1, 29);
        assertThat(page.comments().getLast().body()).startsWith("29 ").hasSize(2048);

        when(finder.issue(anyString(), anyString(), anyInt())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> reader.issue("owner/gone", 1)).isInstanceOf(ResponseStatusException.class);
        when(finder.issues(anyString(), any(), any(), anyBoolean(), anyString(), any())).thenReturn(new GitHubFinder.IssuePage(List.of(issue), Optional.empty()));
        assertThat(reader.issues(List.of("owner/app"), "mentioned", true, "", Optional.empty()).issues()).hasSize(1);
    }
}
