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
import io.github.shiftinglabs.shifting.app.service.attention.AttentionMarkService;
import io.github.shiftinglabs.shifting.core.domain.AttentionMark;
import io.github.shiftinglabs.shifting.core.domain.SlackHandoff;
import io.github.shiftinglabs.shifting.core.domain.SlackMessage;
import io.github.shiftinglabs.shifting.core.store.SlackMessageStore;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.groupingBy;

/**
 * Home's Slack cards: one per thread, or per DM conversation, that has messages for the user since their own last word there. A card
 * leaves when the user replies, from Shifting or in Slack, while it is snoozed, and after Done until a newer message comes. A card handed
 * to an agent stays through the user's replies until the agent's turn ends, since those may only tell the sender someone is on it.
 */
@Service
public class SlackCards
{
    // A thread nobody followed up on for this long is old news, though the reader keeps its messages longer.
    private static final Duration SHOWN = Duration.ofDays(7);

    private final SlackMessageStore messages;
    private final AttentionMarkService marks;
    private final SlackHandoffs handoffs;
    private final SlackGroup group;
    private final Clock clock;

    public SlackCards(SlackMessageStore messages, AttentionMarkService marks, SlackHandoffs handoffs, SlackGroup group, Clock clock)
    {
        this.messages = requireNonNull(messages, "messages is null");
        this.marks = requireNonNull(marks, "marks is null");
        this.handoffs = requireNonNull(handoffs, "handoffs is null");
        this.group = requireNonNull(group, "group is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /**
     * One message on a card, in its sender's words.
     *
     * @param sentAt when Slack says it was sent
     * @param blocks Slack's own structure of it as JSON, for a message read from a Slack group's page
     */
    public record Post(String ts, String authorId, String authorName, String text, String permalink, Instant sentAt, Optional<String> blocks) {}

    /**
     * One card.
     *
     * @param key the card's key for Done and Later: its thread's first message, or a DM conversation's first unanswered one
     * @param serverId the Slack workspace's server that found it, which its replies go through
     * @param threadTs the thread's first message, whose replies the card folds
     * @param kind why the card is here: a mention of the user, of one of their groups, a DM, a reply in the user's thread, a channel read
     *         whole, or a channel's catch-up
     * @param yours whether the user started the thread
     * @param posts the messages for the user, oldest first
     * @param handoff where the question the user handed to an agent stands
     */
    public record Card(String key, String serverId, String channelId, String channelName, String threadTs, SlackMessage.Kind kind, boolean yours, Optional<String> group,
            List<Post> posts, Optional<SlackHandoffView> handoff)
    {
        public Card
        {
            requireNonNull(key, "key is null");
            requireNonNull(serverId, "serverId is null");
            posts = ImmutableList.copyOf(posts);
            requireNonNull(handoff, "handoff is null");
        }
    }

    public List<Card> cards()
    {
        Set<String> snoozed = marks.snoozedKeys();
        Map<String, AttentionMark> acknowledged = acknowledged();
        return open().stream()
                .filter(card -> !snoozed.contains(card.card().key().toLowerCase(Locale.ROOT)))
                .filter(card -> Optional.ofNullable(acknowledged.get(card.card().key().toLowerCase(Locale.ROOT)))
                        .map(mark -> seenAfter(card.newest(), mark)).orElse(true))
                .sorted(Comparator.comparing((Open card) -> card.card().posts().getFirst().sentAt()))
                .map(Open::card)
                .collect(toImmutableList());
    }

    /** The cards the user marked done in the last week that no newer message brought back, the latest marked first, to reopen one. */
    public List<Card> done()
    {
        Instant since = clock.instant().minus(SHOWN);
        Map<String, AttentionMark> acknowledged = acknowledged();
        return open().stream()
                .flatMap(card -> Optional.ofNullable(acknowledged.get(card.card().key().toLowerCase(Locale.ROOT)))
                        .filter(mark -> !seenAfter(card.newest(), mark))
                        .flatMap(mark -> markedAt(mark).filter(at -> at.isAfter(since)))
                        .map(at -> Map.entry(at, card.card()))
                        .stream())
                .sorted(Map.Entry.<Instant, Card>comparingByKey().reversed())
                .map(Map.Entry::getValue)
                .collect(toImmutableList());
    }

    private Map<String, AttentionMark> acknowledged()
    {
        return marks.marks().stream()
                .filter(mark -> mark.kind() == AttentionMark.Kind.ACK)
                .collect(toImmutableMap(mark -> mark.key().toLowerCase(Locale.ROOT), mark -> mark, (first, _) -> first));
    }

    /** Every thread and DM conversation with messages for the user since their own last word there, marked or not. */
    private List<Open> open()
    {
        Map<String, SlackHandoff> handedOff = handoffs.all().stream().collect(toImmutableMap(SlackHandoff::card, handoff -> handoff));
        // A channel's catch-up waits for its day; its messages are kept until then.
        List<SlackMessage> recent = messages.since(clock.instant().minus(SHOWN)).stream()
                .filter(message -> message.kind() != SlackMessage.Kind.CATCHUP || group.catchUpDue(message.serverId(), message.channelId()))
                .collect(toImmutableList());
        Set<String> dms = recent.stream().filter(message -> message.kind() == SlackMessage.Kind.DM).map(SlackMessage::channelId).collect(toImmutableSet());
        return recent.stream()
                .collect(groupingBy(message -> conversation(message, dms)))
                .values().stream()
                .map(conversation -> card(conversation, handedOff))
                .flatMap(Optional::stream)
                .collect(toImmutableList());
    }

    private record Open(Card card, Instant newest) {}

    /**
     * A thread, or, in a DM conversation, everything outside a thread, which the user's own messages there answer too; a channel's
     * catch-up is one card for the channel.
     */
    private static String conversation(SlackMessage message, Set<String> dms)
    {
        if (message.kind() == SlackMessage.Kind.CATCHUP) {
            return message.channelId() + ":catchup";
        }
        return message.channelId() + ":" + (dms.contains(message.channelId()) && message.threadTs().isEmpty() ? "" : message.threadRoot());
    }

    private Optional<Open> card(List<SlackMessage> conversation, Map<String, SlackHandoff> handedOff)
    {
        List<SlackMessage> sorted = conversation.stream().sorted(Comparator.comparing(message -> new BigDecimal(message.ts()))).collect(toImmutableList());
        Optional<SlackHandoff> handoff = sorted.stream().map(message -> handedOff.get(key(message))).filter(Objects::nonNull).findFirst();
        Optional<SlackHandoffView> view = handoff.flatMap(handoffs::view);
        // While the agent works, the user's words in the thread leave the card; once its turn ended, a reply answers the card as any reply does.
        Optional<Instant> working = handoff.map(SlackHandoff::at);
        Optional<Instant> ended = view.flatMap(SlackHandoffView::endedAt);
        int lastOwn = -1;
        boolean replied = false;
        for (int index = 0; index < sorted.size(); index++) {
            SlackMessage message = sorted.get(index);
            Instant sent = sentAt(message.ts());
            replied |= message.kind() == SlackMessage.Kind.OWN && working.filter(sent::isAfter).isPresent();
            if (message.kind() == SlackMessage.Kind.OWN && (working.isEmpty() || sent.isBefore(working.orElseThrow()) || ended.filter(sent::isAfter).isPresent())) {
                lastOwn = index;
            }
        }
        List<SlackMessage> open = sorted.subList(lastOwn + 1, sorted.size()).stream().filter(message -> message.kind() != SlackMessage.Kind.OWN).collect(toImmutableList());
        if (open.isEmpty()) {
            return Optional.empty();
        }
        SlackMessage first = open.getFirst();
        // A mention of the user outranks one of their groups, a DM, a reply in their thread, a channel read whole, then a catch-up.
        SlackMessage strongest = open.stream().min(Comparator.comparing(SlackMessage::kind)).orElseThrow();
        String threadTs = first.threadRoot();
        boolean yours = sorted.stream().anyMatch(message -> message.kind() == SlackMessage.Kind.OWN && message.ts().equals(threadTs));
        String key = key(first);
        boolean answered = replied;
        List<Post> posts = open.stream()
                .map(message -> new Post(message.ts(), message.authorId(), message.authorName(), message.text(), message.permalink(), sentAt(message.ts()), message.blocks()))
                .collect(toImmutableList());
        Instant newest = open.stream().map(SlackMessage::firstSeen).max(Comparator.naturalOrder()).orElseThrow();
        return Optional.of(new Open(new Card(key, first.serverId(), first.channelId(), first.channelName(), threadTs, strongest.kind(), yours, strongest.group(), posts,
                view.filter(_ -> handoff.orElseThrow().card().equals(key)).map(found -> found.withReplied(answered))), newest));
    }

    /** The key of the card a message would head; a channel's catch-up has one key, so Done holds until its next messages. */
    private static String key(SlackMessage message)
    {
        return "slack:" + message.channelId() + ":" + (message.kind() == SlackMessage.Kind.CATCHUP ? "catchup" : message.threadRoot());
    }

    /** Done holds until a message the reader finds after it. */
    private static boolean seenAfter(Instant newest, AttentionMark mark)
    {
        return markedAt(mark).map(newest::isAfter).orElse(true);
    }

    /** When the user marked it: Done saves the time of the click as what it had seen. */
    private static Optional<Instant> markedAt(AttentionMark mark)
    {
        try {
            return Optional.of(Instant.parse(mark.seenUpdatedAt()));
        }
        catch (DateTimeParseException _) {
            return Optional.empty();
        }
    }

    private static Instant sentAt(String ts)
    {
        BigDecimal seconds = new BigDecimal(ts);
        return Instant.ofEpochSecond(seconds.longValue(), seconds.remainder(BigDecimal.ONE).movePointRight(9).longValue());
    }
}
