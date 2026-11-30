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
import io.github.shiftinglabs.shifting.agent.spi.AgentCapabilities;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderStatus;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.artifact.ArtifactService;
import io.github.shiftinglabs.shifting.app.artifact.ArtifactView;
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
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.concurrent.ExecutorService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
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
    private static final String KEY = "brief:ws1:owner/repo#128";
    private static final String PAGE = "<!doctype html><html><head><meta charset=\"utf-8\"><meta name=\"verdict\" content=\"not-good\">"
            + "<link rel=\"stylesheet\" href=\"theme.css\"></head><body><main><h1>Uploads retry three times</h1>"
            + "<aside class=\"verdict is-bad\"><p><strong>Not good.</strong> It copies the retry loop.</p></aside></main></body></html>";

    private final ArtifactService artifacts = mock(ArtifactService.class);
    private final BriefRules rules = new BriefRules(new InMemoryAppSettingsStore());
    private final PullRequestService pullRequests = mock(PullRequestService.class);
    private final SelectedPullRequestDiffReader diffs = mock(SelectedPullRequestDiffReader.class);
    private final AgentReviewStore reviews = mock(AgentReviewStore.class);
    private final ModelSettingsService models = mock(ModelSettingsService.class);
    private final LaneAgents lanes = mock(LaneAgents.class);
    private final TextOnlyHelper textOnly = mock(TextOnlyHelper.class);
    // The write runs where it is asked for, so each test sees its end.
    private final BriefService briefs = new BriefService(artifacts, rules, pullRequests, diffs, reviews, models, lanes, textOnly, Clock.fixed(NOW, ZoneOffset.UTC),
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
        when(artifacts.brief("ws1", pullRequest(Optional.empty()))).thenReturn(Optional.empty());
    }

    @Test
    void writesThePageFromThePullRequestAndKeepsItsVerdict()
    {
        rules.save("ws1", new BriefRules.Rules("No copied code", ""));
        when(textOnly.answer(any(AgentModelSetting.class), anyString(), eq(BriefService.INSTRUCTIONS), anyString(), any(), eq(KEY))).thenReturn("```html\n" + PAGE + "\n```");

        BriefView view = briefs.write("ws1", "owner/repo", 128);

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(textOnly).answer(any(AgentModelSetting.class), prompt.capture(), eq(BriefService.INSTRUCTIONS), anyString(), any(), eq(KEY));
        assertThat(prompt.getValue()).contains("Pull request owner/repo#128", "1. No copied code", "--- src/upload/Uploader.java");
        verify(artifacts).saveBrief("ws1", "Uploads retry three times", PAGE, HEAD, pullRequest(Optional.of(ArtifactBrief.Verdict.NOT_GOOD)));
        assertThat(view.writingSince()).isEmpty();
        assertThat(view.failure()).isEmpty();
    }

    @Test
    void saysSinceWhenAPageIsBeingWrittenAndStartsNoSecondWrite()
    {
        // This executor holds the write, as a model call would for a minute or two.
        ExecutorService held = mock(ExecutorService.class);
        BriefService slow = new BriefService(artifacts, rules, pullRequests, diffs, reviews, models, lanes, textOnly, Clock.fixed(NOW, ZoneOffset.UTC), held);

        assertThat(slow.view("ws1", "owner/repo", 128).writingSince()).isEmpty();
        assertThat(slow.write("ws1", "owner/repo", 128).writingSince()).contains(NOW);
        assertThat(slow.write("ws1", "owner/repo", 128).writingSince()).contains(NOW);

        assertThat(slow.view("ws1", "owner/repo", 128).writingSince()).contains(NOW);
        verify(held).execute(any());
    }

    @Test
    void tellsEachVersionsVerdictReadingAnEarlierOneFromItsOwnPageOnce()
    {
        Artifact brief = Artifact.brief("artifact-1", "ws1", "Uploads retry three times", pullRequest(Optional.of(ArtifactBrief.Verdict.NOT_GOOD)), NOW);
        ArtifactPage first = new ArtifactPage("v1", "artifact-1", "p1", 1, "Uploads retry", HEAD, NOW, Optional.empty());
        ArtifactPage second = new ArtifactPage("v2", "artifact-1", "p1", 2, "Uploads retry three times", HEAD, NOW, Optional.empty());
        when(artifacts.brief("ws1", pullRequest(Optional.empty()))).thenReturn(Optional.of(brief));
        when(artifacts.view("ws1", "artifact-1")).thenReturn(new ArtifactView(brief, ImmutableList.of(), ImmutableList.of(first, second), ImmutableList.of()));
        when(artifacts.pageHtml("ws1", "artifact-1", "v1")).thenReturn(Optional.of(PAGE.replace("not-good", "good")));

        BriefView view = briefs.view("ws1", "owner/repo", 128);

        assertThat(view.artifactId()).contains("artifact-1");
        assertThat(view.versions()).containsExactly(new BriefView.Version(first, Optional.of(ArtifactBrief.Verdict.GOOD)),
                new BriefView.Version(second, Optional.of(ArtifactBrief.Verdict.NOT_GOOD)));
        assertThat(briefs.view("ws1", "owner/repo", 128)).isEqualTo(view);
        // The newest version's verdict is the stored one; a saved page never changes, so an earlier one is read a single time.
        verify(artifacts).pageHtml("ws1", "artifact-1", "v1");
        verify(artifacts, never()).pageHtml("ws1", "artifact-1", "v2");
    }

    @Test
    void asksOnceMoreWhenThePageBreaksARuleThenSaysWhyNoPageWasKept()
    {
        rules.save("ws1", new BriefRules.Rules("No copied code", ""));
        String unjudged = PAGE.replace("<meta name=\"verdict\" content=\"not-good\">", "");
        when(textOnly.answer(any(AgentModelSetting.class), anyString(), eq(BriefService.INSTRUCTIONS), anyString(), any(), eq(KEY))).thenReturn(unjudged, PAGE);

        briefs.write("ws1", "owner/repo", 128);

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(textOnly, times(2)).answer(any(AgentModelSetting.class), prompt.capture(), eq(BriefService.INSTRUCTIONS), anyString(), any(), eq(KEY));
        assertThat(prompt.getAllValues().getLast()).contains("Your last page was refused: " + BriefService.VERDICT_MISSING);
        verify(artifacts).saveBrief(eq("ws1"), anyString(), eq(PAGE), eq(HEAD), any());

        // A page that reaches outside the reader twice is not kept, and the brief says why until the next write.
        String linked = PAGE.replace("</main>", "<a href=\"https://example.com/owner/repo/pull/128\">#128</a></main>");
        when(textOnly.answer(any(AgentModelSetting.class), anyString(), eq(BriefService.INSTRUCTIONS), anyString(), any(), eq(KEY))).thenReturn(linked);

        BriefView failed = briefs.write("ws1", "owner/repo", 128);

        assertThat(failed.failure()).hasValueSatisfying(reason -> assertThat(reason).startsWith("The page broke a page rule: the page points outside itself"));
        verify(artifacts, never()).saveBrief(anyString(), anyString(), eq(linked), anyString(), any());
    }

    @Test
    void givesNoVerdictWithoutRulesAndRefusesAPullRequestItHasNotStored()
    {
        when(textOnly.answer(any(AgentModelSetting.class), anyString(), eq(BriefService.INSTRUCTIONS), anyString(), any(), eq(KEY))).thenReturn(PAGE);

        briefs.write("ws1", "owner/repo", 128);

        // The page's own verdict counts for nothing when the user gave no rule to judge by.
        verify(artifacts).saveBrief("ws1", "Uploads retry three times", PAGE, HEAD, pullRequest(Optional.empty()));

        when(pullRequests.findWorkspacePullRequestDetail("ws1", "owner/repo", 7)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> briefs.write("ws1", "owner/repo", 7)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Open this pull request first");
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

        briefs.write("ws1", "owner/repo", 128);

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(textOnly).answer(any(AgentModelSetting.class), prompt.capture(), eq(BriefService.INSTRUCTIONS), anyString(), any(), eq(KEY));
        assertThat(prompt.getValue())
                .contains("Shifting's own agent review of this pull request", "Open findings:\n- [high] The retry loop repeats the sync client's (src/upload/Uploader.java:41)\n")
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
}
