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
package io.github.shiftinglabs.shifting.remote.server.chat;

import com.google.common.base.Splitter;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.ImmutableSetMultimap;
import com.google.common.collect.Streams;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.React;
import io.github.shiftinglabs.shifting.remote.protocol.GitHubUser;
import io.github.shiftinglabs.shifting.remote.server.chat.Chats.Tell;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatBlockEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatConversationEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatFriendEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatMessageEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatPersonEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatReachEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatReactionEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatBlockRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatFriendRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatMessageRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatReachRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatReactionRepository;
import io.github.shiftinglabs.shifting.remote.server.entity.AccountEntity;
import io.github.shiftinglabs.shifting.remote.server.repository.AccountRepository;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static com.google.common.collect.ImmutableSetMultimap.toImmutableSetMultimap;
import static java.util.Objects.requireNonNull;
import static java.util.function.Function.identity;

/** Messages as devices hear them, of direct conversations and of groups' topics alike. */
@Component
class ChatMessages
{
    /** Whom GitHub shows in place of someone who's gone; a group keeps the place of their messages. */
    static final GitHubUser GHOST = new GitHubUser(10137, "ghost");
    /** A thread's summary shows at most this many of the people in it. */
    private static final int SHOWN_IN_THREAD = 3;
    /** What a search looks through at most: so many messages, and so many characters of them. */
    static final int MOST_SEARCHED = 20_000;
    static final int MOST_CHARACTERS_SEARCHED = 1_000_000;

    private final AccountRepository accounts;
    private final ChatBlockRepository blocks;
    private final ChatFriendRepository friends;
    private final ChatMessageRepository messages;
    private final ChatReactionRepository reactions;
    private final ChatReachRepository reaches;

    ChatMessages(AccountRepository accounts, ChatBlockRepository blocks, ChatFriendRepository friends, ChatMessageRepository messages, ChatReactionRepository reactions,
            ChatReachRepository reaches)
    {
        this.accounts = requireNonNull(accounts, "accounts is null");
        this.blocks = requireNonNull(blocks, "blocks is null");
        this.friends = requireNonNull(friends, "friends is null");
        this.messages = requireNonNull(messages, "messages is null");
        this.reactions = requireNonNull(reactions, "reactions is null");
        this.reaches = requireNonNull(reaches, "reaches is null");
    }

    Optional<GitHubUser> github(String accountId)
    {
        return accounts.findById(accountId).flatMap(AccountEntity::getGitHub);
    }

    /** Whether a person blocked someone. */
    boolean blocked(String accountId, String otherId)
    {
        return github(otherId).filter(other -> blocks.existsById(ChatBlockEntity.id(accountId, other.id()))).isPresent();
    }

    /** What someone wrote reaches this person no more. */
    void unreach(String accountId, String fromId)
    {
        reaches.deleteBetween(accountId, fromId);
    }

    /** Who blocked each of these people. */
    ImmutableSetMultimap<String, String> blockers(Collection<String> accountIds)
    {
        Map<Long, String> byGitHub = accounts.findAllById(accountIds).stream()
                .filter(account -> account.getGitHub().isPresent())
                .collect(toImmutableMap(account -> account.getGitHub().orElseThrow().id(), AccountEntity::getId));
        return byGitHub.isEmpty() ? ImmutableSetMultimap.of()
                : blocks.findByGithubIdIn(byGitHub.keySet()).stream().collect(toImmutableSetMultimap(block -> byGitHub.get(block.getGithubId()), ChatBlockEntity::getBlockerId));
    }

    /** What a push to someone shows of a message: its start, if they want its text and their app wouldn't cover it. */
    Optional<String> pushed(ChatPersonEntity them, String fromId, String text)
    {
        boolean covered = them.privacy().cover() && OffensiveWords.in(text) && !friends.existsById(ChatFriendEntity.id(them.getAccountId(), fromId));
        return them.notifications().showText() && !covered ? Optional.of(Chats.preview(text)) : Optional.empty();
    }

