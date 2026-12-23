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
package io.github.shiftinglabs.shifting.app.event;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.spi.AgentCapabilities;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderStatus;
import io.github.shiftinglabs.shifting.app.agenda.PickSettingsService;
import io.github.shiftinglabs.shifting.app.agent.IssueDevelopmentService;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.assistant.AssistantSettings;
import io.github.shiftinglabs.shifting.app.review.CommentWordsService;
import io.github.shiftinglabs.shifting.app.service.ai.TextOnlyHelper;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelSetting;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelType;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.core.domain.AgendaDay;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.EventRead;
import io.github.shiftinglabs.shifting.core.domain.PrDetailFreshness;
import io.github.shiftinglabs.shifting.core.domain.PrRawDetail;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineComment;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.PrTimelinePayload;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssue;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssuePage;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.store.AgendaStore;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import io.github.shiftinglabs.shifting.core.store.EventReadStore;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockMakers;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static io.github.shiftinglabs.shifting.app.service.ai.TextOnlyHelper.BACKGROUND_RUNTIME;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestEventReader
{
    private static final Instant NOW = Instant.parse("2026-11-19T09:00:00Z");
    private static final Instant T1 = NOW.minus(Duration.ofHours(5));
    private static final Instant T2 = NOW.minus(Duration.ofHours(4));
    private static final Instant T3 = NOW.minus(Duration.ofHours(3));

    private final PullRequestStore rows = mock(PullRequestStore.class);
    private final PullRequestService pullRequests = mock(PullRequestService.class);
    private final PrDetailStore details = mock(PrDetailStore.class);
    private final EventReadStore reads = mock(EventReadStore.class);
    private final AppSettingsStore settings = mock(AppSettingsStore.class);
    private final CredentialService credentials = mock(CredentialService.class);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final WorkspaceHostingService hosting = mock(WorkspaceHostingService.class);
    private final IssueDevelopmentService issues = mock(IssueDevelopmentService.class);
    private final AgendaStore agendas = mock(AgendaStore.class);
    private final CommentWordsService words = mock(CommentWordsService.class);
    private final ModelSettingsService models = mock(ModelSettingsService.class);
    private final LaneAgents agents = mock(LaneAgents.class);
    private final TextOnlyHelper textOnly = mock(TextOnlyHelper.class);
    private final EventReader reader = spy(new EventReader(rows, pullRequests, details, workspaces, hosting, issues, reads, agendas,
            new PickSettingsService(settings, new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC)), new AssistantSettings(settings, new ObjectMapper()), credentials,
            words, models, agents, textOnly, new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC)));

    @Test
    void readsOnlyWhatCameAfterTheUsersLastActionAndIsAddressedToThem()
    {
        // The user reviewed; riley answered in their thread, sam talked to someone else, then a commit landed.
        StoredPrDetail reviewed = detail(
                thread("plugin/storage/Cache.java", 88, false, comment("me", T1, "Should this also retry deletes?"), comment("riley", T2, "Yes, done in the next commit.")),
                thread("plugin/storage/Cache.java", 120, true, comment("me", T1, "Name this retryLimit.")),
                event("commented", "sam", T3, "@alex can you check the docs?"),
                event("committed", "riley", T3.plusSeconds(60), "Retry deletes too"));
        PrRawDetail raw = mock(PrRawDetail.class, withSettings().mockMaker(MockMakers.INLINE));
        when(raw.body()).thenReturn("Retries failed writes with backoff.");
        when(reviewed.raw()).thenReturn(raw);
        Optional<EventReader.Due> due = EventReader.due(pr(), EventReader.Role.REVIEWER, "pr:owner/repo#12", reviewed, "me", Optional.empty());

        assertThat(due).isPresent();
        assertThat(due.orElseThrow().fresh()).extracting(EventReader.Entry::kind).containsExactly("review comment", "committed");
        assertThat(due.orElseThrow().fresh().getFirst().yourComment()).contains("Should this also retry deletes?");
        assertThat(due.orElseThrow().codeChanged()).isTrue();
        assertThat(due.orElseThrow().lastAction()).contains(T1);
        // The commits are read against the user's own points.
        assertThat(due.orElseThrow().points())
                .containsExactly("plugin/storage/Cache.java:88: \"Should this also retry deletes?\"", "plugin/storage/Cache.java:120: \"Name this retryLimit.\" (resolved)");
        assertThat(EventReader.facts(due.orElseThrow(), "me"))
                .contains("You reviewed this pull request.", "Code changed since then: yes.", "Your review comments here:", "in a thread you wrote in",
                        "replying to your comment", "Its description:\n\"Retries failed writes with backoff.\"");
        // Commits alone after the review are news too.
        StoredPrDetail pushed = detail(thread("plugin/storage/Cache.java", 88, false, comment("me", T1, "Should this also retry deletes?")),
                event("committed", "riley", T2, "Retry deletes too"));
        assertThat(EventReader.due(pr(), EventReader.Role.REVIEWER, "pr:owner/repo#12", pushed, "me", Optional.empty())).isPresent();

        // A mention that refers to the user counts even though they never acted there; their own later reply settles it.
        StoredPrDetail mentioned = detail(event("commented", "riley", T2, "I did it the way @Me did in owner/repo#3."));
        assertThat(EventReader.due(pr(), EventReader.Role.MENTIONED, "pr:owner/repo#12", mentioned, "me", Optional.empty())).isPresent();
        // So does a Got it after it.
        assertThat(EventReader.due(pr(), EventReader.Role.MENTIONED, "pr:owner/repo#12", mentioned, "me", Optional.of(T3))).isEmpty();
        StoredPrDetail answered = detail(event("commented", "riley", T2, "I did it the way @me did in owner/repo#3."), event("commented", "me", T3, "Thanks!"));
        assertThat(EventReader.due(pr(), EventReader.Role.MENTIONED, "pr:owner/repo#12", answered, "me", Optional.empty())).isEmpty();
    }

    @Test
    void aReviewRequestIsReadWithTheChangeBeforeAnyoneComments()
    {
        PullRequest asked = open(1, 12);
        when(asked.author()).thenReturn("riley");
        when(asked.additions()).thenReturn(120);
        when(asked.deletions()).thenReturn(30);
        when(asked.requestedReviewers()).thenReturn(ImmutableList.of("Me"));
        when(asked.reviewRequestedAt()).thenReturn(T2);
        StoredPrDetail detail = detail(event("commented", "sam", T1, "Looks fine to me."));
        PrRawDetail raw = mock(PrRawDetail.class, withSettings().mockMaker(MockMakers.INLINE));
        when(raw.body()).thenReturn("Deletes retry the way writes do.");
        when(detail.raw()).thenReturn(raw);
        when(rows.findAttentionCandidates()).thenReturn(ImmutableList.of(asked));
        when(details.find(1)).thenReturn(Optional.of(detail));

        // Neither the user's pull request, nor a mention, nor reviewed: the request alone brings it in, and sam's earlier comment stays out.
        assertThat(reader.due("me")).singleElement().satisfies(due -> {
            assertThat(due.role()).isEqualTo(EventReader.Role.REQUESTED);
            assertThat(due.fresh()).extracting(EventReader.Entry::kind).containsExactly(EventReader.REQUEST);
            assertThat(EventReader.facts(due, "me"))
                    .contains("+120 -30 lines", "Your review is requested on this pull request.", "Its description:\n\"Deletes retry the way writes do.\"",
                            "riley asked for your review: \"Deletes retry the way writes do.\"");
        });
        // A Got it after the request settles it until something newer comes.
        assertThat(EventReader.due(asked, EventReader.Role.REQUESTED, "pr:owner/repo#12", detail, "me", Optional.of(T3))).isEmpty();
    }

    @Test
    void readsAnAssignedIssueOnceFromWhatItSays()
    {
        Workspace workspace = new Workspace("ws1", "owner/repo", 1L, RepoRef.of("owner", "repo"), Optional.empty(), Optional.empty(), 1L, RepoRef.of("owner", "repo"),
                Workspace.Topology.DIRECT, "main", "https://github.com/owner/repo.git", Optional.empty(), Optional.empty(), "/tmp/ws1", Optional.empty(), Optional.empty(), 0,
                NOW, NOW, HostingServer.GITHUB_COM);
        when(credentials.cachedLogin()).thenReturn(Optional.of("me"));
        when(workspaces.findAll()).thenReturn(ImmutableList.of(workspace));
        when(hosting.viewerLogin("ws1")).thenReturn(Optional.of("me"));
        when(issues.attention("ws1")).thenReturn(new RepositoryIssuePage(1L, workspace.monitoredRepository(),
                ImmutableList.of(issue(5, ImmutableList.of("Me")), issue(6, ImmutableList.of("sam"))), 0, 100, 2, false, Optional.empty()));
        doReturn("{\"needsYou\": true, \"happening\": \"It asks for a retry limit on deletes in the storage plugin.\", \"why\": \"It is assigned to you.\", "
                + "\"actions\": [{\"kind\": \"START_TASK\"}]}").when(reader).ask(anyString());

        reader.readNew();

        // Only the issue assigned to the user is read, from its title, labels and description.
        ArgumentCaptor<String> facts = ArgumentCaptor.captor();
        verify(reader).ask(facts.capture());
        assertThat(facts.getValue()).contains("Issue owner/repo#5 \"Retry deletes\" by riley, labels storage.", "it is assigned to you", "Deletes give up after one try.");
        ArgumentCaptor<EventRead> saved = ArgumentCaptor.captor();
        verify(reads).save(saved.capture());
        assertThat(saved.getValue().subject()).isEqualTo("issue:ws1:owner/repo#5");
        assertThat(saved.getValue().newest()).isEqualTo(T1);
        // Once read, it is not read again.
        when(reads.find(any())).thenReturn(ImmutableMap.of("issue:ws1:owner/repo#5", saved.getValue()));
        reader.readNew();
        verify(reader, times(1)).ask(anyString());
    }

    @Test
    void keepsOnlyAnswersThatPassTheChecks()
    {
        Optional<EventRead> read = reader.parse("""
                ```json
                {"needsYou": true, "happening": "riley asks whether deletes need the same retry limit.", "why": "It replies to your comment.",
                 "actions": [{"kind": "reply", "text": "Yes, the same limit."}, {"kind": "REPLY"}, {"kind": "MERGE"}, {"kind": "REVIEW"},
                 {"kind": "REVIEW"}, {"kind": "OPEN"}, {"kind": "START_TASK"}]}
                ```""", "pr:owner/repo#12", T2, NOW);
        assertThat(read).hasValueSatisfying(value -> {
            assertThat(value.needsYou()).isTrue();
            assertThat(value.actions()).containsExactly(new EventRead.Action(EventRead.Action.Kind.REPLY, Optional.of("Yes, the same limit.")),
                    new EventRead.Action(EventRead.Action.Kind.REVIEW, Optional.empty()), new EventRead.Action(EventRead.Action.Kind.OPEN, Optional.empty()));
        });

        // A reply nobody would type is not offered.
        assertThat(reader.parse("{\"happening\": \"riley asks about retries.\", \"why\": \"It is your change.\", \"actions\": [{\"kind\": \"REPLY\", \"text\": \"Done. "
                + "word ".repeat(20) + "\"}, {\"kind\": \"OPEN\"}]}", "s", T2, NOW)).hasValueSatisfying(value -> assertThat(value.actions())
                .extracting(EventRead.Action::kind).containsExactly(EventRead.Action.Kind.OPEN));

        // Unsure counts as needing the user; an FYI keeps only Open.
        assertThat(reader.parse("{\"happening\": \"riley pushed a fix.\", \"why\": \"Unclear.\"}", "s", T2, NOW))
                .hasValueSatisfying(value -> assertThat(value.needsYou()).isTrue());
        assertThat(reader.parse("{\"needsYou\": false, \"happening\": \"riley thanked you.\", \"why\": \"Only thanks.\", \"actions\": [{\"kind\": \"REVIEW\"}, "
                + "{\"kind\": \"OPEN\"}]}", "s", T2, NOW)).hasValueSatisfying(value -> assertThat(value.actions()).extracting(EventRead.Action::kind)
                .containsExactly(EventRead.Action.Kind.OPEN));
        // The phone card shows 90 characters of what is happening.
        assertThat(reader.parse("{\"happening\": \"" + "x".repeat(90) + "\", \"why\": \"Fits.\"}", "s", T2, NOW)).isPresent();
        assertThat(reader.parse("{\"happening\": \"" + "x".repeat(91) + "\", \"why\": \"Too long.\"}", "s", T2, NOW)).isEmpty();
        assertThat(reader.parse("{\"happening\": \"Adds retries.\", \"why\": \"" + "word ".repeat(21) + "\"}", "s", T2, NOW)).isEmpty();
        assertThat(reader.parse("not json", "s", T2, NOW)).isEmpty();
        // An intent comes along when it fits; a longer one is left out without failing the read.
        String intent = "Retries failed deletes like writes, so a flaky store no longer fails the query.";
        assertThat(reader.parse("{\"happening\": \"Adds retries.\", \"why\": \"Fits.\", \"intent\": \"" + intent + "\"}", "s", T2, NOW))
                .hasValueSatisfying(value -> assertThat(value.intent()).contains(intent));
        assertThat(reader.parse("{\"happening\": \"Adds retries.\", \"why\": \"Fits.\", \"intent\": \"" + "x".repeat(EventRead.INTENT_CHARACTERS + 1) + "\"}", "s", T2,
                NOW)).hasValueSatisfying(value -> assertThat(value.intent()).isEmpty());
    }

    @Test
    void botsNeedNoModelAndAFailedReadGetsOneMoreTryOnly()
    {
        PullRequest first = open(1, 12);
        PullRequest second = open(2, 13);
        watch(first, second);
        StoredPrDetail bots = detail(event("commented", "ci-reporter[bot]", T2, "Coverage went down by 0.1%."));
        StoredPrDetail asked = detail(event("commented", "riley", T2, "@me can you take a look?"));
        when(details.find(1)).thenReturn(Optional.of(bots));
        when(details.find(2)).thenReturn(Optional.of(asked));
        doThrow(new IllegalStateException("model unavailable")).when(reader).ask(anyString());

        reader.readNew();
        reader.readNew();

        ArgumentCaptor<EventRead> saved = ArgumentCaptor.captor();
        verify(reads).save(saved.capture());
        assertThat(saved.getValue().subject()).isEqualTo("pr:owner/repo#12");
        assertThat(saved.getValue().needsYou()).isFalse();
        // The failed read was tried twice over both passes.
        verify(reader, times(2)).ask(anyString());
        assertThat(reader.calls).hasSize(2);
    }

    @Test
    void keepsWhatASecondTryAnswers()
    {
        watch(open(1, 12));
        StoredPrDetail asked = detail(event("commented", "riley", T2, "@me can you take a look?"));
        when(details.find(1)).thenReturn(Optional.of(asked));
        doThrow(new IllegalStateException("The model did not answer in time"))
                .doReturn("{\"needsYou\": true, \"happening\": \"riley asks you to look at the change.\", \"why\": \"You are asked directly.\"}").when(reader).ask(anyString());

        reader.readNew();
        verify(reads).save(any());
    }

    @Test
    void readsAtExtraWhenTasksRunAtMax()
    {
        AgentLaneId claude = new AgentLaneId("claude");
        when(models.agentModel(AgentModelType.DEVELOPMENT, Optional.empty()))
                .thenReturn(new AgentModelSetting(AgentModelType.DEVELOPMENT, true, "claude", "Claude Code", "opus", "Opus", Optional.of("Max")));
        when(agents.status(claude, Optional.of("opus")))
                .thenReturn(new AgentProviderStatus(claude, AgentProviderStatus.Readiness.READY, Optional.empty(), "ready", AgentCapabilities.none()));
        reader.ask("Someone mentioned you");
        verify(textOnly).answer(eq(claude), eq(Optional.of("opus")), eq(Optional.of("Extra")), eq("Someone mentioned you"), anyString(), anyString(), eq(BACKGROUND_RUNTIME));
    }

    @Test
    void readsAgainOnceUnderNewRulesWhatIsPickedToday()
    {
        watch(open(1, 12), open(2, 13));
        StoredPrDetail asked = detail(event("commented", "riley", T2, "@me can you take a look?"));
        when(details.find(1)).thenReturn(Optional.of(asked));
        when(details.find(2)).thenReturn(Optional.of(asked));
        when(reads.find(any())).thenReturn(ImmutableMap.of(
                "pr:owner/repo#12", new EventRead("pr:owner/repo#12", T2, T2, true, "riley asks you, sam and alex to look.", "Asked.", ImmutableList.of(), 0, Optional.empty()),
                "pr:owner/repo#13", new EventRead("pr:owner/repo#13", T2, T2, true, "riley asks you, sam and alex to look.", "Asked.", ImmutableList.of(), 0, Optional.empty())));
        AgendaItem picked = mock(AgendaItem.class, withSettings().mockMaker(MockMakers.INLINE));
        when(picked.ref()).thenReturn("pr:owner/repo#12");
        AgendaDay today = mock(AgendaDay.class, withSettings().mockMaker(MockMakers.INLINE));
        when(today.items()).thenReturn(ImmutableList.of(picked));
        when(today.stepUp()).thenReturn(Optional.empty());
        when(agendas.find(LocalDate.ofInstant(NOW, ZoneId.systemDefault()))).thenReturn(Optional.of(today));
        doReturn("{\"needsYou\": true, \"happening\": \"Adds retries to failed deletes; your review is asked.\", \"why\": \"riley asked you.\"}")
                .when(reader).ask(anyString());

        reader.readNew();

        // Only today's pick is read again; the other waits for newer activity.
        ArgumentCaptor<EventRead> saved = ArgumentCaptor.captor();
        verify(reads).save(saved.capture());
        assertThat(saved.getValue().subject()).isEqualTo("pr:owner/repo#12");
        assertThat(saved.getValue().rules()).isEqualTo(EventReader.RULES);
        when(reads.find(any())).thenReturn(ImmutableMap.of("pr:owner/repo#12", saved.getValue(),
                "pr:owner/repo#13", new EventRead("pr:owner/repo#13", T2, T2, true, "riley asks you, sam and alex to look.", "Asked.", ImmutableList.of(), 0, Optional.empty())));
        reader.readNew();
        verify(reader, times(1)).ask(anyString());
    }

    @Test
    void dropsAReadOnceTheUserAnswers()
    {
        watch(open(1, 12));
        StoredPrDetail answered = detail(event("commented", "riley", T1, "@me can you take a look?"), event("commented", "me", T2, "Looking now."));
        when(details.find(1)).thenReturn(Optional.of(answered));
        when(reads.find(any())).thenReturn(ImmutableMap.of("pr:owner/repo#12", new EventRead("pr:owner/repo#12", T1, T1, true, "riley asks you to look at the change.",
                "You are asked directly.", ImmutableList.of(), EventReader.RULES, Optional.empty())));

        reader.readNew();

        verify(reads).delete(ImmutableList.of("pr:owner/repo#12"));
        verify(reads, never()).save(any());
    }

    @Test
    void respectsTheSwitchAndTheDailyCapAndRefreshesDetailsThatFellBehind()
    {
        PullRequest behind = open(1, 12);
        watch(behind);
        when(details.findFreshness(ImmutableSet.of(1L))).thenReturn(ImmutableMap.of(1L, new PrDetailFreshness(Optional.empty(), Optional.of(T1), Optional.empty(),
                Optional.empty())));
        StoredPrDetail asked = detail(event("commented", "riley", T2, "@me can you take a look?"));
        when(details.find(1)).thenReturn(Optional.of(asked));
        doReturn("{\"needsYou\": true, \"happening\": \"riley asks you to look at the change.\", \"why\": \"You are asked directly.\"}").when(reader).ask(anyString());

        // Read what people ask, turned off in Settings → Rules.
        when(settings.get("assistant.permissions")).thenReturn(Optional.of("{\"readAsks\":false}"));
        reader.readNew();
        when(settings.get("assistant.permissions")).thenReturn(Optional.empty());
        when(reads.countAfter(any())).thenReturn((long) EventReader.READS_PER_DAY);
        reader.readNew();
        verify(reads, never()).save(any());

        when(reads.countAfter(any())).thenReturn(0L);
        reader.readNew();
        verify(pullRequests).warmDetail("owner/repo", 12, Duration.ofMinutes(1));
        verify(reads).save(any());
    }

    @Test
    void countsEveryModelCallAgainstTheDailyCapThoughItsReadIsReplacedOrFails()
    {
        PullRequest first = open(1, 12);
        PullRequest second = open(2, 13);
        watch(first, second);
        StoredPrDetail asked = detail(event("commented", "riley", T2, "@me can you take a look?"));
        StoredPrDetail again = detail(event("commented", "sam", T3, "@me one more question"));
        when(details.find(1)).thenReturn(Optional.of(asked));
        when(details.find(2)).thenReturn(Optional.of(again));
        when(reads.countAfter(any())).thenReturn(0L);
        // A day of calls whose reads were replaced by newer ones or failed, so none of them is stored, leaves room for one; the oldest is past.
        reader.calls.add(NOW.minus(Duration.ofHours(25)));
        IntStream.range(1, EventReader.READS_PER_DAY).forEach(call -> reader.calls.add(NOW.minus(Duration.ofMinutes(call))));
        doReturn("{\"needsYou\": true, \"happening\": \"Someone asks you to look at the change.\", \"why\": \"You are asked directly.\"}").when(reader).ask(anyString());

        reader.readNew();
        verify(reader, times(1)).ask(anyString());
        assertThat(reader.calls).hasSize(EventReader.READS_PER_DAY);
    }

    @Test
    void draftsTheReplyToWordsInAReviewThreadForThatThread()
    {
        PullRequest theirs = open(1, 12);
        watch(theirs);
        // The newest words to the user are riley's, in the thread the user started; sam's earlier comment is on the pull request itself.
        StoredPrDetail asked = detail(event("commented", "sam", T1, "@me nice cleanup."),
                thread("plugin/storage/Cache.java", 88, false, comment("me", T1, "Should this also retry deletes?"), comment("riley", T2, "Yes. Should it cap them?")));
        when(details.find(1)).thenReturn(Optional.of(asked));
        doReturn("{\"needsYou\": true, \"happening\": \"riley asks whether retries should be capped.\", \"why\": \"riley asks you in your thread.\", "
                + "\"actions\": [{\"kind\": \"REPLY\", \"text\": \"Yes, cap them at three.\"}]}").when(reader).ask(anyString());
        when(words.samples(Optional.empty(), theirs.repo(), theirs.number())).thenReturn(ImmutableList.of("static import"));

        reader.readNew();
        verify(reader).ask(contains("typed by hand"));
        ArgumentCaptor<EventRead> saved = ArgumentCaptor.captor();
        verify(reads).save(saved.capture());
        assertThat(saved.getValue().actions()).singleElement().satisfies(action -> {
            assertThat(action.text()).contains("Yes, cap them at three.");
            assertThat(action.thread()).contains(3L);
        });
    }

    private void watch(PullRequest... open)
    {
        when(credentials.cachedLogin()).thenReturn(Optional.of("me"));
        ImmutableSet<Long> ids = ImmutableList.copyOf(open).stream().map(PullRequest::id).collect(ImmutableSet.toImmutableSet());
        when(rows.findAttentionCandidates()).thenReturn(ImmutableList.copyOf(open));
        when(pullRequests.findMentioned(any())).thenReturn(ids);
    }

    private static PullRequest open(long id, int number)
    {
        PullRequest pr = pr();
        when(pr.id()).thenReturn(id);
        when(pr.repo()).thenReturn("owner/repo");
        when(pr.number()).thenReturn(number);
        when(pr.activityAt()).thenReturn(T2);
        return pr;
    }

    private static PullRequest pr()
    {
        return mock(PullRequest.class, withSettings().mockMaker(MockMakers.INLINE));
    }

    private static StoredPrDetail detail(PrTimelineEvent... timeline)
    {
        StoredPrDetail detail = mock(StoredPrDetail.class, withSettings().mockMaker(MockMakers.INLINE));
        when(detail.timeline()).thenReturn(ImmutableList.copyOf(timeline));
        return detail;
    }

    private static PrTimelineEvent event(String kind, String actor, Instant at, String body)
    {
        return new PrTimelineEvent(1L, kind, actor, at, body, Optional.empty());
    }

    private static PrTimelineEvent thread(String path, int line, boolean resolved, PrTimelineComment... comments)
    {
        return new PrTimelineEvent(2L, "review_thread", comments[0].actor(), comments[0].timestamp(), comments[0].body(),
                PrTimelinePayload.empty().toBuilder().path(path).line(line).resolved(resolved).comments(ImmutableList.copyOf(comments)).build(), Optional.empty());
    }

    private static RepositoryIssue issue(int number, List<String> assignees)
    {
        return new RepositoryIssue(number, number, "Retry deletes", "Deletes give up after one try.", "riley", "", "https://github.com/owner/repo/issues/" + number,
                ImmutableList.of("storage"), assignees, 0, T1, T2, Optional.empty());
    }

    private static PrTimelineComment comment(String actor, Instant at, String body)
    {
        return new PrTimelineComment(3L, actor, null, false, at, body, null, null, null, ImmutableList.of());
    }
}
