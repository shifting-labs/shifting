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
package io.github.shiftinglabs.shifting.app.brief;

import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.MoreExecutors;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.spi.AgentCapabilities;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderStatus;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.agent.runtime.TaskRequests;
import io.github.shiftinglabs.shifting.app.artifact.ArtifactService;
import io.github.shiftinglabs.shifting.app.artifact.ArtifactView;
import io.github.shiftinglabs.shifting.app.review.ReviewCodeService;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.app.service.ai.TextOnlyHelper;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.service.pr.SelectedPullRequestDiffReader;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelSetting;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelType;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.core.domain.Artifact;
import io.github.shiftinglabs.shifting.core.domain.ArtifactBrief;
import io.github.shiftinglabs.shifting.core.domain.ArtifactPage;
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewAnchor;
import io.github.shiftinglabs.shifting.core.review.ReviewConflictException;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.concurrent.ExecutorService;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestBriefService
{
    private static final Instant NOW = Instant.parse("2026-11-29T10:00:00Z");
    private static final String HEAD = "3f2a91c0aa".repeat(4);
    private static final String WORKING_HEAD = "9ab01cd2ee".repeat(4);
    private static final String KEY = "brief:ws1:owner/repo#128";
    private static final ArtifactBrief PULL = pullRequest(Optional.empty());
    private static final AgentTask TASK = created(TaskId.random(), Optional.of("ws1"), true, "Retry failed uploads", new AgentLaneId("claude"),
            new RepositoryIdentity("owner", "repo"), Path.of("/tmp/brief-task"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);
    private static final String TASK_ID = TASK.id().toString();
    private static final String TASK_KEY = "brief:ws1:task:" + TASK_ID;
    private static final String PAGE = "<!doctype html><html><head><meta charset=\"utf-8\"><meta name=\"verdict\" content=\"not-good\">"
            + "<link rel=\"stylesheet\" href=\"theme.css\"></head><body><main><h1>Uploads retry three times</h1>"
            + "<aside class=\"verdict is-bad\"><p><strong>Not good.</strong> It copies the retry loop.</p></aside></main></body></html>";

    private final ArtifactService artifacts = mock(ArtifactService.class);
    private final BriefRules rules = new BriefRules(new InMemoryAppSettingsStore());
    private final BriefTasks tasks = mock(BriefTasks.class);
    private final PullRequestService pullRequests = mock(PullRequestService.class);
    private final SelectedPullRequestDiffReader diffs = mock(SelectedPullRequestDiffReader.class);
    private final AgentReviewStore reviews = mock(AgentReviewStore.class);
    private final ModelSettingsService models = mock(ModelSettingsService.class);
    private final LaneAgents lanes = mock(LaneAgents.class);
    private final TextOnlyHelper textOnly = mock(TextOnlyHelper.class);
    // The write runs where it is asked for, so each test sees its end.
    private final BriefService briefs = new BriefService(artifacts, rules, tasks, pullRequests, diffs, reviews, models, lanes, textOnly, Clock.fixed(NOW, ZoneOffset.UTC),
            MoreExecutors.newDirectExecutorService());

    @BeforeEach
    void setUp()
    {
        when(pullRequests.findWorkspacePullRequestDetail("ws1", "owner/repo", 128)).thenReturn(Optional.of(new PullRequestDetail(12, "owner/repo", 128,
                "Retry failed uploads with backoff", "https://example.com/owner/repo/pull/128", "open", false, null, null, "alice", "", NOW, NOW, null, "main", "retry-uploads",
                HEAD, "Uploads fail on the first timeout.", ImmutableList.of(), ImmutableList.of(), null, ImmutableList.of(), 40, 2, 1, 0, PullRequestDetail.CiStatus.PASSING,
                ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), false)));
        when(diffs.read("ws1", "owner/repo", 128, Optional.empty(), false)).thenReturn(new SelectedPullRequestDiffReader.Read(
                ImmutableList.of(new DiffFile("src/upload/Uploader.java", "modified", 40, 2, "+retry();")), "0".repeat(64), Optional.of(HEAD), Optional.empty(), Optional.empty(),
                NOW, false, false, ImmutableList.of()));
        when(models.agentModel(AgentModelType.DEVELOPMENT, Optional.of("ws1")))
                .thenReturn(new AgentModelSetting(AgentModelType.DEVELOPMENT, true, "claude", "Claude Code", "opus", "Opus 5.5", Optional.empty()));
        when(lanes.status(any(), any())).thenReturn(new AgentProviderStatus(AgentLaneId.CODEX_CLI, AgentProviderStatus.Readiness.READY, Optional.of("test"), "ready",
                AgentCapabilities.none()));
        when(reviews.findOpenReview("ws1", "owner/repo", 128)).thenReturn(Optional.empty());
        when(reviews.findCompletedPullRequestReview(12)).thenReturn(Optional.empty());
        when(artifacts.brief("ws1", PULL)).thenReturn(Optional.empty());
        // Most cases judge by the user's own rules alone; the first one keeps Shifting's built-in rules on.
        rules.save("ws1", new BriefRules.Rules("", "", switched(false)));
    }

    @Test
    void writesThePageFromThePullRequestAndKeepsItsVerdict()
    {
        rules.save("ws1", new BriefRules.Rules("No copied code", "", switched(true)));
        when(textOnly.answer(any(AgentModelSetting.class), anyString(), eq(BriefService.INSTRUCTIONS), anyString(), any(), eq(KEY))).thenReturn("```html\n" + PAGE + "\n```");

        BriefView view = briefs.write("ws1", PULL);

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(textOnly).answer(any(AgentModelSetting.class), prompt.capture(), eq(BriefService.INSTRUCTIONS), anyString(), any(), eq(KEY));
        assertThat(prompt.getValue()).contains("Pull request owner/repo#128", "1. All CI checks pass", "7. No copied code", "--- src/upload/Uploader.java");
        verify(artifacts).saveBrief("ws1", "Uploads retry three times", PAGE, HEAD, pullRequest(Optional.of(ArtifactBrief.Verdict.NOT_GOOD)));
        assertThat(view.writingSince()).isEmpty();
        assertThat(view.failure()).isEmpty();
    }

    @Test
    void saysSinceWhenAPageIsBeingWrittenAndStartsNoSecondWrite()
    {
        // This executor holds the write, as a model call would for a minute or two.
        ExecutorService held = mock(ExecutorService.class);
        BriefService slow = new BriefService(artifacts, rules, tasks, pullRequests, diffs, reviews, models, lanes, textOnly, Clock.fixed(NOW, ZoneOffset.UTC), held);

        assertThat(slow.view("ws1", PULL).writingSince()).isEmpty();
        assertThat(slow.write("ws1", PULL).writingSince()).contains(NOW);
        assertThat(slow.write("ws1", PULL).writingSince()).contains(NOW);

        assertThat(slow.view("ws1", PULL).writingSince()).contains(NOW);
        verify(held).execute(any());
    }

    @Test
    void tellsEachVersionsVerdictReadingAnEarlierOneFromItsOwnPageOnce()
    {
        Artifact brief = Artifact.brief("artifact-1", "ws1", "Uploads retry three times", pullRequest(Optional.of(ArtifactBrief.Verdict.NOT_GOOD)), NOW);
        ArtifactPage first = new ArtifactPage("v1", "artifact-1", "p1", 1, "Uploads retry", HEAD, NOW, Optional.empty());
        ArtifactPage second = new ArtifactPage("v2", "artifact-1", "p1", 2, "Uploads retry three times", HEAD, NOW, Optional.empty());
        when(artifacts.brief("ws1", PULL)).thenReturn(Optional.of(brief));
        when(artifacts.view("ws1", "artifact-1")).thenReturn(new ArtifactView(brief, ImmutableList.of(), ImmutableList.of(first, second), ImmutableList.of()));
        when(artifacts.pageHtml("ws1", "artifact-1", "v1")).thenReturn(Optional.of(PAGE.replace("not-good", "good")));

        BriefView view = briefs.view("ws1", PULL);

        assertThat(view.artifactId()).contains("artifact-1");
        assertThat(view.versions()).containsExactly(new BriefView.Version(first, Optional.of(ArtifactBrief.Verdict.GOOD)),
                new BriefView.Version(second, Optional.of(ArtifactBrief.Verdict.NOT_GOOD)));
        assertThat(briefs.view("ws1", PULL)).isEqualTo(view);
        // The newest version's verdict is the stored one; a saved page never changes, so an earlier one is read a single time.
        verify(artifacts).pageHtml("ws1", "artifact-1", "v1");
        verify(artifacts, never()).pageHtml("ws1", "artifact-1", "v2");
    }

    @Test
    void asksOnceMoreWhenThePageBreaksARuleThenSaysWhyNoPageWasKept()
    {
        rules.save("ws1", new BriefRules.Rules("No copied code", "", ImmutableList.of()));
        String unjudged = PAGE.replace("<meta name=\"verdict\" content=\"not-good\">", "");
        when(textOnly.answer(any(AgentModelSetting.class), anyString(), eq(BriefService.INSTRUCTIONS), anyString(), any(), eq(KEY))).thenReturn(unjudged, PAGE);

        briefs.write("ws1", PULL);

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(textOnly, times(2)).answer(any(AgentModelSetting.class), prompt.capture(), eq(BriefService.INSTRUCTIONS), anyString(), any(), eq(KEY));
        assertThat(prompt.getAllValues().getLast()).contains("Your last page was refused: " + BriefService.VERDICT_MISSING);
        verify(artifacts).saveBrief(eq("ws1"), anyString(), eq(PAGE), eq(HEAD), any());

        // A page that reaches outside the reader twice is not kept, and the brief says why until the next write.
        String linked = PAGE.replace("</main>", "<a href=\"https://example.com/owner/repo/pull/128\">#128</a></main>");
        when(textOnly.answer(any(AgentModelSetting.class), anyString(), eq(BriefService.INSTRUCTIONS), anyString(), any(), eq(KEY))).thenReturn(linked);

        BriefView failed = briefs.write("ws1", PULL);

        assertThat(failed.failure()).hasValueSatisfying(reason -> assertThat(reason).startsWith("The page broke a page rule: the page points outside itself"));
        verify(artifacts, never()).saveBrief(anyString(), anyString(), eq(linked), anyString(), any());
    }

    @Test
    void givesNoVerdictWithoutRulesAndRefusesAPullRequestItHasNotStored()
    {
        when(textOnly.answer(any(AgentModelSetting.class), anyString(), eq(BriefService.INSTRUCTIONS), anyString(), any(), eq(KEY))).thenReturn(PAGE);

        briefs.write("ws1", PULL);

        // The page's own verdict counts for nothing when the user gave no rule to judge by.
        verify(artifacts).saveBrief("ws1", "Uploads retry three times", PAGE, HEAD, pullRequest(Optional.empty()));

        when(pullRequests.findWorkspacePullRequestDetail("ws1", "owner/repo", 7)).thenReturn(Optional.empty());
        ArtifactBrief unread = new ArtifactBrief(Optional.empty(), Optional.of("owner/repo"), OptionalInt.of(7), Optional.empty());
        assertThatThrownBy(() -> briefs.write("ws1", unread)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Open this pull request first");
    }

    @Test
    void checksATasksWorkNowAndSaysWhichRulesItBreaks()
    {
        ReviewCodeService.Changes changes = new ReviewCodeService.Changes("retry-uploads", WORKING_HEAD, HEAD, "main", ReviewCodeService.ChangeScope.ALL, Optional.empty(),
                Optional.empty(), ImmutableList.of(), ImmutableList.of(new DiffFile("src/upload/Backoff.java", "added", 12, 0, "+wait();")), ImmutableList.of(), ImmutableList.of(),
                ImmutableList.of("src/upload/Backoff.java"), true);
        when(tasks.task("ws1", TASK_ID)).thenReturn(TASK);
        when(tasks.read("ws1", TASK, true)).thenReturn(new BriefTasks.Work(TASK, "owner/repo", false, ImmutableList.of(), Optional.of(changes), ImmutableList.of()));
        String table = PAGE.replace("</main>", "<table class=\"rules\"><tr class=\"is-pass\"><td>No copied code</td><td>none found</td></tr>"
                + "<tr class=\"is-fail\"><td>New behavior and bug fixes come with tests</td><td><code>Backoff.java</code> has no test &amp; no case</td></tr></table></main>");
        when(textOnly.answer(any(AgentModelSetting.class), anyString(), eq(BriefService.INSTRUCTIONS), anyString(), any(), eq(TASK_KEY))).thenReturn(table);

        // With the built-in rules off and none of the user's own, the page states no verdict, so there is nothing to check by.
        assertThat(briefs.check("ws1", TASK_ID)).isEmpty();

        rules.save("ws1", new BriefRules.Rules("No copied code", "", ImmutableList.of()));
        assertThat(briefs.check("ws1", TASK_ID)).contains(new BriefService.Check(ArtifactBrief.Verdict.NOT_GOOD,
                ImmutableList.of("New behavior and bug fixes come with tests: Backoff.java has no test & no case")));
        ArtifactBrief ofTask = new ArtifactBrief(Optional.of(TASK_ID), Optional.empty(), OptionalInt.empty(), Optional.of(ArtifactBrief.Verdict.NOT_GOOD));
        verify(artifacts).saveBrief("ws1", "Uploads retry three times", table, WORKING_HEAD, ofTask);
        assertThat(briefs.view("ws1", ofTask).writingSince()).isEmpty();

        // A page that marks no row says why it is not good in its aside instead.
        when(textOnly.answer(any(AgentModelSetting.class), anyString(), eq(BriefService.INSTRUCTIONS), anyString(), any(), eq(TASK_KEY))).thenReturn(PAGE);
        assertThat(briefs.check("ws1", TASK_ID)).contains(new BriefService.Check(ArtifactBrief.Verdict.NOT_GOOD, ImmutableList.of("Not good. It copies the retry loop.")));
    }

    @Test
    void writesATasksBriefFromItsWorkingCopyAndSaysWhyOneWhoseWorkingCopyIsGoneHasNone()
    {
        ArtifactBrief ofTask = new ArtifactBrief(Optional.of(TASK_ID), Optional.empty(), OptionalInt.empty(), Optional.empty());
        ReviewCodeService.Changes changes = new ReviewCodeService.Changes("retry-uploads", WORKING_HEAD, HEAD, "main", ReviewCodeService.ChangeScope.ALL, Optional.empty(),
                Optional.empty(), ImmutableList.of(), ImmutableList.of(new DiffFile("src/upload/Backoff.java", "added", 12, 0, "+wait();")), ImmutableList.of(), ImmutableList.of(),
                ImmutableList.of("src/upload/Backoff.java"), true);
        when(tasks.task("ws1", TASK_ID)).thenReturn(TASK);
        when(tasks.read("ws1", TASK, true)).thenReturn(new BriefTasks.Work(TASK, "owner/repo", false, ImmutableList.of(), Optional.of(changes), ImmutableList.of()));
        when(textOnly.answer(any(AgentModelSetting.class), anyString(), eq(BriefService.INSTRUCTIONS), anyString(), any(), eq(TASK_KEY))).thenReturn(PAGE);

        assertThat(briefs.write("ws1", ofTask).failure()).isEmpty();

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(textOnly).answer(any(AgentModelSetting.class), prompt.capture(), eq(BriefService.INSTRUCTIONS), anyString(), any(), eq(TASK_KEY));
        assertThat(prompt.getValue()).contains("Agent task in owner/repo: Retry failed uploads", "--- src/upload/Backoff.java (added, +12 -0)",
                "Missing from the stored changes: the working copy's changes were cut at a size limit");
        // The page is saved with the working copy's head, under the task alone.
        verify(artifacts).saveBrief("ws1", "Uploads retry three times", PAGE, WORKING_HEAD, ofTask);
        verify(diffs, never()).read(anyString(), anyString(), anyInt(), any(), anyBoolean());

        when(tasks.read("ws1", TASK, true)).thenThrow(new ReviewConflictException("The task's worktree was removed"));

        assertThat(briefs.write("ws1", ofTask).failure()).contains("The task's worktree was removed");
        verify(artifacts).saveBrief(anyString(), anyString(), anyString(), anyString(), any());
    }

    @Test
    void tellsAPullRequestWhatWasAskedOfTheTaskThatDevelopedItAndLeavesOutATaskThatDidNot()
    {
        ArtifactBrief both = new ArtifactBrief(Optional.of(TASK_ID), Optional.of("owner/repo"), OptionalInt.of(128), Optional.empty());
        when(tasks.task("ws1", TASK_ID)).thenReturn(TASK);
        when(tasks.owns(TASK, "owner/repo", 128)).thenReturn(true);
        when(tasks.read("ws1", TASK, false)).thenReturn(new BriefTasks.Work(TASK, "owner/repo", false,
                ImmutableList.of(new TaskRequests.Request("turn-1", NOW, "Make uploads retry on a timeout.", Optional.empty())), Optional.empty(), ImmutableList.of()));
        when(textOnly.answer(any(AgentModelSetting.class), anyString(), eq(BriefService.INSTRUCTIONS), anyString(), any(), eq(TASK_KEY))).thenReturn(PAGE);

        briefs.write("ws1", both);

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(textOnly).answer(any(AgentModelSetting.class), prompt.capture(), eq(BriefService.INSTRUCTIONS), anyString(), any(), eq(TASK_KEY));
        assertThat(prompt.getValue()).contains("Pull request owner/repo#128", "An agent task developed it: \"Retry failed uploads\"", "Make uploads retry on a timeout.",
                "--- src/upload/Uploader.java");
        // The pull request's own changes are told, and the conversation names both from then on.
        verify(artifacts).saveBrief("ws1", "Uploads retry three times", PAGE, HEAD, both);

        when(tasks.owns(TASK, "owner/repo", 128)).thenReturn(false);

        briefs.write("ws1", both);

        verify(artifacts).saveBrief("ws1", "Uploads retry three times", PAGE, HEAD, PULL);
        verify(tasks).read("ws1", TASK, false);
    }

    @Test
    void writesOncePerConversationWhetherTheTaskOrItsPullRequestAsks()
    {
        ExecutorService held = mock(ExecutorService.class);
        BriefService slow = new BriefService(artifacts, rules, tasks, pullRequests, diffs, reviews, models, lanes, textOnly, Clock.fixed(NOW, ZoneOffset.UTC), held);
        when(tasks.task("ws1", TASK_ID)).thenReturn(TASK);
        when(tasks.owns(TASK, "owner/repo", 128)).thenReturn(true);

        assertThat(slow.write("ws1", new ArtifactBrief(Optional.of(TASK_ID), Optional.empty(), OptionalInt.empty(), Optional.empty())).writingSince()).contains(NOW);
        assertThat(slow.write("ws1", new ArtifactBrief(Optional.of(TASK_ID), Optional.of("owner/repo"), OptionalInt.of(128), Optional.empty())).writingSince()).contains(NOW);

        verify(held).execute(any());
    }

    @Test
    void tellsTheWriterTheReviewsOpenFindings()
    {
        AgentReview review = new AgentReview("review-1", "ws1", "owner/repo", OptionalInt.of(128), OptionalLong.of(12), "task-1", Optional.empty(), AgentReview.State.OPEN, false,
                Optional.of("run-2"), Optional.of(HEAD), Optional.empty(), 0, NOW, NOW, Optional.empty(), Optional.empty());
        ReviewFinding open = finding(ReviewFinding.State.OPEN, "The retry loop repeats the sync client's");
        ReviewFinding resolved = finding(ReviewFinding.State.RESOLVED, "A typo in a log line");
        when(reviews.findOpenReview("ws1", "owner/repo", 128)).thenReturn(Optional.of(review));
        when(reviews.listFindings("review-1")).thenReturn(ImmutableList.of(open, resolved));
        when(textOnly.answer(any(AgentModelSetting.class), anyString(), eq(BriefService.INSTRUCTIONS), anyString(), any(), eq(KEY))).thenReturn(PAGE);

        briefs.write("ws1", PULL);

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(textOnly).answer(any(AgentModelSetting.class), prompt.capture(), eq(BriefService.INSTRUCTIONS), anyString(), any(), eq(KEY));
        assertThat(prompt.getValue())
                .contains("Shifting's own agent review of this work", "Open findings:\n- [high] The retry loop repeats the sync client's (src/upload/Uploader.java:41)\n")
                .doesNotContain("A typo in a log line");
    }

    private static ArtifactBrief pullRequest(Optional<ArtifactBrief.Verdict> verdict)
    {
        return new ArtifactBrief(Optional.empty(), Optional.of("owner/repo"), OptionalInt.of(128), verdict);
    }

    private static ReviewFinding finding(ReviewFinding.State state, String title)
    {
        return new ReviewFinding("finding-" + title.length(), "review-1", "run-1", 1, title, "Reuse the helper.", Optional.empty(), Optional.of("high"),
                Optional.of(new ReviewAnchor("src/upload/Uploader.java", "RIGHT", 41, 44, ImmutableList.of(), ImmutableList.of())), ImmutableList.of(), 1, state,
                Optional.empty(), HEAD, false, 0, NOW, NOW, ImmutableList.of(), ReviewFinding.Origin.AUTOMATIC, Optional.empty());
    }

    @Test
    void readsTheVerdictAPageStates()
    {
        assertThat(BriefService.verdict("<meta name=\"verdict\" content=\"good\">")).contains(ArtifactBrief.Verdict.GOOD);
        assertThat(BriefService.verdict("<META content=x NAME='verdict' CONTENT='Not-Good' />")).contains(ArtifactBrief.Verdict.NOT_GOOD);
        assertThat(BriefService.verdict("<meta name=\"verdict\" content=\"goodish\">")).isEmpty();
        assertThat(BriefService.verdict("<p>good</p>")).isEmpty();
    }

    /** Every built-in rule, switched on or off. */
    private List<BriefRules.BuiltIn> switched(boolean on)
    {
        return rules.read("ws1").builtIn().stream().map(rule -> new BriefRules.BuiltIn(rule.id(), rule.text(), on)).collect(toImmutableList());
    }
}