    /** What changed in a conversation since the change a device holds, or its newest page when it holds none or too much changed. */
    Optional<ChatFrame.Messages> since(ChatConversationEntity conversation, String accountId, Optional<Long> seen)
    {
        if (seen.orElse(0L) >= conversation.getChanges()) {
            return Optional.empty();
        }
        String conversationId = conversation.getId();
        List<ChatMessageEntity> changed = seen.map(change -> messages.changedSince(conversationId, accountId, change, Limit.of(ChatFrame.MAX_PAGE + 1))).orElse(ImmutableList.of());
        boolean gap = seen.isEmpty() || changed.size() > ChatFrame.MAX_PAGE;
        List<ChatMessageEntity> missed = gap ? messages.before(conversationId, accountId, Long.MAX_VALUE, Limit.of(ChatFrame.MAX_PAGE)) : changed;
        return missed.isEmpty() ? Optional.empty() : Optional.of(new ChatFrame.Messages(UUID.fromString(conversationId), Optional.empty(),
                heardBy(accountId, missed.stream().sorted(Comparator.comparingLong(ChatMessageEntity::getNumber)).collect(toImmutableList())), gap, Optional.empty()));
    }

    /** Messages as they were sent or changed, for each of these people. */
    List<Tell> news(String conversationId, List<ChatMessageEntity> changed, Collection<String> accountIds)
    {
        List<ChatFrame.Message> heard = heard(changed);
        Map<String, ImmutableSet<String>> reached = reaches.findByMessageIdIn(changed.stream().map(ChatMessageEntity::getId).toList()).stream()
                .collect(Collectors.groupingBy(ChatReachEntity::getAccountId, Collectors.mapping(ChatReachEntity::getMessageId, toImmutableSet())));
        ChatFrame.Messages news = news(conversationId, heard);
        return accountIds.stream()
                .map(id -> new Tell(id, reached.containsKey(id) ? news(conversationId, reaching(id, reached.get(id), heard)) : news))
                .collect(toImmutableList());
    }

    private static ChatFrame.Messages news(String conversationId, List<ChatFrame.Message> messages)
    {
        return new ChatFrame.Messages(UUID.fromString(conversationId), Optional.empty(), messages, false, Optional.empty());
    }

    /** The page a device asked for: what comes right before a message, in the conversation or in one of its threads. */
    ChatFrame.Messages older(String conversationId, String accountId, ChatFrame.Older asked)
    {
        Limit limit = Limit.of(ChatFrame.MAX_PAGE);
        List<ChatMessageEntity> page = asked.thread()
                .map(thread -> messages.inThread(conversationId, thread.toString(), asked.before(), limit))
                .orElseGet(() -> messages.before(conversationId, accountId, asked.before(), limit));
        return new ChatFrame.Messages(UUID.fromString(conversationId), asked.thread(), heardBy(accountId, page.reversed()), false, Optional.of(asked.before()));
    }

    /** A conversation's pinned messages, each with its start alone, as they all come at once and again and again; but the ones left out for whoever hears it. */
    ChatFrame.Pins pins(String conversationId, Predicate<ChatMessageEntity> shown)
    {
        List<ChatMessageEntity> pinned = messages.pinned(conversationId).stream().filter(shown).collect(toImmutableList());
        return new ChatFrame.Pins(UUID.fromString(conversationId), Streams.zip(pinned.stream(), heard(pinned).stream(), (message, heard) -> {
            ChatMessageEntity.Pin pin = message.getPin().orElseThrow();
            return new ChatFrame.Pins.Pinned(with(heard, Chats.preview(heard.text()), heard.reaches()), github(pin.byId()).orElse(GHOST), pin.at());
        }).collect(toImmutableList()));
    }

    /**
     * Pins a message, or unpins it. Only one in no thread can be, and at most {@link ChatFrame#MAX_PINS} in a conversation. False when
     * nothing changed.
     */
    boolean pin(ChatMessageEntity message, String accountId, boolean pinned, long now)
    {
        if (message.getPin().isPresent() == pinned || message.getThread().isPresent() || pinned && messages.pinned(message.getConversationId()).size() >= ChatFrame.MAX_PINS) {
            return false;
        }
        if (pinned) {
            message.pin(accountId, now);
        }
        else {
            message.unpin();
        }
        return true;
    }

