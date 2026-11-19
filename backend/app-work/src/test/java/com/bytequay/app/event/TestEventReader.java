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
package com.bytequay.app.event;

import com.bytequay.app.agenda.PickSettingsService;
import com.bytequay.app.agent.runtime.LaneAgents;
import com.bytequay.app.service.ai.TextOnlyHelper;
import com.bytequay.app.service.credentials.CredentialService;
import com.bytequay.app.service.pr.PullRequestService;
import com.bytequay.app.service.settings.ModelSettingsService;
import com.bytequay.core.domain.EventRead;
import com.bytequay.core.domain.PrDetailFreshness;
import com.bytequay.core.domain.PrTimelineComment;
import com.bytequay.core.domain.PrTimelineEvent;
import com.bytequay.core.domain.PrTimelinePayload;
import com.bytequay.core.domain.PullRequest;
import com.bytequay.core.domain.StoredPrDetail;
import com.bytequay.core.store.AppSettingsStore;
import com.bytequay.core.store.EventReadStore;
import com.bytequay.core.store.PrDetailStore;
import com.bytequay.core.store.PullRequestStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockMakers;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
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
    private final EventReader reader = spy(new EventReader(rows, pullRequests, details, reads,
            new PickSettingsService(settings, new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC)), settings, credentials, mock(ModelSettingsService.class),
            mock(LaneAgents.class), mock(TextOnlyHelper.class), new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC)));

    @Test
    void readsOnlyWhatCameAfterTheUsersLastActionAndIsAddressedToThem()
    {
        // The user reviewed; riley answered in their thread, sam talked to someone else, then a commit landed.
        StoredPrDetail reviewed = detail(
                thread("plugin/storage/Cache.java", 88, comment("me", T1, "Should this also retry deletes?"), comment("riley", T2, "Yes, done in the next commit.")),
                event("commented", "sam", T3, "@alex can you check the docs?"),
                event("committed", "riley", T3.plusSeconds(60), "Retry deletes too"));
        Optional<EventReader.Due> due = EventReader.due(pr(), EventReader.Role.REVIEWER, "pr:owner/repo#12", reviewed, "me", Optional.empty());

        assertThat(due).isPresent();
        assertThat(due.orElseThrow().fresh()).extracting(EventReader.Entry::actor).containsExactly("riley");
        assertThat(due.orElseThrow().fresh().getFirst().yourComment()).contains("Should this also retry deletes?");
        assertThat(due.orElseThrow().codeChanged()).isTrue();
        assertThat(due.orElseThrow().lastAction()).contains(T1);
        assertThat(EventReader.facts(due.orElseThrow(), "me"))
                .contains("You reviewed this pull request.", "Code changed since then: yes.", "in a thread you wrote in", "replying to your comment");

        // A mention that refers to the user counts even though they never acted there; their own later reply settles it.
        StoredPrDetail mentioned = detail(event("commented", "riley", T2, "I did it the way @Me did in owner/repo#3."));
        assertThat(EventReader.due(pr(), EventReader.Role.MENTIONED, "pr:owner/repo#12", mentioned, "me", Optional.empty())).isPresent();
        // So does a Got it after it.
        assertThat(EventReader.due(pr(), EventReader.Role.MENTIONED, "pr:owner/repo#12", mentioned, "me", Optional.of(T3))).isEmpty();
        StoredPrDetail answered = detail(event("commented", "riley", T2, "I did it the way @me did in owner/repo#3."), event("commented", "me", T3, "Thanks!"));
        assertThat(EventReader.due(pr(), EventReader.Role.MENTIONED, "pr:owner/repo#12", answered, "me", Optional.empty())).isEmpty();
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

        // Unsure counts as needing the user; an FYI keeps only Open.
        assertThat(reader.parse("{\"happening\": \"riley pushed a fix.\", \"why\": \"Unclear.\"}", "s", T2, NOW))
                .hasValueSatisfying(value -> assertThat(value.needsYou()).isTrue());
        assertThat(reader.parse("{\"needsYou\": false, \"happening\": \"riley thanked you.\", \"why\": \"Only thanks.\", \"actions\": [{\"kind\": \"REVIEW\"}, "
                + "{\"kind\": \"OPEN\"}]}", "s", T2, NOW)).hasValueSatisfying(value -> assertThat(value.actions()).extracting(EventRead.Action::kind)
                .containsExactly(EventRead.Action.Kind.OPEN));
        assertThat(reader.parse("{\"happening\": \"" + "word ".repeat(30) + "\", \"why\": \"Too long.\"}", "s", T2, NOW)).isEmpty();
        assertThat(reader.parse("not json", "s", T2, NOW)).isEmpty();
    }

    @Test
    void botsNeedNoModelAndAFailedReadIsNotTriedAgain()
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
        // The failed read was asked once over both passes.
        verify(reader, times(1)).ask(anyString());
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

        when(settings.get(EventReader.OFF)).thenReturn(Optional.of("true"));
        reader.readNew();
        when(settings.get(EventReader.OFF)).thenReturn(Optional.empty());
        when(reads.countAfter(any())).thenReturn((long) EventReader.READS_PER_DAY);
        reader.readNew();
        verify(reads, never()).save(any());

        when(reads.countAfter(any())).thenReturn(0L);
        reader.readNew();
        verify(pullRequests).warmDetail("owner/repo", 12, Duration.ofMinutes(1));
        verify(reads).save(any());
    }

    private void watch(PullRequest... open)
    {
        when(credentials.cachedLogin()).thenReturn(Optional.of("me"));
        when(settings.get(EventReader.OFF)).thenReturn(Optional.empty());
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
        when(detail.timeline()).thenReturn(List.of(timeline));
        return detail;
    }

    private static PrTimelineEvent event(String kind, String actor, Instant at, String body)
    {
        return new PrTimelineEvent(1L, kind, actor, at, body, Optional.empty());
    }

    private static PrTimelineEvent thread(String path, int line, PrTimelineComment... comments)
    {
        return new PrTimelineEvent(2L, "review_thread", comments[0].actor(), comments[0].timestamp(), comments[0].body(),
                PrTimelinePayload.empty().toBuilder().path(path).line(line).comments(List.of(comments)).build(), Optional.empty());
    }

    private static PrTimelineComment comment(String actor, Instant at, String body)
    {
        return new PrTimelineComment(3L, actor, null, false, at, body, null, null, null, ImmutableList.of());
    }
}
