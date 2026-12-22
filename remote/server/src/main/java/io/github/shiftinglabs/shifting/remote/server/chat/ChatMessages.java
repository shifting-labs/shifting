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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.React;
import io.github.shiftinglabs.shifting.remote.protocol.GitHubUser;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatMessageEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatReachEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatReactionEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatMessageRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatReachRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatReactionRepository;
import io.github.shiftinglabs.shifting.remote.server.entity.AccountEntity;
import io.github.shiftinglabs.shifting.remote.server.repository.AccountRepository;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/** Messages as devices hear them, of direct conversations and of groups' topics alike. */
@Component
class ChatMessages
{
    /** Whom GitHub shows in place of someone who's gone; a group keeps the place of their messages. */
    private static final GitHubUser GHOST = new GitHubUser(10137, "ghost");
    /** A thread's summary shows at most this many of the people in it. */
    private static final int SHOWN_IN_THREAD = 3;

    private final AccountRepository accounts;
    private final ChatMessageRepository messages;
    private final ChatReactionRepository reactions;
    private final ChatReachRepository reaches;

    ChatMessages(AccountRepository accounts, ChatMessageRepository messages, ChatReactionRepository reactions, ChatReachRepository reaches)
    {
        this.accounts = requireNonNull(accounts, "accounts is null");
        this.messages = requireNonNull(messages, "messages is null");
        this.reactions = requireNonNull(reactions, "reactions is null");
        this.reaches = requireNonNull(reaches, "reaches is null");
    }

    Optional<GitHubUser> github(String accountId)
    {
        return accounts.findById(accountId).flatMap(AccountEntity::getGitHub);
    }

    /** What changed in a conversation since the change a device holds, or its newest page when it holds none or too much changed. */
    Optional<ChatFrame.Messages> since(String conversationId, String accountId, Optional<Long> seen)
    {
        List<ChatMessageEntity> changed = seen.map(change -> messages.changedSince(conversationId, accountId, change, Limit.of(ChatFrame.MAX_PAGE + 1))).orElse(ImmutableList.of());
        boolean gap = seen.isEmpty() || changed.size() > ChatFrame.MAX_PAGE;
        List<ChatMessageEntity> missed = gap ? messages.before(conversationId, accountId, Long.MAX_VALUE, Limit.of(ChatFrame.MAX_PAGE)) : changed;
        return missed.isEmpty() ? Optional.empty()
                : Optional.of(page(conversationId, missed.stream().sorted(Comparator.comparingLong(ChatMessageEntity::getNumber)).collect(toImmutableList()), gap));
    }

    ChatFrame.Messages page(String conversationId, List<ChatMessageEntity> page, boolean gap)
    {
        return page(conversationId, Optional.empty(), page, gap, false);
    }

    /** The page before a message that a device asked for, of the conversation or of one of its threads. */
    ChatFrame.Messages older(String conversationId, Optional<UUID> thread, List<ChatMessageEntity> page)
    {
        return page(conversationId, thread, page, false, true);
    }

    /** Messages of one conversation, in the order given, with who sent each, who reacted how, whom it reaches, and what its thread holds. */
    private ChatFrame.Messages page(String conversationId, Optional<UUID> thread, List<ChatMessageEntity> page, boolean gap, boolean older)
    {
        Map<String, Optional<GitHubUser>> known = new HashMap<>();
        Function<String, Optional<GitHubUser>> github = id -> known.computeIfAbsent(id, this::github);
        List<String> ids = page.stream().map(ChatMessageEntity::getId).collect(toImmutableList());
        Map<String, List<ChatReactionEntity>> reacted = reactions.findByMessageIdInOrderByAt(ids).stream().collect(Collectors.groupingBy(ChatReactionEntity::getMessageId));
        Map<String, List<ChatReachEntity>> reached = reaches.findByMessageIdIn(ids).stream().collect(Collectors.groupingBy(ChatReachEntity::getMessageId));
        Map<String, List<ChatMessageRepository.Reply>> replied = messages.replies(ids).stream().collect(Collectors.groupingBy(ChatMessageRepository.Reply::getThread));
        return new ChatFrame.Messages(UUID.fromString(conversationId), thread, page.stream()
                .map(message -> new ChatFrame.Message(
                        UUID.fromString(message.getId()), message.getNumber(), message.getChange(), github.apply(message.getFromId()).orElse(GHOST), message.getText(),
                        message.getReplyTo(), message.getThread().map(UUID::fromString), replies(replied.getOrDefault(message.getId(), ImmutableList.of()), github),
                        reached.getOrDefault(message.getId(), ImmutableList.of()).stream()
                                .flatMap(reach -> github.apply(reach.getAccountId()).stream())
                                .map(GitHubUser::id)
                                .collect(toImmutableList()),
                        message.getPosted(), message.getEvent(), message.getSentAt(), message.getEditedAt(), message.isDeleted(),
                        reactions(reacted.getOrDefault(message.getId(), ImmutableList.of()), github)))
                .collect(toImmutableList()), gap, older);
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