    private record Found(String id, long number, long sentAt) {}

    /**
     * The messages in these conversations that hold each of the query's words, letter case aside. Everyone waits while it looks, so it
     * looks through so much at most: the small conversations whole, and of the others the newest, each its share, so what fills one
     * hides nothing in the rest. ponytail: a full-text index once people miss what's older.
     */
    ChatFrame.Searched search(String accountId, ChatFrame.Search search, Collection<ChatConversationEntity> conversations)
    {
        List<String> words = Splitter.on(ChatFrame.BLANK).omitEmptyStrings().splitToList(search.query().toLowerCase(Locale.ROOT));
        List<Found> found = new ArrayList<>();
        long left = MOST_SEARCHED;
        long characters = MOST_CHARACTERS_SEARCHED;
        int others = conversations.size();
        for (ChatConversationEntity conversation : conversations.stream().sorted(Comparator.comparingLong(ChatConversationEntity::getMessages)).toList()) {
            long share = characters / others;
            int most = (int) (left / others--);
            try (Stream<ChatMessageRepository.Words> newest = messages.words(conversation.getId(), accountId, Limit.of(Math.max(most, 1)))) {
                for (Iterator<ChatMessageRepository.Words> each = newest.iterator(); share > 0 && each.hasNext(); left--) {
                    ChatMessageRepository.Words message = each.next();
                    share -= message.text().length();
                    characters -= message.text().length();
                    String text = message.text().toLowerCase(Locale.ROOT);
                    if (words.stream().allMatch(text::contains)) {
                        found.add(new Found(message.id(), message.number(), message.sentAt()));
                    }
                }
            }
        }
        List<String> ids = found.stream()
                .sorted(Comparator.comparingLong(Found::sentAt).thenComparingLong(Found::number).reversed())
                .skip((long) search.page() * ChatFrame.MAX_HITS)
                .limit(ChatFrame.MAX_HITS)
                .map(Found::id)
                .collect(toImmutableList());
        Map<String, ChatMessageEntity> known = messages.findAllById(ids).stream().collect(toImmutableMap(ChatMessageEntity::getId, identity()));
        List<ChatMessageEntity> page = ids.stream().map(known::get).collect(toImmutableList());
        return new ChatFrame.Searched(search.query(), search.in(), search.page(), Streams.zip(page.stream(), heardBy(accountId, page).stream(), (message, heard) ->
                new ChatFrame.Searched.Hit(UUID.fromString(message.getConversationId()), heard, message.getThread().flatMap(messages::findById).map(ChatMessageEntity::getNumber)))
                .collect(toImmutableList()), found.size() > (search.page() + 1L) * ChatFrame.MAX_HITS);
    }

    /** Messages as one person hears them. */
    private List<ChatFrame.Message> heardBy(String accountId, List<ChatMessageEntity> page)
    {
        return reaching(accountId, reaches.findAllById(page.stream().map(message -> ChatReachEntity.id(message.getId(), accountId)).toList()).stream()
                .map(ChatReachEntity::getMessageId)
                .collect(toImmutableSet()), heard(page));
    }

    /** These messages, of which so many reach this person. Whom else one reaches they aren't told: someone it names who is missing there blocked its sender. */
    private List<ChatFrame.Message> reaching(String accountId, Set<String> messageIds, List<ChatFrame.Message> messages)
    {
        if (messageIds.isEmpty()) {
            return messages;
        }
        List<Long> person = github(accountId).map(GitHubUser::id).map(ImmutableList::of).orElse(ImmutableList.of());
        return messages.stream().map(message -> messageIds.contains(message.id().toString()) ? with(message, message.text(), person) : message).collect(toImmutableList());
    }

    private static ChatFrame.Message with(ChatFrame.Message message, String text, List<Long> reaches)
    {
        return new ChatFrame.Message(message.id(), message.number(), message.change(), message.from(), text, message.offensive(), message.replyTo(), message.thread(),
                message.replies(), reaches, message.posted(), message.event(), message.sentAt(), message.editedAt(), message.deleted(), message.reactions());
    }

