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

import com.google.common.base.CharMatcher;
import com.google.common.base.Splitter;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.Streams;
import com.google.common.escape.Escaper;
import com.google.common.escape.Escapers;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.React;
import io.github.shiftinglabs.shifting.remote.protocol.GitHubUser;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatConversationEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatFriendEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatMessageEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatPersonEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatReachEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatReactionEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatFriendRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatMessageRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatReachRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatReactionRepository;
import io.github.shiftinglabs.shifting.remote.server.entity.AccountEntity;
import io.github.shiftinglabs.shifting.remote.server.repository.AccountRepository;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/** Messages as devices hear them, of direct conversations and of groups' topics alike. */
@Component
class ChatMessages
{
    /** Whom GitHub shows in place of someone who's gone; a group keeps the place of their messages. */
    static final GitHubUser GHOST = new GitHubUser(10137, "ghost");
    /** A thread's summary shows at most this many of the people in it. */
    private static final int SHOWN_IN_THREAD = 3;
    /** Words typed are looked for as they are, not as SQL's own marks. */
    private static final Escaper LIKE = Escapers.builder().addEscape('!', "!!").addEscape('%', "!%").addEscape('_', "!_").build();

    private final AccountRepository accounts;
    private final ChatFriendRepository friends;
    private final ChatMessageRepository messages;
    private final ChatReactionRepository reactions;
    private final ChatReachRepository reaches;

    ChatMessages(AccountRepository accounts, ChatFriendRepository friends, ChatMessageRepository messages, ChatReactionRepository reactions, ChatReachRepository reaches)
    {
        this.accounts = requireNonNull(accounts, "accounts is null");
        this.friends = requireNonNull(friends, "friends is null");
        this.messages = requireNonNull(messages, "messages is null");
        this.reactions = requireNonNull(reactions, "reactions is null");
        this.reaches = requireNonNull(reaches, "reaches is null");
    }

    Optional<GitHubUser> github(String accountId)
    {
        return accounts.findById(accountId).flatMap(AccountEntity::getGitHub);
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
        return missed.isEmpty() ? Optional.empty()
                : Optional.of(page(conversationId, missed.stream().sorted(Comparator.comparingLong(ChatMessageEntity::getNumber)).collect(toImmutableList()), gap));
    }

    ChatFrame.Messages page(String conversationId, List<ChatMessageEntity> page, boolean gap)
    {
        return new ChatFrame.Messages(UUID.fromString(conversationId), Optional.empty(), heard(page), gap, Optional.empty());
    }

    /** The page a device asked for: what comes right before a message, in the conversation or in one of its threads. */
    ChatFrame.Messages older(String conversationId, String accountId, ChatFrame.Older asked)
    {
        Limit limit = Limit.of(ChatFrame.MAX_PAGE);
        List<ChatMessageEntity> page = asked.thread()
                .map(thread -> messages.inThread(conversationId, thread.toString(), asked.before(), limit))
                .orElseGet(() -> messages.before(conversationId, accountId, asked.before(), limit));
        return new ChatFrame.Messages(UUID.fromString(conversationId), asked.thread(), heard(page.reversed()), false, Optional.of(asked.before()));
    }

