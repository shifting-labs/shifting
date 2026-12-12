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
package io.github.shiftinglabs.shifting.app.slack;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.app.service.attention.AttentionMarkService;
import io.github.shiftinglabs.shifting.core.domain.AttentionMark;
import io.github.shiftinglabs.shifting.core.domain.SlackHandoff;
import io.github.shiftinglabs.shifting.core.domain.SlackMessage;
import io.github.shiftinglabs.shifting.core.store.SlackMessageStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestSlackCards
{
    private static final Instant NOW = Instant.ofEpochSecond(1796730000);

    private final SlackMessageStore store = mock(SlackMessageStore.class);
    private final AttentionMarkService marks = mock(AttentionMarkService.class);
    private final SlackHandoffs handoffs = mock(SlackHandoffs.class);
    private final SlackGroup group = mock(SlackGroup.class);
    private final SlackCards cards = new SlackCards(store, marks, handoffs, group, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void setUp()
    {
        when(marks.snoozedKeys()).thenReturn(ImmutableSet.of());
        when(marks.marks()).thenReturn(ImmutableList.of());
        when(handoffs.all()).thenReturn(ImmutableList.of());
    }

    @Test
    void showsAThreadUntilTheUserRepliesAndAgainWhenAskedAgain()
    {
        messages(
                message("C0REL", "1796720000.000100", Optional.empty(), SlackMessage.Kind.MENTION, "U0PRIYA", 0),
                message("C0REL", "1796720100.000100", Optional.of("1796720000.000100"), SlackMessage.Kind.OWN, "U0SAM", 60));
        assertThat(cards.cards()).isEmpty();

        messages(
                message("C0REL", "1796720000.000100", Optional.empty(), SlackMessage.Kind.MENTION, "U0PRIYA", 0),
                message("C0REL", "1796720100.000100", Optional.of("1796720000.000100"), SlackMessage.Kind.OWN, "U0SAM", 60),
                message("C0REL", "1796720200.000100", Optional.of("1796720000.000100"), SlackMessage.Kind.GROUP, "U0JORDAN", 120));
        assertThat(cards.cards()).singleElement().satisfies(card -> {
            assertThat(card.key()).isEqualTo("slack:C0REL:1796720000.000100");
            assertThat(card.threadTs()).isEqualTo("1796720000.000100");
            assertThat(card.posts()).extracting(SlackCards.Post::authorId).containsExactly("U0JORDAN");
            assertThat(card.posts().getFirst().sentAt()).isEqualTo(Instant.ofEpochSecond(1796720200, 100_000));
        });
    }

    @Test
    void showsOthersRepliesInTheUsersOwnThreadUntilTheyReply()
    {
        messages(
                message("C0REL", "1796720000.000100", Optional.empty(), SlackMessage.Kind.OWN, "U0SAM", 0),
                message("C0REL", "1796720100.000100", Optional.of("1796720000.000100"), SlackMessage.Kind.THREAD, "U0JORDAN", 60),
                message("C0OPS", "1796720000.000200", Optional.of("1796719000.000100"), SlackMessage.Kind.OWN, "U0SAM", 0),
                message("C0OPS", "1796720200.000100", Optional.of("1796719000.000100"), SlackMessage.Kind.THREAD, "U0ALEX", 120),
                message("C0OPS", "1796720300.000100", Optional.of("1796719000.000100"), SlackMessage.Kind.MENTION, "U0ALEX", 180));
        assertThat(cards.cards()).extracting(SlackCards.Card::key, SlackCards.Card::kind, SlackCards.Card::yours).containsExactly(
                tuple("slack:C0REL:1796720000.000100", SlackMessage.Kind.THREAD, true),
                // A mention in a thread the user only replied in shows as the mention.
                tuple("slack:C0OPS:1796719000.000100", SlackMessage.Kind.MENTION, false));
    }

    @Test
    void showsAChannelReadWholeByMessageAndACatchUpAsOneCardOnlyOnItsDay()
    {
        messages(
                message("C0INCIDENTS", "1796720000.000100", Optional.empty(), SlackMessage.Kind.CHANNEL, "U0LEE", 0),
                message("C0DESIGN", "1796720100.000100", Optional.empty(), SlackMessage.Kind.CATCHUP, "U0LEE", 60),
                message("C0DESIGN", "1796720200.000100", Optional.empty(), SlackMessage.Kind.CATCHUP, "U0ALEX", 120));
        when(group.catchUpDue("slack-1", "C0DESIGN")).thenReturn(false);
        assertThat(cards.cards()).extracting(SlackCards.Card::key, SlackCards.Card::kind)
                .containsExactly(tuple("slack:C0INCIDENTS:1796720000.000100", SlackMessage.Kind.CHANNEL));

        when(group.catchUpDue("slack-1", "C0DESIGN")).thenReturn(true);
        assertThat(cards.cards()).extracting(SlackCards.Card::key, SlackCards.Card::kind, card -> card.posts().size()).containsExactly(
                tuple("slack:C0INCIDENTS:1796720000.000100", SlackMessage.Kind.CHANNEL, 1),
                tuple("slack:C0DESIGN:catchup", SlackMessage.Kind.CATCHUP, 2));
    }

    @Test
    void keepsADmConversationOnOneCardUntilTheUserAnswers()
    {
        messages(
                message("D0PRIYA", "1796720000.000100", Optional.empty(), SlackMessage.Kind.DM, "U0PRIYA", 0),
                message("D0PRIYA", "1796720030.000100", Optional.empty(), SlackMessage.Kind.DM, "U0PRIYA", 0),
                message("C0REL", "1796720040.000100", Optional.empty(), SlackMessage.Kind.MENTION, "U0ALEX", 0));
        assertThat(cards.cards()).extracting(SlackCards.Card::key).containsExactly("slack:D0PRIYA:1796720000.000100", "slack:C0REL:1796720040.000100");
        assertThat(cards.cards().getFirst().posts()).hasSize(2);

        messages(
                message("D0PRIYA", "1796720000.000100", Optional.empty(), SlackMessage.Kind.DM, "U0PRIYA", 0),
                message("D0PRIYA", "1796720050.000100", Optional.empty(), SlackMessage.Kind.OWN, "U0SAM", 60),
                message("D0PRIYA", "1796720090.000100", Optional.empty(), SlackMessage.Kind.DM, "U0PRIYA", 120));
        assertThat(cards.cards()).extracting(SlackCards.Card::key).containsExactly("slack:D0PRIYA:1796720090.000100");
    }

    @Test
    void aCardHandedToAnAgentStaysThroughTheUsersRepliesAndCarriesWhereItStands()
    {
        // Priya asks, Sam answers, Priya asks again and Sam hands that to an agent, then tells her someone is on it.
        messages(
                message("C0REL", "1796720000.000100", Optional.empty(), SlackMessage.Kind.MENTION, "U0PRIYA", 0),
                message("C0REL", "1796720100.000100", Optional.of("1796720000.000100"), SlackMessage.Kind.OWN, "U0SAM", 60),
                message("C0REL", "1796720200.000100", Optional.of("1796720000.000100"), SlackMessage.Kind.MENTION, "U0PRIYA", 120),
                message("C0REL", "1796720400.000100", Optional.of("1796720000.000100"), SlackMessage.Kind.OWN, "U0SAM", 240));
        assertThat(cards.cards()).isEmpty();

        SlackHandoff handoff = new SlackHandoff("slack:C0REL:1796720000.000100", "task-1", Optional.empty(), ImmutableList.of("Is it a bug?"), "Reproduce it",
                Optional.of("Looking into it."), Instant.ofEpochSecond(1796720300), Optional.empty());
        SlackHandoffView view = new SlackHandoffView("task-1", Optional.of("ws1"), "Is it a bug?", "Codex CLI", Optional.empty(), Optional.empty(), "acme/engine", Optional.empty(),
                SlackHandoffView.Status.RUNNING, ImmutableList.of(), Optional.empty(), Optional.empty(), Optional.empty(), handoff.questions(), handoff.plan(),
                handoff.letThemKnow(), handoff.at(), Optional.empty(), Optional.empty(), false);
        when(handoffs.all()).thenReturn(ImmutableList.of(handoff));
        when(handoffs.view(handoff)).thenReturn(Optional.of(view));
        assertThat(cards.cards()).singleElement().satisfies(card -> {
            assertThat(card.posts()).extracting(SlackCards.Post::ts).containsExactly("1796720200.000100");
            // Sam told Priya someone is on it, so the card offers no short reply again.
            assertThat(card.handoff()).contains(view.withReplied(true));
        });
        // Once the agent answered, a reply answers the card as any reply does.
        SlackHandoffView answered = new SlackHandoffView("task-1", Optional.of("ws1"), "Is it a bug?", "Codex CLI", Optional.empty(), Optional.empty(), "acme/engine",
                Optional.empty(), SlackHandoffView.Status.ANSWERED, ImmutableList.of(), Optional.empty(), Optional.of("A bug."), Optional.empty(), handoff.questions(),
                handoff.plan(), handoff.letThemKnow(), handoff.at(), Optional.of(Instant.ofEpochSecond(1796720350)), Optional.empty(), false);
        when(handoffs.view(handoff)).thenReturn(Optional.of(answered));
        assertThat(cards.cards()).isEmpty();
    }

    @Test
    void hidesSnoozedCardsAndDoneOnesUntilANewerMessage()
    {
        messages(
                message("C0REL", "1796720000.000100", Optional.empty(), SlackMessage.Kind.MENTION, "U0PRIYA", 0),
                message("C0OPS", "1796720010.000100", Optional.empty(), SlackMessage.Kind.MENTION, "U0ALEX", 0),
                message("C0DOC", "1796720020.000100", Optional.empty(), SlackMessage.Kind.MENTION, "U0CASEY", 300));
        when(marks.snoozedKeys()).thenReturn(ImmutableSet.of("slack:c0rel:1796720000.000100"));
        when(marks.marks()).thenReturn(ImmutableList.of(
                done("slack:C0OPS:1796720010.000100", NOW.minus(Duration.ofHours(1)).plusSeconds(60)),
                done("slack:C0DOC:1796720020.000100", NOW.minus(Duration.ofHours(1)).plusSeconds(60))));

        assertThat(cards.cards()).extracting(SlackCards.Card::key).containsExactly("slack:C0DOC:1796720020.000100");
        // What was marked done this week and stays done can be reopened; one a newer message brought back is a card again.
        assertThat(cards.done()).extracting(SlackCards.Card::key).containsExactly("slack:C0OPS:1796720010.000100");
    }

    @Test
    void listsDoneCardsLatestFirstAndForgetsOnesMarkedBeforeTheWeek()
    {
        messages(
                message("C0REL", "1796720000.000100", Optional.empty(), SlackMessage.Kind.MENTION, "U0PRIYA", 0),
                message("C0OPS", "1796720010.000100", Optional.empty(), SlackMessage.Kind.MENTION, "U0ALEX", 0),
                message("C0DOC", "1796720020.000100", Optional.empty(), SlackMessage.Kind.MENTION, "U0CASEY", 0));
        when(marks.marks()).thenReturn(ImmutableList.of(
                done("slack:C0REL:1796720000.000100", NOW.minus(Duration.ofMinutes(30))),
                done("slack:C0OPS:1796720010.000100", NOW.minus(Duration.ofMinutes(10))),
                done("slack:C0DOC:1796720020.000100", NOW.minus(Duration.ofDays(8)))));

        assertThat(cards.done()).extracting(SlackCards.Card::key).containsExactly("slack:C0OPS:1796720010.000100", "slack:C0REL:1796720000.000100");
    }

    private void messages(SlackMessage... messages)
    {
        when(store.since(NOW.minus(Duration.ofDays(7)))).thenReturn(ImmutableList.copyOf(messages));
    }

    /** A message the reader first found {@code seenAfter} seconds into the last hour. */
    private static SlackMessage message(String channel, String ts, Optional<String> threadTs, SlackMessage.Kind kind, String author, long seenAfter)
    {
        return new SlackMessage("slack-1", channel, channel.startsWith("D") ? "DM" : "#release", ts, threadTs, author, author.substring(2), "please look",
                "https://example.slack.com/p", kind, kind == SlackMessage.Kind.GROUP ? Optional.of("@platform-team") : Optional.empty(),
                NOW.minus(Duration.ofHours(1)).plusSeconds(seenAfter), Optional.empty());
    }

    private static AttentionMark done(String key, Instant at)
    {
        return new AttentionMark(key, AttentionMark.Kind.ACK, Optional.empty(), at.toString(), Optional.empty(), "done", Optional.empty());
    }
}
