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
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.app.context.ContextBaseline;
import io.github.shiftinglabs.shifting.app.context.ContextBuild;
import io.github.shiftinglabs.shifting.app.context.ContextBuildRequest;
import io.github.shiftinglabs.shifting.app.context.ContextBuildService;
import io.github.shiftinglabs.shifting.app.context.ContextBuildView;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubHarvestClient;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubHarvestClient.ClosedPull;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubHarvestClient.Note;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubHarvestClient.PullDiscussion;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubHarvestClient.ReviewThread;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService.GitHubCredential;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryContext;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.UserProfile;
import io.github.shiftinglabs.shifting.core.memory.MemorySource;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewAnchor;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

import static io.github.shiftinglabs.shifting.app.memory.MemoryFixtures.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestMemoryHarvestService
{
    private static final RepoRef REPOSITORY = RepoRef.of("owner", "repository");
    private static final String HEAD = "a".repeat(40);
    private final GitHubHarvestClient github = mock(GitHubHarvestClient.class);
    private final LaterChanges laterChanges = mock(LaterChanges.class);
    private final AgentReviewStore reviews = mock(AgentReviewStore.class);
    private final CredentialService credentials = mock(CredentialService.class);
    private final WorkspaceRepositoryService workspaces = mock(WorkspaceRepositoryService.class);
    private final ContextBuildService builds = mock(ContextBuildService.class);
    private final InMemoryAppSettingsStore settings = new InMemoryAppSettingsStore();
    private final MemoryHarvestService harvests = new MemoryHarvestService(github, laterChanges, reviews, credentials, workspaces, builds, settings,
            new ObjectMapper().registerModule(new Jdk8Module()).registerModule(new JavaTimeModule()), Clock.fixed(NOW, ZoneOffset.UTC));
    private final ContextBuildView view = new ContextBuildView(1, false, Optional.empty());

    @BeforeEach
    void setUp()
    {
        when(workspaces.requireReadyRepository("workspace")).thenReturn(new WorkspaceRepositoryContext("workspace", Path.of("/tmp/repository"), 1, REPOSITORY,
                OptionalLong.empty(), REPOSITORY, "origin", "origin", "master", ImmutableList.of()));
        when(laterChanges.read(any(), any(), any(), any())).thenReturn(ImmutableMap.of());
        when(builds.baseline("workspace")).thenReturn(Optional.of(new ContextBaseline("master", HEAD)));
        when(credentials.resolveGitHubCredential()).thenReturn(new GitHubCredential("token", new UserProfile("alice", "", "", "", 0, 0, 0, "", "", "", "")));
        when(builds.harvest(eq("workspace"), any(), eq(HEAD), any())).thenReturn(view);
        when(builds.get("workspace")).thenReturn(view);
    }

    @Test
    void findsPullRequestsToLearnFromInTheMonitoredRepositoryAndReadsNothingForABlankQuery()
    {
        ClosedPull found = new ClosedPull(31354, "Fix checkpoint write", at(1), true);
        when(github.findClosedPulls("token", REPOSITORY, "checkpoint")).thenReturn(ImmutableList.of(found));

        assertThat(harvests.findPulls("workspace", "checkpoint")).containsExactly(found);
        assertThat(harvests.findPulls("workspace", "  ")).isEmpty();
        verify(github, never()).findClosedPulls("token", REPOSITORY, "  ");
        assertThatThrownBy(() -> harvests.findPulls("workspace", "x".repeat(201))).hasMessageContaining("at most 200 characters");
    }

    @Test
    void keepsTheThreadsAMaintainerSpokeInAndSkipsBotsUnexplainedClosesAndThreadsReadBefore()
    {
        PullDiscussion merged = new PullDiscussion(31201, "Add a property", url(31201), true, at(1), Optional.empty(), ImmutableList.of(), ImmutableList.of(
                thread("t1", note("n1", "bo", true, "Please document the property."), note("n2", "alice", false, "Done.")),
                thread("t2", note("n3", "carol", false, "Nice.")),
                thread("t3", note("n4", "ci[bot]", false, "Build passed.")),
                thread("t4", note("n5", "bo", true, "Already read."))),
                ImmutableList.of(note("r1", "bo", true, "Use the existing helper."), note("r2", "dave", false, "LGTM")),
                ImmutableList.of(note("k1", "bo", true, "Thanks, merging.")));
        PullDiscussion unexplained = new PullDiscussion(31202, "Rejected idea", url(31202), false, at(2), Optional.empty(), ImmutableList.of(), ImmutableList.of(
                thread("t5", note("n6", "bo", true, "Hmm."))), ImmutableList.of(), ImmutableList.of(note("k2", "alice", false, "Closing.")));
        PullDiscussion explained = new PullDiscussion(31203, "Delete in finish()", url(31203), false, at(3), Optional.empty(), ImmutableList.of(), ImmutableList.of(),
                ImmutableList.of(), ImmutableList.of(note("k3", "dana", true, "Closing: the abort path already owns this cleanup.")));

        MemoryHarvestService.Harvested harvested = MemoryHarvestService.harvest(ImmutableList.of(merged, unexplained, explained), ImmutableList.of("t4"));

        assertThat(harvested.pulls()).extracting(ContextBuild.HarvestPull::number).containsExactly(31201, 31203);
        assertThat(harvested.threads()).extracting(ContextBuild.HarvestThread::remoteId).containsExactly("t1", "r1", "k1", "k3");
        assertThat(harvested.threads()).extracting(ContextBuild.HarvestThread::part).containsExactly(MemorySource.Part.REVIEW_COMMENT, MemorySource.Part.REVIEW,
                MemorySource.Part.COMMENT, MemorySource.Part.CLOSE);
        assertThat(harvested.threads().getFirst().notes()).extracting(ContextBuild.HarvestNote::key).containsExactly("c1", "c2");
        assertThat(harvested.threads().getFirst().notes().getFirst().maintainer()).isTrue();
    }

    @Test
    void learnFromMyPrsReadsThePullRequestsClosedAfterTheCursorAndStartsOneRun()
    {
        settings.put(MemoryHarvestService.STATE + "workspace", "{\"cursor\":{\"number\":100,\"closedAt\":\"" + at(0) + "\"},\"seen\":[],\"last\":null}");
        when(github.closedPulls("token", REPOSITORY, "alice")).thenReturn(ImmutableList.of(new ClosedPull(103, "Newest", at(3), true),
                new ClosedPull(101, "Older", at(1), true), new ClosedPull(99, "Before the cursor", at(-1), true)));
        when(github.discussion("token", REPOSITORY, 103)).thenReturn(Optional.of(discussion(103, at(3), "t103")));
        when(github.discussion("token", REPOSITORY, 101)).thenReturn(Optional.of(discussion(101, at(1), "t101")));

        MemoryHarvestService.Started started = harvests.start("workspace", new ContextBuildRequest("key", 0), Optional.empty(), Optional.empty(), Optional.empty());

        assertThat(started).isEqualTo(new MemoryHarvestService.Started(true, 2, 2, view));
        ArgumentCaptor<ContextBuild.Harvest> harvest = ArgumentCaptor.forClass(ContextBuild.Harvest.class);
        verify(builds).harvest(eq("workspace"), eq(new ContextBuildRequest("key", 0)), eq(HEAD), harvest.capture());
        assertThat(harvest.getValue().label()).isEqualTo("Learn from my PRs");
        assertThat(harvest.getValue().mine()).isTrue();
        assertThat(harvest.getValue().pulls()).extracting(ContextBuild.HarvestPull::number).containsExactly(103, 101);
        verify(github, never()).discussion("token", REPOSITORY, 99);
        assertThat(harvests.state("workspace").last().orElseThrow().outcome()).isEqualTo(MemoryHarvestService.LastRun.Outcome.RUNNING);
        assertThat(harvests.state("workspace").cursor()).contains(new MemoryHarvestService.Cursor(100, at(0)));
    }

    @Test
    void withNothingNewNoRunStartsAndTheCursorMovesPastWhatWasRead()
    {
        when(github.closedPulls("token", REPOSITORY, "alice")).thenReturn(ImmutableList.of(new ClosedPull(103, "Quiet", at(3), true)));
        when(github.discussion("token", REPOSITORY, 103)).thenReturn(Optional.of(new PullDiscussion(103, "Quiet", url(103), true, at(3), Optional.empty(),
                ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(note("k1", "alice", false, "Thanks")))));

        MemoryHarvestService.Started started = harvests.start("workspace", new ContextBuildRequest("key", 0), Optional.empty(), Optional.empty(), Optional.empty());

        assertThat(started.started()).isFalse();
        verify(builds, never()).harvest(any(), any(), any(), any());
        assertThat(harvests.state("workspace").cursor()).contains(new MemoryHarvestService.Cursor(103, at(3)));
        assertThat(harvests.state("workspace").last().orElseThrow().outcome()).isEqualTo(MemoryHarvestService.LastRun.Outcome.NOTHING);
    }

    @Test
    void learnFromThisPullRequestReadsOnlyItAndLeavesTheCursor()
    {
        when(github.discussion("token", REPOSITORY, 42)).thenReturn(Optional.of(discussion(42, at(5), "t42")));

        assertThatThrownBy(() -> harvests.start("workspace", new ContextBuildRequest("key", 0), Optional.of(42), Optional.of("someone/else"), Optional.empty()))
                .hasMessageContaining("Only a pull request of owner/repository");
        harvests.start("workspace", new ContextBuildRequest("key", 0), Optional.of(42), Optional.of("Owner/Repository"), Optional.empty());

        ArgumentCaptor<ContextBuild.Harvest> harvest = ArgumentCaptor.forClass(ContextBuild.Harvest.class);
        verify(builds).harvest(eq("workspace"), any(), eq(HEAD), harvest.capture());
        assertThat(harvest.getValue().label()).isEqualTo("Learn from #42");
        assertThat(harvest.getValue().mine()).isFalse();
        verify(github, never()).closedPulls(any(), any(), any());
    }

    @Test
    void learnFromDaysReadsAnyonesPullRequestsClosedThenAndLeavesTheCursor()
    {
        MemoryHarvestService.ClosedDays days = new MemoryHarvestService.ClosedDays(LocalDate.parse("2026-09-01"), LocalDate.parse("2026-09-03"));
        when(github.closedPullsBetween("token", REPOSITORY, days.first(), days.last(), MemoryHarvestService.MAX_PULLS))
                .thenReturn(ImmutableList.of(new ClosedPull(7, "Someone else's", at(1), true)));
        when(github.discussion("token", REPOSITORY, 7)).thenReturn(Optional.of(discussion(7, at(1), "t7")));

        assertThatThrownBy(() -> harvests.start("workspace", new ContextBuildRequest("key", 0), Optional.of(7), Optional.of("owner/repository"), Optional.of(days)))
                .hasMessage("Learn from one pull request or from a range of days, not both");
        harvests.start("workspace", new ContextBuildRequest("key", 0), Optional.empty(), Optional.empty(), Optional.of(days));

        ArgumentCaptor<ContextBuild.Harvest> harvest = ArgumentCaptor.forClass(ContextBuild.Harvest.class);
        verify(builds).harvest(eq("workspace"), any(), eq(HEAD), harvest.capture());
        assertThat(harvest.getValue().label()).isEqualTo("Learn from PRs closed 2026-09-01 to 2026-09-03");
        assertThat(harvest.getValue().mine()).isFalse();
        assertThat(harvest.getValue().pulls()).extracting(ContextBuild.HarvestPull::number).containsExactly(7);
        verify(github, never()).closedPulls(any(), any(), any());

        // Days with nothing to learn start no run, and the cursor of Learn from my PRs stays where it was.
        MemoryHarvestService.ClosedDays quiet = new MemoryHarvestService.ClosedDays(LocalDate.parse("2026-09-04"), LocalDate.parse("2026-09-04"));
        when(github.closedPullsBetween("token", REPOSITORY, quiet.first(), quiet.last(), MemoryHarvestService.MAX_PULLS))
                .thenReturn(ImmutableList.of(new ClosedPull(8, "Quiet", at(4), true)));
        when(github.discussion("token", REPOSITORY, 8)).thenReturn(Optional.of(new PullDiscussion(8, "Quiet", url(8), true, at(4), Optional.empty(),
                ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of())));
        assertThat(harvests.start("workspace", new ContextBuildRequest("key", 0), Optional.empty(), Optional.empty(), Optional.of(quiet)).started()).isFalse();
        assertThat(harvests.state("workspace").cursor()).isEmpty();
        assertThatThrownBy(() -> new MemoryHarvestService.ClosedDays(days.last(), days.first())).hasMessage("The range of days ends before it starts");
    }

    @Test
    void readsWhatTheAuthorChangedAfterTheKeptThreadsOnlyWhileTheBuildHasRoomForIt()
    {
        PullDiscussion discussion = new PullDiscussion(42, "Pull 42", url(42), true, at(5), Optional.empty(), ImmutableList.of(), ImmutableList.of(
                thread("kept", note("n1", "bo", true, "Please add a test.")), thread("quiet", note("n2", "carol", false, "Nice."))), ImmutableList.of(), ImmutableList.of());
        when(github.discussion("token", REPOSITORY, 42)).thenReturn(Optional.of(discussion));
        when(laterChanges.read(Path.of("/tmp/repository"), "origin", ImmutableList.of(discussion), ImmutableSet.of("kept")))
                .thenReturn(ImmutableMap.of("kept", "Changed after this comment: plugin/x/TestA.java +40 -0."));

        harvests.start("workspace", new ContextBuildRequest("key", 0), Optional.of(42), Optional.of("owner/repository"), Optional.empty());

        ArgumentCaptor<ContextBuild.Harvest> harvest = ArgumentCaptor.forClass(ContextBuild.Harvest.class);
        verify(builds).harvest(eq("workspace"), any(), eq(HEAD), harvest.capture());
        assertThat(harvest.getValue().threads()).extracting(ContextBuild.HarvestThread::laterChange)
                .containsExactly(Optional.of("Changed after this comment: plugin/x/TestA.java +40 -0."));

        // The stored build holds 1 MiB, so threads past the share of what Learn adds go without it.
        MemoryHarvestService.Harvested two = MemoryHarvestService.harvest(ImmutableList.of(discussion(1, at(1), "a"), discussion(2, at(2), "b")), ImmutableList.of());
        String large = "x".repeat(MemoryHarvestService.MAX_READING_BYTES - 10);
        assertThat(two.withReading(ImmutableMap.of("a", large, "b", "A small change."), ImmutableMap.of()).threads())
                .extracting(ContextBuild.HarvestThread::laterChange).containsExactly(Optional.of(large), Optional.empty());
    }

    @Test
    void listsWhatShiftingsOwnFinishedReviewsFoundOnEachThreadsFile()
    {
        PullDiscussion discussion = new PullDiscussion(42, "Pull 42", url(42), true, at(5), Optional.empty(), ImmutableList.of(),
                ImmutableList.of(thread("on-file", note("n1", "bo", true, "Close the reader on failure."))),
                ImmutableList.of(note("r1", "bo", true, "Please also add a test.")), ImmutableList.of());
        when(github.discussion("token", REPOSITORY, 42)).thenReturn(Optional.of(discussion));
        when(reviews.listReviews("workspace")).thenReturn(ImmutableList.of(review("finished", 42, true), review("running", 42, false), review("other", 43, true)));
        when(reviews.listFindings("finished")).thenReturn(ImmutableList.of(finding("Close the reader", "plugin/x/A.java", ReviewFinding.State.OPEN),
                finding("Add a retry test", "plugin/x/TestA.java", ReviewFinding.State.RESOLVED), finding("A withdrawn idea", "plugin/x/A.java", ReviewFinding.State.WITHDRAWN)));

        harvests.start("workspace", new ContextBuildRequest("key", 0), Optional.of(42), Optional.of("owner/repository"), Optional.empty());

        ArgumentCaptor<ContextBuild.Harvest> harvest = ArgumentCaptor.forClass(ContextBuild.Harvest.class);
        verify(builds).harvest(eq("workspace"), any(), eq(HEAD), harvest.capture());
        // The thread on A.java gets what was found on its file; the review body, on no file, gets everything found.
        assertThat(harvest.getValue().threads()).extracting(ContextBuild.HarvestThread::foundByReview).containsExactly(
                Optional.of("- plugin/x/A.java R12: Close the reader"),
                Optional.of("- plugin/x/A.java R12: Close the reader\n- plugin/x/TestA.java R12: Add a retry test"));
        verify(reviews, never()).listFindings("running");
        verify(reviews, never()).listFindings("other");
    }

    private static AgentReview review(String id, int number, boolean finished)
    {
        return new AgentReview(id, "workspace", "owner/repository", OptionalInt.of(number), OptionalLong.empty(), "task-" + id, Optional.empty(),
                AgentReview.State.OPEN, false, Optional.of("run").filter(run -> finished), Optional.empty(), Optional.empty(), 0, NOW, NOW, Optional.empty(), Optional.empty());
    }

    private static ReviewFinding finding(String title, String path, ReviewFinding.State state)
    {
        return new ReviewFinding(title, "finished", "run", 1, title, "Details.", Optional.empty(), Optional.of("medium"),
                Optional.of(new ReviewAnchor(path, "RIGHT", 12, 12, ImmutableList.of(), ImmutableList.of())), ImmutableList.of(), 1, state, Optional.empty(), HEAD, false, 0,
                NOW, NOW, ImmutableList.of(), ReviewFinding.Origin.AUTOMATIC, Optional.empty());
    }

    @Test
    void aFinishedRunMovesTheCursorAndRemembersItsThreadsAndAFailedOneLeavesBoth()
    {
        ContextBuild.Harvest harvest = MemoryHarvestService.harvest(ImmutableList.of(discussion(101, at(1), "t101"), discussion(103, at(3), "t103")), ImmutableList.of())
                .toHarvest("harvest-1", "Learn from my PRs", true);
        ContextBuild build = build(harvest).withCapture(ContextBuild.Capture.empty().withAttempts(ImmutableMap.of(MemoryHarvestTools.SAVED + "m1", "1",
                MemoryHarvestTools.SAVED + "m2", "1", MemoryHarvestTools.SEEN_AGAIN + "m3:1", "1", MemoryHarvestTools.REPLACED + "m4", "1",
                MemoryHarvestTools.FLAGGED + "m5:1", "1")));

        harvests.finish(build, false);
        assertThat(harvests.state("workspace").cursor()).isEmpty();
        assertThat(harvests.state("workspace").seen()).isEmpty();
        assertThat(harvests.state("workspace").last().orElseThrow().outcome()).isEqualTo(MemoryHarvestService.LastRun.Outcome.FAILED);

        harvests.finish(build, true);
        MemoryHarvestService.HarvestState state = harvests.state("workspace");
        assertThat(state.cursor()).contains(new MemoryHarvestService.Cursor(103, at(3)));
        assertThat(state.seen()).containsExactly("t101", "t103");
        MemoryHarvestService.LastRun last = state.last().orElseThrow();
        assertThat(last.outcome()).isEqualTo(MemoryHarvestService.LastRun.Outcome.DONE);
        assertThat(last.saved()).containsExactlyInAnyOrder("m1", "m2");
        assertThat(last.seenAgain()).isEqualTo(1);
        assertThat(last.replaced()).isEqualTo(1);
        assertThat(last.flagged()).isEqualTo(1);
    }

    @Test
    void aRunMemoryWasFullForLeavesTheThreadsItCouldNotSaveUnreadAndKeepsTheCursor()
    {
        ContextBuild.Harvest harvest = MemoryHarvestService.harvest(ImmutableList.of(discussion(101, at(1), "t101"), discussion(103, at(3), "t103")), ImmutableList.of())
                .toHarvest("harvest-1", "Learn from my PRs", true);
        String unsaved = harvest.threads().stream().filter(thread -> thread.remoteId().equals("t103")).findFirst().orElseThrow().notes().getFirst().key();
        ContextBuild build = build(harvest).withCapture(ContextBuild.Capture.empty().withAttempts(ImmutableMap.of(MemoryHarvestTools.SAVED + "m1", "1",
                MemoryHarvestTools.RETIRED + "m40", "Old rule", MemoryHarvestTools.UNSAVED + unsaved, "1")));

        harvests.finish(build, true);
        MemoryHarvestService.HarvestState state = harvests.state("workspace");
        assertThat(state.cursor()).isEmpty();
        assertThat(state.seen()).containsExactly("t101");
        MemoryHarvestService.LastRun last = state.last().orElseThrow();
        assertThat(last.outcome()).isEqualTo(MemoryHarvestService.LastRun.Outcome.FULL);
        assertThat(last.saved()).containsExactly("m1");
        assertThat(last.refused()).isEqualTo(1);
        assertThat(last.retired()).containsExactly("m40 · Old rule");
    }

    @Test
    void readsAStateSavedBeforeRunsCountedFlags()
    {
        // A count or list the stored run lacks reads as 0 or empty, so the cursor and the threads read before stay.
        settings.put(MemoryHarvestService.STATE + "workspace", """
                {"cursor":{"number":103,"closedAt":"2026-10-02T10:00:03Z"},"seen":["t101","t103"],"last":{"harvestId":"harvest-1",\
                "label":"Learn from my PRs","startedAt":"2026-10-02T10:00:00Z","endedAt":"2026-10-02T10:05:00Z","pulls":2,"threads":2,"saved":["m1"],\
                "seenAgain":1,"replaced":1,"outcome":"DONE"}}""");
        MemoryHarvestService.HarvestState state = harvests.state("workspace");
        assertThat(state.cursor()).contains(new MemoryHarvestService.Cursor(103, Instant.parse("2026-10-02T10:00:03Z")));
        assertThat(state.seen()).containsExactly("t101", "t103");
        MemoryHarvestService.LastRun last = state.last().orElseThrow();
        assertThat(last.saved()).containsExactly("m1");
        assertThat(last.flagged()).isZero();
        assertThat(last.refused()).isZero();
        assertThat(last.retired()).isEmpty();
    }

    private static PullDiscussion discussion(int number, Instant closedAt, String threadId)
    {
        return new PullDiscussion(number, "Pull " + number, url(number), true, closedAt, Optional.empty(), ImmutableList.of(),
                ImmutableList.of(thread(threadId, note(threadId + "-n", "bo", true, "Please keep this rule."))), ImmutableList.of(), ImmutableList.of());
    }

    private static ReviewThread thread(String id, Note... notes)
    {
        return new ReviewThread(id, true, false, Optional.of("plugin/x/A.java"), Optional.empty(), ImmutableList.copyOf(notes));
    }

    private static Note note(String id, String author, boolean maintainer, String body)
    {
        return new Note(id, author, author.endsWith("[bot]"), maintainer, body, "https://github.com/owner/repository/pull/1#" + id, NOW);
    }

    private static String url(int number)
    {
        return "https://github.com/owner/repository/pull/" + number;
    }

    private static Instant at(int hours)
    {
        return NOW.plusSeconds(3600L * hours);
    }

    private static ContextBuild build(ContextBuild.Harvest harvest)
    {
        return new ContextBuild(
                1,
                "key",
                "sha256:" + "b".repeat(64),
                "workspace",
                "11111111-1111-4111-8111-111111111111",
                new RepositoryIdentity(
                        "owner",
                        "repository"),
                1,
                REPOSITORY,
                HEAD,
                "shifting/learn",
                "codex",
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO),
                NOW,
                ContextBuild.Capture.empty(),
                harvest);
    }
}
