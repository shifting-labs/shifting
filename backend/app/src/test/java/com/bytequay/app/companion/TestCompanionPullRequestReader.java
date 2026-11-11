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
package com.bytequay.app.companion;

import com.bytequay.agent.core.AgentTask;
import com.bytequay.agent.core.AgentTaskDefaults;
import com.bytequay.agent.core.RepositoryIdentity;
import com.bytequay.agent.core.TaskId;
import com.bytequay.agent.core.store.AgentTaskStore;
import com.bytequay.agent.spi.AgentLaneId;
import com.bytequay.agent.spi.AgentPermissionPolicy;
import com.bytequay.app.workspace.WorkspaceHostingService;
import com.bytequay.core.domain.CachedPrMetadata;
import com.bytequay.core.domain.FetchedPullRequest;
import com.bytequay.core.domain.PrCheckRunState;
import com.bytequay.core.domain.PrDetailFreshness;
import com.bytequay.core.domain.PrRawDetail;
import com.bytequay.core.domain.PullRequest;
import com.bytequay.core.domain.PullRequestTask;
import com.bytequay.core.hosting.HostingPullRequest;
import com.bytequay.core.hosting.HostingPullRequestSnapshot;
import com.bytequay.core.hosting.WorkspaceHostingBinding;
import com.bytequay.core.review.AgentReview;
import com.bytequay.core.review.AgentReviewStore;
import com.bytequay.core.store.PrDetailStore;
import com.bytequay.core.store.PullRequestStore;
import com.bytequay.core.store.PullRequestTaskStore;
import com.bytequay.core.store.WorkspaceStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