    /** Messages in the order given, with who sent each, who reacted how, and what its thread holds. */
    private List<ChatFrame.Message> heard(List<ChatMessageEntity> page)
    {
        if (page.isEmpty()) {
            return ImmutableList.of();
        }
        Map<String, Optional<GitHubUser>> known = new HashMap<>();
        Function<String, Optional<GitHubUser>> github = id -> known.computeIfAbsent(id, this::github);
        List<String> ids = page.stream().map(ChatMessageEntity::getId).collect(toImmutableList());
        Map<String, List<ChatReactionEntity>> reacted = reactions.findByMessageIdInOrderByAt(ids).stream().collect(Collectors.groupingBy(ChatReactionEntity::getMessageId));
        Map<String, List<ChatMessageRepository.Replies>> replied = messages.replies(ids).stream().collect(Collectors.groupingBy(ChatMessageRepository.Replies::thread));
        return page.stream()
                .map(message -> new ChatFrame.Message(
                        UUID.fromString(message.getId()), message.getNumber(), message.getChange(), github.apply(message.getFromId()).orElse(GHOST), message.getText(),
                        OffensiveWords.in(message.getText()), message.getReplyTo(), message.getThread().map(UUID::fromString),
                        replies(replied.getOrDefault(message.getId(), ImmutableList.of()), github),
                        ImmutableList.of(), message.getPosted(), message.getEvent(), message.getSentAt(), message.getEditedAt(), message.isDeleted(),
                        reactions(reacted.getOrDefault(message.getId(), ImmutableList.of()), github)))
                .collect(toImmutableList());
    }

    /** A person's one reaction to a message: set, replaced, or taken back. False when it stood so already. */
    boolean react(String accountId, ChatMessageEntity message, React react, long now)
    {
        String id = ChatReactionEntity.id(message.getId(), accountId);
        if (react.on() == reactions.findById(id).filter(kept -> kept.getEmoji().equals(react.emoji())).isPresent()) {
            return false;
        }
        if (react.on()) {
            reactions.save(new ChatReactionEntity(message.getId(), accountId, react.emoji(), now));
        }
        else {
            reactions.deleteById(id);
        }
        return true;
    }

    /** Takes back a message, with its reactions and whom it reached. */
    void delete(ChatMessageEntity message)
    {
        message.delete();
        reactions.deleteByMessageId(message.getId());
        reaches.deleteByMessageId(message.getId());
    }

    private static Optional<ChatFrame.Message.Replies> replies(List<ChatMessageRepository.Replies> byPerson, Function<String, Optional<GitHubUser>> github)
    {
        if (byPerson.isEmpty()) {
            return Optional.empty();
        }
        List<ChatMessageRepository.Replies> latest = byPerson.stream().sorted(Comparator.comparingLong(ChatMessageRepository.Replies::lastNumber).reversed()).toList();
        return Optional.of(new ChatFrame.Message.Replies(
                (int) latest.stream().mapToLong(ChatMessageRepository.Replies::messages).sum(), latest.getFirst().lastNumber(), latest.getFirst().lastAt(),
                latest.stream().limit(SHOWN_IN_THREAD).flatMap(person -> github.apply(person.fromId()).stream()).collect(toImmutableList())));
    }

    /** Reactions by emoji, in the order each was first chosen. */
    private static List<ChatFrame.Message.Reaction> reactions(List<ChatReactionEntity> reacted, Function<String, Optional<GitHubUser>> github)
    {
        Map<String, ImmutableList<GitHubUser>> byEmoji = reacted.stream().collect(Collectors.groupingBy(ChatReactionEntity::getEmoji, LinkedHashMap::new,
                Collectors.flatMapping(reaction -> github.apply(reaction.getAccountId()).stream(), toImmutableList())));
        return byEmoji.entrySet().stream()
                .filter(people -> !people.getValue().isEmpty())
                .map(people -> new ChatFrame.Message.Reaction(people.getKey(), people.getValue()))
                .collect(toImmutableList());
    }
}