    /** A conversation's pinned messages, but the ones left out for whoever hears it. */
    ChatFrame.Pins pins(String conversationId, Predicate<ChatMessageEntity> shown)
    {
        List<ChatMessageEntity> pinned = messages.pinned(conversationId).stream().filter(shown).collect(toImmutableList());
        return new ChatFrame.Pins(UUID.fromString(conversationId), Streams.zip(pinned.stream(), heard(pinned).stream(), (message, heard) -> {
            ChatMessageEntity.Pin pin = message.getPin().orElseThrow();
            return new ChatFrame.Pins.Pinned(heard, github(pin.byId()).orElse(GHOST), pin.at());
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

    /**
     * The messages in these conversations that hold each of the query's words. ponytail: reads through all of them, about 0.2 s for half a
     * million, and folds the case of A to Z only; a full-text index once a server outgrows that.
     */
    ChatFrame.Searched search(String accountId, ChatFrame.Search search, Collection<String> conversationIds)
    {
        List<String> words = Splitter.on(CharMatcher.whitespace()).omitEmptyStrings().splitToList(search.query());
        Slice<ChatMessageEntity> found = messages.findBy((message, query, builder) -> builder.and(Stream.concat(
                Stream.of(
                        message.get("conversationId").in(conversationIds),
                        builder.isFalse(message.get("deleted")),
                        builder.isNull(message.get("event")),
                        builder.or(builder.isFalse(message.get("withheld")), builder.equal(message.get("fromId"), accountId))),
                words.stream().map(word -> builder.like(builder.lower(message.get("text")), "%" + LIKE.escape(word.toLowerCase(Locale.ROOT)) + "%", '!')))
                .toArray(jakarta.persistence.criteria.Predicate[]::new)),
                matches -> matches.slice(PageRequest.of(search.page(), ChatFrame.MAX_HITS, Sort.by(Sort.Direction.DESC, "sentAt", "number"))));
        return new ChatFrame.Searched(search.query(), search.in(), search.page(), Streams.zip(found.stream(), heard(found.getContent()).stream(), (message, heard) ->
                new ChatFrame.Searched.Hit(UUID.fromString(message.getConversationId()), heard, message.getThread().flatMap(messages::findById).map(ChatMessageEntity::getNumber)))
                .collect(toImmutableList()), found.hasNext());
    }

    /** Messages in the order given, with who sent each, who reacted how, whom it reaches, and what its thread holds. */
    private List<ChatFrame.Message> heard(List<ChatMessageEntity> page)
    {
        if (page.isEmpty()) {
            return ImmutableList.of();
        }
        Map<String, Optional<GitHubUser>> known = new HashMap<>();
        Function<String, Optional<GitHubUser>> github = id -> known.computeIfAbsent(id, this::github);
        List<String> ids = page.stream().map(ChatMessageEntity::getId).collect(toImmutableList());
        Map<String, List<ChatReactionEntity>> reacted = reactions.findByMessageIdInOrderByAt(ids).stream().collect(Collectors.groupingBy(ChatReactionEntity::getMessageId));
        Map<String, List<ChatReachEntity>> reached = reaches.findByMessageIdIn(ids).stream().collect(Collectors.groupingBy(ChatReachEntity::getMessageId));
        Map<String, List<ChatMessageRepository.Reply>> replied = messages.replies(ids).stream().collect(Collectors.groupingBy(ChatMessageRepository.Reply::getThread));
        return page.stream()
                .map(message -> new ChatFrame.Message(
                        UUID.fromString(message.getId()), message.getNumber(), message.getChange(), github.apply(message.getFromId()).orElse(GHOST), message.getText(),
                        OffensiveWords.in(message.getText()), message.getReplyTo(), message.getThread().map(UUID::fromString),
                        replies(replied.getOrDefault(message.getId(), ImmutableList.of()), github),
                        reached.getOrDefault(message.getId(), ImmutableList.of()).stream()
                                .flatMap(reach -> github.apply(reach.getAccountId()).stream())
                                .map(GitHubUser::id)
                                .collect(toImmutableList()),
                        message.getPosted(), message.getEvent(), message.getSentAt(), message.getEditedAt(), message.isDeleted(),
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

    private static Optional<ChatFrame.Message.Replies> replies(List<ChatMessageRepository.Reply> replies, Function<String, Optional<GitHubUser>> github)
    {
        if (replies.isEmpty()) {
            return Optional.empty();
        }
        ChatMessageRepository.Reply last = replies.getLast();
        return Optional.of(new ChatFrame.Message.Replies(replies.size(), last.getNumber(), last.getSentAt(),
                replies.reversed().stream()
                        .map(ChatMessageRepository.Reply::getFromId)
                        .distinct()
                        .limit(SHOWN_IN_THREAD)
                        .flatMap(id -> github.apply(id).stream())
                        .collect(toImmutableList())));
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