import static com.bytequay.agent.core.AgentTaskFixtures.created;
import static com.bytequay.core.hosting.HostingPullRequestSnapshot.CONNECTED_ACCOUNT;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TestCompanionPullRequestReader
{
    private static final Instant NOW = Instant.ofEpochSecond(1_800_000_000);
    private static final String HEAD = "a".repeat(40);
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private final CompanionCatalogService catalog = mock(CompanionCatalogService.class);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final WorkspaceHostingService hosting = mock(WorkspaceHostingService.class);
    private final PullRequestStore rows = mock(PullRequestStore.class);
    private final PrDetailStore details = mock(PrDetailStore.class);
    private final PullRequestTaskStore assignments = mock(PullRequestTaskStore.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final AgentReviewStore reviews = mock(AgentReviewStore.class);
    private final CompanionPullRequestReader reader = new CompanionPullRequestReader(catalog, workspaces, hosting, rows, details,
            assignments, tasks, reviews, MAPPER, Clock.fixed(NOW, ZoneOffset.UTC));
    private final PrRawDetail raw = new PrRawDetail("Change", "https://github.com/example/project/pull/7", "open", "alice", "", NOW, NOW, null,
            "Body", ImmutableList.of(), ImmutableMap.of(), ImmutableList.of(), null, false, null, null, 1, 1, 1, 1, ImmutableList.of("bob"), HEAD, "feature", "main");

    @BeforeEach
    void setup()
    {
        when(catalog.watchedWorkspace("workspace")).thenReturn(TestCompanionCatalogService.workspace("workspace", "Project"));
        when(workspaces.findHostingBinding("workspace")).thenReturn(Optional.of(new WorkspaceHostingBinding("workspace", 8, 70, Optional.empty())));
        when(hosting.cachedPullRequest("workspace", 7)).thenReturn(Optional.of(snapshot(8)));
        when(rows.findByHostingRepository(70, 7)).thenReturn(Optional.of(TestCompanionCatalogService.row(snapshot(8).pullRequest())));
    }

    @Test
    void exactAccountAndHeadMatchExposeOnlyCachedChecksAndPermission()
            throws Exception
    {
        when(details.findMetadata(42)).thenReturn(Optional.of(new CachedPrMetadata(raw, Optional.of("8:hosting-account:70"), Optional.of(true), ImmutableList.of())));
        when(details.findFreshness(42)).thenReturn(new PrDetailFreshness(Optional.of(NOW), Optional.empty(), Optional.of(NOW), Optional.empty()));
        when(details.findCheckRuns(ImmutableSet.of(42L))).thenReturn(ImmutableMap.of(42L,
                ImmutableList.of(new PrCheckRunState(9L, "Tests", "completed", "success", "https://example.com/private-log", "check", NOW, NOW))));
        var result = reader.detail("workspace", 7);
        assertThat(result.expectedHead()).contains(HEAD);
        assertThat(result.headRef()).contains("feature");
        assertThat(result.baseRef()).contains("main");
        assertThat(result.linksComplete()).isTrue();
        assertThat(result.viewerCanWrite()).contains(true);
        assertThat(result.checks()).hasSize(1);
        assertThat(result.checksComplete()).isTrue();
        assertThat(result.requestedReviewers()).containsExactly("bob");
        assertThat(result.stale()).isFalse();
        assertThat(MAPPER.writeValueAsString(result)).doesNotContain("private-log", "timeline", "patch");
        verify(details, never()).find(42);
        verify(hosting, never()).readPullRequest(any(), anyInt());
    }

    @ParameterizedTest
    @CsvSource({"closed,29", "closed,31", "merged,29", "merged,31"})
    void directNavigationKeepsTheOriginalCardDeadlineWithoutExpiringRequestedDetail(String state, int daysAgo)
    {
        Instant endedAt = NOW.minus(Duration.ofDays(daysAgo));
        Instant mergedAt = state.equals("merged") ? endedAt : null;
        var summary = new FetchedPullRequest(11L, "example/project", 7, "Renamed change", "alice", "https://github.com/example/project/pull/7", NOW, NOW,
                PullRequest.Origin.AUTHORED, ImmutableList.of(), ImmutableMap.of(), false, state, endedAt, mergedAt, ImmutableList.of("bob"), null, null, "feature");
        var detail = new PrRawDetail("Renamed change", "https://github.com/example/project/pull/7", state, "alice", "", NOW, NOW, mergedAt,
                "Body", ImmutableList.of(), ImmutableMap.of(), ImmutableList.of(), null, false, null, null, 1, 1, 1, 1, ImmutableList.of("bob"), HEAD, "feature", "main");
        when(hosting.cachedPullRequest("workspace", 7)).thenReturn(Optional.of(new HostingPullRequestSnapshot(
                new HostingPullRequest(12, 70, 7), 8, CONNECTED_ACCOUNT, summary, detail, Optional.empty(), NOW)));
        var result = reader.detail("workspace", 7);
        assertThat(result.cardExpiresAt()).contains(endedAt.plus(Duration.ofDays(30)).toEpochMilli());
        assertThat(result.body()).isEqualTo("Body");
        assertThat(result.validatedAt()).isEqualTo(NOW.toEpochMilli());
    }

    @Test
    void anotherAccountsDetailNeverClaimsPermissionOrChecks()
    {
        when(details.findMetadata(42)).thenReturn(Optional.of(new CachedPrMetadata(raw, Optional.of("9:hosting-account:70"), Optional.of(true), ImmutableList.of())));
        var result = reader.detail("workspace", 7);
        assertThat(result.expectedHead()).contains(HEAD);
        assertThat(result.viewerCanWrite()).isEmpty();
        assertThat(result.checksComplete()).isFalse();
        assertThat(result.checks()).isEmpty();
        verify(details, never()).findCheckRuns(anySet());
        assertThat(result.linksComplete()).isFalse();
        verifyNoInteractions(assignments, tasks, reviews);
    }

    @Test
    void aSnapshotFromAnotherBindingIsRejectedBeforeReadingSharedDetail()
    {
        when(hosting.cachedPullRequest("workspace", 7)).thenReturn(Optional.of(snapshot(9)));
        assertThatThrownBy(() -> reader.detail("workspace", 7)).isInstanceOf(CompanionReadUnavailable.class);
        verify(details, never()).findMetadata(42);
    }

    @Test
    void absentCacheDoesNotInvalidateAPreviouslyReceivedView()
    {
        when(hosting.cachedPullRequest("workspace", 7)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> reader.detail("workspace", 7)).isExactlyInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(details);
    }

    @Test
    void exposesOnlyExplicitCurrentLinksWithFullScopeAndWithoutRetainedContext()
            throws Exception
    {
        metadata();
        AgentTask development = task("workspace", true);
        AgentTask reviewer = task("workspace", false);
        when(assignments.find("workspace", "example/project", 7)).thenReturn(Optional.of(
                new PullRequestTask(development.id().toString(), "workspace", "example/project", 7, "private initial context")));
        when(tasks.find(development.id())).thenReturn(Optional.of(development));
        when(tasks.find(reviewer.id())).thenReturn(Optional.of(reviewer));
        when(reviews.findOpenReview("workspace", "example/project", 7)).thenReturn(Optional.of(review(reviewer.id(), "workspace", 42)));
        var result = reader.detail("workspace", 7);
        assertThat(result.linkedTask()).get().satisfies(link -> {
            assertThat(link.taskId()).isEqualTo(development.id().toString());
            assertThat(link.workspaceId()).isEqualTo("workspace");
            assertThat(link.hostingAccountId()).isEqualTo(8);
            assertThat(link.hostingRepositoryId()).isEqualTo(70);
            assertThat(link.number()).isEqualTo(7);
        });
        assertThat(result.privateReview()).get().satisfies(link -> {
            assertThat(link.reviewId()).isEqualTo("private-review");
            assertThat(link.taskId()).isEqualTo(reviewer.id().toString());
            assertThat(link.workspaceId()).isEqualTo("workspace");
            assertThat(link.hostingAccountId()).isEqualTo(8);
            assertThat(link.hostingRepositoryId()).isEqualTo(70);
            assertThat(link.number()).isEqualTo(7);
        });
        assertThat(result.linksComplete()).isTrue();
        assertThat(MAPPER.writeValueAsString(result)).doesNotContain("private initial context", "/private/worktree", "providerSession", "summary");
        verify(tasks, never()).listByWorkspace("workspace");
        verify(reviews, never()).listReviews("workspace");
    }

    @Test
    void unresolvedOrDifferentlyScopedLinksAreOmittedAndDisclosed()
    {
        metadata();
        AgentTask other = task("other-workspace", true);
        when(assignments.find("workspace", "example/project", 7)).thenReturn(Optional.of(
                new PullRequestTask(other.id().toString(), "workspace", "example/project", 7, "Private")));
        when(tasks.find(other.id())).thenReturn(Optional.of(other));
        when(reviews.findOpenReview("workspace", "example/project", 7)).thenReturn(Optional.of(review(other.id(), "workspace", 99)));
        var result = reader.detail("workspace", 7);
        assertThat(result.linkedTask()).isEmpty();
        assertThat(result.privateReview()).isEmpty();
        assertThat(result.linksComplete()).isFalse();
        when(reviews.findOpenReview("workspace", "example/project", 7)).thenReturn(Optional.of(review(other.id(), "workspace", 42)));
        assertThat(reader.detail("workspace", 7).privateReview()).isEmpty();
        when(assignments.find("workspace", "example/project", 7)).thenReturn(Optional.of(
                new PullRequestTask("invalid-task", "workspace", "example/project", 7, "Private")));
        assertThat(reader.detail("workspace", 7).linkedTask()).isEmpty();
    }

    @Test
    void hostingAccountReboundDuringLocalLinkReadRejectsTheWholeProjection()
    {
        metadata();
        when(assignments.find("workspace", "example/project", 7)).thenAnswer(call -> {
            when(workspaces.findHostingBinding("workspace")).thenReturn(Optional.of(new WorkspaceHostingBinding("workspace", 9, 70, Optional.empty())));
            return Optional.empty();
        });
        assertThatThrownBy(() -> reader.detail("workspace", 7)).isInstanceOf(CompanionReadUnavailable.class).hasMessageContaining("changed");
    }

    @Test
    void mergedTimestampDistinguishesAMergeFromAnOrdinaryClose()
    {
        for (boolean merged : new boolean[] {false, true}) {
            PrRawDetail closed = new PrRawDetail(raw.title(), raw.htmlUrl(), "closed", raw.author(), raw.authorAvatarUrl(), raw.createdAt(), raw.updatedAt(), merged ? NOW : null,
                    raw.body(), raw.labels(), raw.labelColors(), raw.assignees(), raw.milestone(), raw.draft(), raw.mergeable(), raw.mergeableState(), raw.additions(),
                    raw.deletions(), raw.changedFiles(), raw.requestedReviewerCount(), raw.requestedReviewers(), raw.headSha(), raw.headRef(), raw.baseRef(), raw.baseSha());
            var original = snapshot(8);
            when(hosting.cachedPullRequest("workspace", 7)).thenReturn(Optional.of(new HostingPullRequestSnapshot(original.request(), original.accountId(),
                    original.credentialScope(), original.pullRequest(), closed, original.etag(), original.validatedAt())));
            assertThat(reader.detail("workspace", 7).state()).isEqualTo(merged ? "merged" : "closed");
        }
    }

    @Test
    void branchLabelsAreBoundedDisplayTextWithoutChangingTheObservedHead()
            throws Exception
    {
        PrRawDetail longLabel = new PrRawDetail(raw.title(), raw.htmlUrl(), raw.state(), raw.author(), raw.authorAvatarUrl(), raw.createdAt(), raw.updatedAt(), raw.mergedAt(),
                raw.body(), raw.labels(), raw.labelColors(), raw.assignees(), raw.milestone(), raw.draft(), raw.mergeable(), raw.mergeableState(), raw.additions(),
                raw.deletions(), raw.changedFiles(), raw.requestedReviewerCount(), raw.requestedReviewers(), raw.headSha(), "字".repeat(500), raw.baseRef(), raw.baseSha());
        var original = snapshot(8);
        when(hosting.cachedPullRequest("workspace", 7)).thenReturn(Optional.of(new HostingPullRequestSnapshot(original.request(), original.accountId(),
                original.credentialScope(), original.pullRequest(), longLabel, original.etag(), original.validatedAt())));
        var result = reader.detail("workspace", 7);
        assertThat(result.headRef().orElseThrow().getBytes(UTF_8)).hasSizeLessThanOrEqualTo(1000);
        assertThat(result.truncated()).isTrue();
        assertThat(result.expectedHead()).contains(HEAD);
        assertThat(MAPPER.writeValueAsBytes(result).length).isLessThanOrEqualTo(128 * 1024);
    }

    private void metadata()
    {
        when(details.findMetadata(42)).thenReturn(Optional.of(new CachedPrMetadata(raw, Optional.of("8:hosting-account:70"), Optional.of(true), ImmutableList.of())));
        when(details.findFreshness(42)).thenReturn(PrDetailFreshness.unknown());
    }

    private static AgentTask task(String workspace, boolean interactive)
    {
        return created(TaskId.random(), Optional.of(workspace), interactive, "Linked work", AgentLaneId.CODEX_CLI, RepositoryIdentity.valueOf("example/project"),
                Path.of("/private/worktree"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);
    }

    private static AgentReview review(TaskId task, String workspace, long pullRequestId)
    {
        return new AgentReview("private-review", workspace, "example/project", OptionalInt.of(7), OptionalLong.of(pullRequestId), task.toString(), Optional.empty(),
                AgentReview.State.OPEN, false, Optional.empty(), Optional.of(HEAD), Optional.empty(), 0, NOW, NOW, Optional.empty(), Optional.empty());
    }

    private HostingPullRequestSnapshot snapshot(long account)
    {
        FetchedPullRequest summary = new FetchedPullRequest(11L, "example/project", 7, "Change", "alice", "https://github.com/example/project/pull/7", NOW, NOW,
                PullRequest.Origin.AUTHORED, ImmutableList.of(), ImmutableMap.of(), false, "open", null, null, ImmutableList.of("bob"), null, null, "feature");
        return new HostingPullRequestSnapshot(new HostingPullRequest(12, 70, 7), account, CONNECTED_ACCOUNT, summary, raw, Optional.empty(), NOW);
    }
}
