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
package io.github.shiftinglabs.shifting.app.memory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentMetrics;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.app.context.ContextBuildService;
import io.github.shiftinglabs.shifting.app.context.ContextBuildService.BuildView;
import io.github.shiftinglabs.shifting.app.context.ContextBuildView;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineComment;
import io.github.shiftinglabs.shifting.core.domain.PrTimelinePayload;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.memory.Memory;
import io.github.shiftinglabs.shifting.core.memory.MemorySource;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewAnchor;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicReference;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static io.github.shiftinglabs.shifting.app.memory.MemoryFixtures.NOW;
import static io.github.shiftinglabs.shifting.app.memory.MemoryFixtures.rule;
import static io.github.shiftinglabs.shifting.app.memory.MemoryFixtures.userWordsRule;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestMemoryLearning
{
    private static final String WORKSPACE = "workspace";
    private static final RepoRef REPOSITORY = RepoRef.of("owner", "repository");
    private static final String TASK = "11111111-1111-4111-8111-111111111111";
    private final AtomicReference<Instant> now = new AtomicReference<>(NOW);
    private final Clock clock = new Clock()
    {
        @Override
        public ZoneId getZone()
        {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone)
        {
            return this;
        }

        @Override
        public Instant instant()
        {
            return now.get();
        }
    };
    private final ObjectMapper mapper = new ObjectMapper().registerModule(new Jdk8Module()).registerModule(new JavaTimeModule());
    private final InMemoryMemoryStore store = new InMemoryMemoryStore();
    private final MemoryService memories = new MemoryService(store, new InMemoryAppSettingsStore(), mapper, clock);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final MemoryHarvestService harvests = mock(MemoryHarvestService.class);
    private final ContextBuildService builds = mock(ContextBuildService.class);
    private final AgentReviewStore reviews = mock(AgentReviewStore.class);
    private final PullRequestService pullRequests = mock(PullRequestService.class);
    private final WorkspaceHostingService hosting = mock(WorkspaceHostingService.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final MemoryLearning learning = new MemoryLearning(workspaces, memories, harvests, builds, reviews, pullRequests, hosting, tasks, new InMemoryAppSettingsStore(),
            mapper, clock);

    @BeforeEach
    void setUp()
    {
        when(workspaces.findAll()).thenReturn(ImmutableList.of(new Workspace(WORKSPACE, WORKSPACE, 1, REPOSITORY, Optional.empty(), Optional.empty(), 1, REPOSITORY,
                Workspace.Topology.DIRECT, "main", "https://github.com/owner/repository.git", Optional.empty(), Optional.empty(), "/tmp/repository", Optional.of(NOW),
                Optional.empty(), 0, NOW, NOW, HostingServer.GITHUB_COM)));
        when(hosting.viewerLogin(WORKSPACE)).thenReturn(Optional.of("me"));
        when(builds.get(WORKSPACE)).thenReturn(new ContextBuildView(3, true, Optional.empty()));
    }

    @Test
    void learnsOneClosedDayARunFromYesterdayOnWhileUnderTheCap()
    {
        learning.learnDaily();
        assertThat(learning.state(WORKSPACE).learnedThrough()).contains(LocalDate.parse("2026-10-01"));
        verify(harvests, never()).start(any(), any(), any(), any(), any());

        now.set(NOW.plus(Duration.ofDays(3)));
        when(harvests.start(eq(WORKSPACE), any(), any(), any(), eq(days("2026-10-02"))))
                .thenReturn(new MemoryHarvestService.Started(false, 4, 0, new ContextBuildView(3, true, Optional.empty())));
        when(harvests.start(eq(WORKSPACE), any(), any(), any(), eq(days("2026-10-03"))))
                .thenReturn(new MemoryHarvestService.Started(true, 12, 30, new ContextBuildView(4, false, Optional.of(running()))));
        learning.learnDaily();
        MemoryLearning.LearningState state = learning.state(WORKSPACE);
        assertThat(state.learnedThrough()).contains(LocalDate.parse("2026-10-03"));
        assertThat(state.runs()).singleElement().satisfies(run -> assertThat(run.taskId()).isEqualTo(TASK));

        AgentTask task = created(TaskId.valueOf(TASK), Optional.of(WORKSPACE), false, "Learn", new AgentLaneId("codex"), new RepositoryIdentity("owner", "repository"),
                Path.of("/tmp/learn"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW)
                .withMetrics(new AgentMetrics(600_000, 500_000, 7_000, Optional.empty(), Duration.ofMinutes(2)), NOW);
        when(tasks.find(TaskId.valueOf(TASK))).thenReturn(Optional.of(task));
        assertThat(learning.daily()).isEqualTo(new MemoryLearning.Daily(MemoryLearning.DEFAULT_CAP, 600_000));
        learning.saveCap(500_000);
        learning.learnDaily();
        verify(harvests, times(2)).start(any(), any(), any(), any(), any());

        learning.saveCap(MemoryLearning.DEFAULT_CAP);
        when(harvests.start(eq(WORKSPACE), any(), any(), any(), eq(days("2026-10-04"))))
                .thenThrow(new IllegalArgumentException("34 pull requests were closed from 2026-10-04 to 2026-10-04; Learn reads at most 30 a run, so choose fewer days"));
        learning.learnDaily();
        assertThat(learning.state(WORKSPACE).skipped()).containsExactly(LocalDate.parse("2026-10-04"));
        assertThat(learning.state(WORKSPACE).learnedThrough()).contains(LocalDate.parse("2026-10-04"));
        verify(harvests, times(3)).start(any(), any(), any(), any(), any());

        learning.saveCap(0);
        now.set(NOW.plus(Duration.ofDays(5)));
        learning.learnDaily();
        verify(harvests, times(3)).start(any(), any(), any(), any(), any());
    }

    private static Optional<MemoryHarvestService.ClosedDays> days(String day)
    {
        return Optional.of(new MemoryHarvestService.ClosedDays(LocalDate.parse(day), LocalDate.parse(day)));
    }

    @Test
    void aPostedFindingAddsTheUsersCommentToTheMemoriesItCited()
    {
        store.save(rule("m11", WORKSPACE, "Close readers on every path.", ImmutableList.of("plugin/")));
        store.save(userWordsRule("m12", WORKSPACE, "Keep it short.", NOW).edited("Short", "Keep it short.", NOW));
        review(ImmutableList.of(finding("f1", "Close the reader", "plugin/storage/Reader.java", 40, ReviewFinding.State.RESOLVED, Optional.empty(), "m11", "m12")),
                ImmutableList.of(thread("plugin/storage/Reader.java", 42, "me", "https://github.com/owner/repository/pull/31201#discussion_r7", 7)));

        learning.learnFromDecisions(WORKSPACE);
        learning.learnFromDecisions(WORKSPACE);

        Memory evidence = memories.get(WORKSPACE, "m11");
        assertThat(evidence.sources()).hasSize(2);
        MemorySource added = evidence.sources().getLast();
        assertThat(added.url()).contains("https://github.com/owner/repository/pull/31201#discussion_r7");
        assertThat(added.pullRequest().orElseThrow().author()).isEqualTo("me");
        assertThat(added.quote()).isEqualTo("Please close this reader.");
        assertThat(memories.get(WORKSPACE, "m12").sources()).hasSize(1);
    }

    @Test
    void findingsTheUserKeepsDismissingInAnAreaBecomeOneDontRaiseRule()
    {
        when(reviews.listReviews(WORKSPACE)).thenReturn(ImmutableList.of(review("r1", 31201), review("r2", 31202)));
        when(reviews.listFindings("r1")).thenReturn(ImmutableList.of(
                finding("f1", "Nit: static import", "plugin/storage/A.java", 10, ReviewFinding.State.RESOLVED, Optional.of("Skipped")),
                finding("f2", "Nit: rename the field", "plugin/storage/B.java", 20, ReviewFinding.State.RESOLVED, Optional.of("Skipped")),
                finding("f3", "Nit: posted one", "plugin/storage/C.java", 30, ReviewFinding.State.RESOLVED, Optional.of(ReviewFinding.POSTED))));
        when(reviews.listFindings("r2")).thenReturn(ImmutableList.of(
                finding("f4", "Nit: inline the variable", "plugin/storage/D.java", 40, ReviewFinding.State.RESOLVED, Optional.of("Skipped")),
                finding("f5", "Nit: other area", "core/main/E.java", 50, ReviewFinding.State.RESOLVED, Optional.of("Skipped"))));
        when(pullRequests.findWorkspacePullRequestDetail(eq(WORKSPACE), any(), anyInt())).thenReturn(Optional.empty());

        learning.learnFromDecisions(WORKSPACE);

        Memory rule = memories.list(WORKSPACE).stream().filter(memory -> memory.origin().description().equals(MemoryLearning.DONT_RAISE)).findFirst().orElseThrow();
        assertThat(rule.title()).isEqualTo("Don't raise nits in plugin/storage/");
        assertThat(rule.scope()).containsExactly("plugin/storage/");
        assertThat(rule.text()).startsWith("The user resolved 3 nits in plugin/storage/ without posting them, across 2 pull requests, such as: Nit: inline the variable");
        assertThat(rule.sources()).extracting(MemorySource::quote).containsExactlyInAnyOrder("Resolved without posting: Nit: static import",
                "Resolved without posting: Nit: rename the field", "Resolved without posting: Nit: inline the variable");
        assertThat(MemoryService.learned(rule)).isFalse();
        assertThat(memories.list(WORKSPACE)).hasSize(1);

        memories.delete(WORKSPACE, rule.id());
        learning.learnFromDecisions(WORKSPACE);
        assertThat(memories.list(WORKSPACE)).isEmpty();
    }

    @Test
    void namesAreasByTheirFirstTwoFolders()
    {
        assertThat(MemoryLearning.area("plugin/storage/src/main/java/Reader.java")).contains("plugin/storage/");
        assertThat(MemoryLearning.area("sklearn/linear_model/_ridge.py")).contains("sklearn/linear_model/");
        assertThat(MemoryLearning.area("sklearn/base.py")).isEmpty();
        assertThat(MemoryLearning.area("setup.py")).isEmpty();
    }

    private static BuildView running()
    {
        return new BuildView("HARVEST", "key", TASK, "harvest-1", Optional.empty(), Optional.empty(), 0, ContextBuildService.Outcome.RUNNING, Optional.empty(),
                ImmutableList.of());
    }

    private void review(List<ReviewFinding> findings, List<PullRequestDetail.ActivityItem> threads)
    {
        when(reviews.listReviews(WORKSPACE)).thenReturn(ImmutableList.of(review("r1", 31201)));
        when(reviews.listFindings("r1")).thenReturn(ImmutableList.copyOf(findings));
        PullRequestDetail detail = new PullRequestDetail(12, "owner/repository", 31201, "Close readers", "https://github.com/owner/repository/pull/31201", "merged", false,
                null, "unknown", "author", "", NOW, NOW, NOW, "main", "feature", "head", "", ImmutableList.of(), ImmutableList.of(), null, ImmutableList.of(), 3, 1, 2, 1,
                PullRequestDetail.CiStatus.PASSING, ImmutableList.copyOf(threads), ImmutableList.of(), ImmutableList.of(), false);
        when(pullRequests.findWorkspacePullRequestDetail(WORKSPACE, "owner/repository", 31201)).thenReturn(Optional.of(detail));
    }

    private static PullRequestDetail.ActivityItem thread(String path, int line, String actor, String url, long id)
    {
        PrTimelinePayload payload = PrTimelinePayload.builder().path(path).line(line).side("RIGHT").resolved(true)
                .comments(ImmutableList.of(new PrTimelineComment(id, actor, null, false, NOW, "Please close this reader.", url, 1L, null, ImmutableList.of()))).build();
        return new PullRequestDetail.ActivityItem(actor, "review_thread", NOW, null, id, payload);
    }

    private static AgentReview review(String id, int number)
    {
        return new AgentReview(id, WORKSPACE, "owner/repository", OptionalInt.of(number), OptionalLong.empty(), "task-" + id, Optional.empty(), AgentReview.State.CLOSED,
                false, Optional.empty(), Optional.empty(), Optional.empty(), 0, NOW, NOW, Optional.of(NOW), Optional.empty());
    }

    private static ReviewFinding finding(String id, String title, String path, int line, ReviewFinding.State state, Optional<String> reason, String... cited)
    {
        return new ReviewFinding(id, "review", "run", 1, title, "Body.", Optional.empty(), Optional.empty(),
                Optional.of(new ReviewAnchor(path, "RIGHT", line, line, ImmutableList.of(), ImmutableList.of())), ImmutableList.of(), 1, state, reason, "head", false, 0,
                NOW, NOW, Arrays.stream(cited).map(memory -> new ReviewFinding.MemoryCitation(memory, "line")).collect(toImmutableList()),
                ReviewFinding.Origin.AUTOMATIC, Optional.empty());
    }
}
