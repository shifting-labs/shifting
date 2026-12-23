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
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.hash.Hashing;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Conversation.Status;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Message.Event;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Notifications;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Send;
import io.github.shiftinglabs.shifting.remote.protocol.GitHubUser;
import io.github.shiftinglabs.shifting.remote.server.chat.Chats.Alert;
import io.github.shiftinglabs.shifting.remote.server.chat.Chats.Out;
import io.github.shiftinglabs.shifting.remote.server.chat.Chats.Tell;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatBlockEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatConversationEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatFriendEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatGroupEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatGroupMemberEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatMemberEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatMessageEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatPersonEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatReachEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatBlockRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatConversationRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatFriendRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatGroupMemberRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatGroupRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatMemberRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatMessageRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatPersonRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatReachRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatReactionRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.AccountRepository;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;
import static java.util.function.Function.identity;

/**
 * Groups: people an admin added from their friends, or who came by the group's link, and topics everyone in it reads and writes. A
 * topic is a conversation, so it numbers and catches up as one. A thread is the messages under another one; it leaves the topic's
 * unread count alone but for the people it reaches.
 */
@Component
class ChatGroups
{
    static final String GENERAL = "General";
    static final int MOST_TOPICS = 500;
    private static final long DAY = 24 * 3_600_000L;
    /** A username after an @, which no word, address or path runs into. */
    private static final Pattern NAMED = Pattern.compile("(?<![\\p{L}\\p{N}_./-])@([A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?)(?![A-Za-z0-9_/-])");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final AccountRepository accounts;
    private final ChatPersonRepository people;
    private final ChatFriendRepository friends;
    private final ChatBlockRepository blocks;
    private final ChatGroupRepository groups;
    private final ChatGroupMemberRepository groupMembers;
    private final ChatConversationRepository conversations;
    private final ChatMemberRepository members;
    private final ChatMessageRepository messages;
    private final ChatReactionRepository reactions;
    private final ChatReachRepository reaches;
    private final ChatMessages talk;

    ChatGroups(AccountRepository accounts, ChatPersonRepository people, ChatFriendRepository friends, ChatBlockRepository blocks, ChatGroupRepository groups,
            ChatGroupMemberRepository groupMembers, ChatConversationRepository conversations, ChatMemberRepository members, ChatMessageRepository messages,
            ChatReactionRepository reactions, ChatReachRepository reaches, ChatMessages talk)
    {
        this.accounts = requireNonNull(accounts, "accounts is null");
        this.people = requireNonNull(people, "people is null");
        this.friends = requireNonNull(friends, "friends is null");
        this.blocks = requireNonNull(blocks, "blocks is null");
        this.groups = requireNonNull(groups, "groups is null");
        this.groupMembers = requireNonNull(groupMembers, "groupMembers is null");
        this.conversations = requireNonNull(conversations, "conversations is null");
        this.members = requireNonNull(members, "members is null");
        this.messages = requireNonNull(messages, "messages is null");
        this.reactions = requireNonNull(reactions, "reactions is null");
        this.reaches = requireNonNull(reaches, "reaches is null");
        this.talk = requireNonNull(talk, "talk is null");
    }

    /** What a person asks of a group. What they may not do changes nothing. */
    void handle(String accountId, ChatFrame.OfGroups asked, long now, Out out)
    {
        switch (asked) {
            case ChatFrame.NewGroup start -> start(accountId, start, now, out);
            case ChatFrame.NewTopic start -> group(start.group(), accountId).ifPresent(group -> startTopic(accountId, group, start, now, out));
            case ChatFrame.Rename rename -> rename(accountId, rename, now, out);
            case ChatFrame.AddPeople add -> administered(add.group(), accountId).ifPresent(group -> {
                List<String> added = add(accountId, group, add.githubIds(), now);
                if (!added.isEmpty()) {
                    tellGroup(group, now, out);
                    added.forEach(id -> bring(id, group, out));
                    note(group.getGeneralId(), accountId, Event.ADDED, Chats.preview(String.join(", ",
                            added.stream().flatMap(id -> talk.github(id).stream()).map(GitHubUser::login).toList())), now, out);
                }
            });
            case ChatFrame.RemovePerson remove -> group(remove.group(), accountId).ifPresent(group -> accounts.findByGithubId(remove.githubId())
                    .filter(person -> person.getId().equals(accountId) || member(group.getId(), accountId).orElseThrow().isAdmin())
                    .flatMap(person -> member(group.getId(), person.getId()))
                    .ifPresent(person -> remove(accountId, group, person, now, out)));
            case ChatFrame.Admin admin -> administered(admin.group(), accountId).ifPresent(group -> accounts.findByGithubId(admin.githubId())
                    .flatMap(person -> member(group.getId(), person.getId()))
                    // A group always has an admin.
                    .filter(person -> admin.on() || membersOf(group).stream().anyMatch(other -> other.isAdmin() && other != person))
                    .ifPresent(person -> {
                        person.admin(admin.on());
                        tellGroup(group, now, out);
                    }));
            case ChatFrame.Link link -> administered(link.group(), accountId).ifPresent(group -> {
                byte[] random = new byte[16];
                RANDOM.nextBytes(random);
                String code = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
                group.link(hash(code), accountId, now + link.days() * DAY, link.uses());
                out.answers.add(new ChatFrame.Linked(link.group(), code));
                tellGroup(group, now, out);
            });
            case ChatFrame.Unlink unlink -> administered(unlink.group(), accountId).ifPresent(group -> {
                group.unlink();
                tellGroup(group, now, out);
            });
            case ChatFrame.Look look -> out.answers.add(look(accountId, look.code(), now));
            case ChatFrame.Join join -> join(accountId, join.code(), now, out);
        }
    }

    /** Whether a frame is about a topic, or mutes or pins a group, which this then does; one of a topic its person isn't in changes nothing. */
    boolean talk(String accountId, ChatFrame frame, long now, Out out)
    {
        if (frame instanceof ChatFrame.Mute(UUID id, boolean muted)) {
            return keep(accountId, id, member -> member.mute(muted), now, out);
        }
        if (frame instanceof ChatFrame.PinChat(UUID id, boolean pinned)) {
            return keep(accountId, id, member -> member.pin(pinned), now, out);
        }
        Optional<ChatConversationEntity> found = conversationOf(frame).flatMap(conversations::findById).filter(conversation -> conversation.getGroupId().isPresent());
        if (found.isEmpty()) {
            return false;
        }
        ChatConversationEntity topic = found.get();
        Optional<ChatMemberEntity> seat = seat(topic, accountId);
        if (seat.isEmpty()) {
            return true;
        }
        switch (frame) {
            case Send send -> send(accountId, send, topic, now, out);
            case ChatFrame.Edit edit -> message(edit.id()).filter(message -> message.getFromId().equals(accountId)).ifPresent(message -> {
                message.edit(edit.text(), now);
                changed(topic, message, out);
            });
            case ChatFrame.Delete delete -> message(delete.id())
                    .filter(message -> message.getFromId().equals(accountId) || member(topic.getGroupId().orElseThrow(), accountId).orElseThrow().isAdmin())
                    .ifPresent(message -> takeBack(message, out));
            case ChatFrame.React react -> message(react.id()).filter(message -> talk.react(accountId, message, react, now)).ifPresent(message -> changed(topic, message, out));
            case ChatFrame.Pin pin -> message(pin.id()).filter(message -> talk.pin(message, accountId, pin.pinned(), now)).ifPresent(message -> {
                if (pin.pinned()) {
                    note(topic.getId(), accountId, Event.PINNED, "", Optional.of(pin.id()), now, out);
                }
                tellPins(topic, members.findByConversationId(topic.getId()), out);
            });
            case ChatFrame.Posted posted -> message(posted.id())
                    .filter(message -> message.getFromId().equals(accountId) && message.getThread().isPresent())
                    .ifPresent(message -> {
                        message.posted(posted.url());
                        changed(topic, message, out);
                    });
            case ChatFrame.Read read -> {
                seat.get().read(Math.min(read.number(), topic.getMessages()));
                tellViews(topic, ImmutableList.of(seat.get()), out);
            }
            case ChatFrame.Hide ignored -> {
                if (!group(topic).getGeneralId().equals(topic.getId())) {
                    seat.get().list(false);
                    out.tells.addAll(views(topic, ImmutableList.of(seat.get())));
                }
            }
            case ChatFrame.Older older -> out.answers.add(talk.older(topic.getId(), accountId, older));
            default -> throw new IllegalStateException("Not about a topic: " + frame);
        }
        return true;
    }

    /** Takes back a message in a topic, which everyone hears; false when it's in no topic. */
    boolean takeBack(ChatMessageEntity message, Out out)
    {
        Optional<ChatConversationEntity> topic = conversations.findById(message.getConversationId()).filter(conversation -> conversation.getGroupId().isPresent());
        topic.ifPresent(in -> {
            talk.delete(message);
            changed(in, message, out);
        });
        return topic.isPresent();
    }

    /** What a person set of a group for themselves; false when it's no group of theirs. */
    private boolean keep(String accountId, UUID id, Consumer<ChatGroupMemberEntity> set, long now, Out out)
    {
        Optional<ChatGroupEntity> found = group(id, accountId);
        found.ifPresent(group -> {
            set.accept(member(group.getId(), accountId).orElseThrow());
            out.tells.add(new Tell(accountId, view(group, accountId, now)));
            topics(group).forEach(topic -> tellViews(topic, seat(topic, accountId).stream().toList(), out));
        });
        return found.isPresent();
    }

    /** Each group the person is in, with its topics and what changed in each since the change the device holds. ponytail: a few queries a topic. */
    void catchUp(String accountId, Map<String, Long> seen, long now, Out out)
    {
        Map<String, GitHubUser> me = talk.github(accountId).map(github -> ImmutableMap.of(accountId, github)).orElse(ImmutableMap.of());
        for (ChatGroupMemberEntity member : groupMembers.findByAccountIdOrderByJoinedAt(accountId)) {
            ChatGroupEntity group = groups.findById(member.getGroupId()).orElseThrow();
            out.answers.add(view(group, accountId, now));
            for (ChatConversationEntity topic : topics(group)) {
                seat(topic, accountId).filter(ChatMemberEntity::isListed).ifPresent(seat -> {
                    views(topic, ImmutableList.of(seat), me).forEach(view -> out.answers.add(view.frame()));
                    talk.since(topic, accountId, Optional.ofNullable(seen.get(topic.getId()))).ifPresent(out.answers::add);
                    out.answers.add(talk.pins(topic.getId(), any -> true));
                });
            }
        }
    }

    /** Takes a person out of every group, and back what they wrote there; its place stays, so the threads under it do too. */
    void forget(String accountId, long now, Out out)
    {
        for (ChatGroupMemberEntity member : groupMembers.findByAccountIdOrderByJoinedAt(accountId)) {
            leave(groups.findById(member.getGroupId()).orElseThrow(), member, now, out);
        }
        // ponytail: a device that's connected shows what it holds of these until its app starts again. Telling everyone in a group each one is too much.
        for (ChatMessageEntity message : messages.findByFromIdAndDeletedFalse(accountId)) {
            ChatConversationEntity conversation = conversations.findById(message.getConversationId()).orElseThrow();
            if (conversation.getGroupId().isPresent() && message.getEvent().isEmpty()) {
                talk.delete(message);
                message.changed(conversation.nextChange());
                message.getThread().flatMap(messages::findById).ifPresent(first -> first.changed(conversation.nextChange()));
            }
        }
        reactions.deleteByAccountId(accountId);
        reaches.deleteNaming(accountId);
    }

    private void start(String accountId, ChatFrame.NewGroup start, long now, Out out)
    {
        if (groups.existsById(start.id().toString()) || !mayStart(accountId, now)) {
            return;
        }
        ChatConversationEntity general = conversations.save(ChatConversationEntity.topic(UUID.randomUUID(), start.id().toString(), GENERAL, accountId, now));
        ChatGroupEntity group = groups.save(new ChatGroupEntity(start.id(), start.name(), UUID.fromString(general.getId())));
        enter(group, accountId, true, now);
        List<String> added = add(accountId, group, start.githubIds(), now);
        tellGroup(group, now, out);
        bring(accountId, group, out);
        added.forEach(id -> bring(id, group, out));
    }

    private void startTopic(String accountId, ChatGroupEntity group, ChatFrame.NewTopic start, long now, Out out)
    {
        Optional<ChatConversationEntity> known = conversations.findByFoundBy(ChatConversationEntity.topic(group.getId(), start.name()));
        if (known.isPresent()) {
            ChatMemberEntity seat = seat(known.get(), accountId).orElseThrow();
            seat.list(true);
            bring(known.get(), seat, out);
            return;
        }
        if (conversations.existsById(start.id().toString()) || topics(group).size() >= MOST_TOPICS || !mayStart(accountId, now)) {
            return;
        }
        ChatConversationEntity topic = conversations.save(ChatConversationEntity.topic(start.id(), group.getId(), start.name(), accountId, now));
        membersOf(group).forEach(person -> members.save(new ChatMemberEntity(topic.getId(), person.getAccountId(), true, true)));
        tellViews(topic, members.findByConversationId(topic.getId()), out);
    }

    /** Topics count with the direct conversations a person starts a day. */
    private boolean mayStart(String accountId, long now)
    {
        return conversations.countByStartedByAndStartedAtGreaterThan(accountId, now - DAY) < Chats.STARTS_PER_DAY;
    }

    private void rename(String accountId, ChatFrame.Rename rename, long now, Out out)
    {
        administered(rename.id(), accountId).filter(group -> !group.getName().equals(rename.name())).ifPresent(group -> {
            group.rename(rename.name());
            tellGroup(group, now, out);
            note(group.getGeneralId(), accountId, Event.RENAMED, rename.name(), now, out);
        });
        conversations.findById(rename.id().toString())
                .filter(topic -> topic.getGroupId()
                        .flatMap(id -> administered(UUID.fromString(id), accountId))
                        .filter(group -> !group.getGeneralId().equals(topic.getId()))
                        .isPresent())
                .filter(topic -> !topic.getName().equals(rename.name()))
                .filter(topic -> conversations.findByFoundBy(ChatConversationEntity.topic(topic.getGroupId().orElseThrow(), rename.name()))
                        .filter(other -> other != topic)
                        .isEmpty())
                .ifPresent(topic -> {
                    topic.rename(rename.name());
                    tellViews(topic, members.findByConversationId(topic.getId()), out);
                    note(topic.getId(), accountId, Event.RENAMED, rename.name(), now, out);
                });
    }

    /** Puts an admin's friends in the group, as many as fit: nobody else's say puts someone in one. Returns who wasn't in it before. */
    private List<String> add(String accountId, ChatGroupEntity group, List<Long> githubIds, long now)
    {
        ImmutableList.Builder<String> added = ImmutableList.builder();
        long places = ChatFrame.MAX_PEOPLE - groupMembers.countByGroupId(group.getId());
        for (long githubId : ImmutableSet.copyOf(githubIds)) {
            Optional<String> friend = accounts.findByGithubId(githubId).map(person -> person.getId())
                    .filter(id -> friends.existsById(ChatFriendEntity.id(accountId, id)) && !blocks.existsById(ChatBlockEntity.id(id, accountId)))
                    .filter(id -> member(group.getId(), id).isEmpty());
            if (friend.isPresent() && places > 0) {
                enter(group, friend.get(), false, now);
                added.add(friend.get());
                places--;
            }
        }
        return added.build();
    }

    /** In the group and in each topic, whose earlier messages they may read but needn't. */
    private void enter(ChatGroupEntity group, String accountId, boolean admin, long now)
    {
        groupMembers.save(new ChatGroupMemberEntity(group.getId(), accountId, admin, now));
        for (ChatConversationEntity topic : topics(group)) {
            ChatMemberEntity seat = new ChatMemberEntity(topic.getId(), accountId, true, true);
            seat.read(topic.getMessages());
            members.save(seat);
        }
    }

    private void remove(String accountId, ChatGroupEntity group, ChatGroupMemberEntity person, long now, Out out)
    {
        boolean left = person.getAccountId().equals(accountId);
        String login = talk.github(person.getAccountId()).orElseThrow().login();
        if (!left) {
            // So they can't come back by it.
            group.unlink();
        }
        if (leave(group, person, now, out)) {
            note(group.getGeneralId(), accountId, left ? Event.LEFT : Event.REMOVED, left ? "" : login, now, out);
        }
    }

    /** Takes someone out, and their link with them. Whoever came first is the admin of a group left without one; false when nobody is left, and the group is gone. */
    private boolean leave(ChatGroupEntity group, ChatGroupMemberEntity person, long now, Out out)
    {
        List<ChatConversationEntity> topics = topics(group);
        topics.forEach(topic -> seat(topic, person.getAccountId()).ifPresent(members::delete));
        groupMembers.delete(person);
        out.tells.add(new Tell(person.getAccountId(), new ChatFrame.Gone(UUID.fromString(group.getId()))));
        List<ChatGroupMemberEntity> left = membersOf(group);
        if (left.isEmpty()) {
            List<String> ids = topics.stream().map(ChatConversationEntity::getId).collect(toImmutableList());
            groups.delete(group);
            reaches.deleteIn(ids);
            reactions.deleteIn(ids);
            messages.deleteIn(ids);
            conversations.deleteAllByIdInBatch(ids);
            return false;
        }
        if (group.getLinkBy(now).filter(person.getAccountId()::equals).isPresent()) {
            group.unlink();
        }
        if (left.stream().noneMatch(ChatGroupMemberEntity::isAdmin)) {
            left.getFirst().admin(true);
        }
        tellGroup(group, now, out);
        return true;
    }

    private ChatFrame.Looked look(String accountId, String code, long now)
    {
        return new ChatFrame.Looked(code, behind(accountId, code, now).flatMap(group -> talk.github(group.getLinkBy(now).orElseThrow()).map(from -> {
            List<ChatGroupMemberEntity> in = membersOf(group);
            return new ChatFrame.Looked.Invite(UUID.fromString(group.getId()), group.getName(), in.size(),
                    in.stream()
                            .filter(person -> friends.existsById(ChatFriendEntity.id(accountId, person.getAccountId())))
                            .flatMap(person -> talk.github(person.getAccountId()).stream())
                            .collect(toImmutableList()),
                    in.stream().filter(ChatGroupMemberEntity::isAdmin).flatMap(person -> talk.github(person.getAccountId()).stream()).collect(toImmutableList()),
                    from, group.getLinkExpiresAt(), in.stream().anyMatch(person -> person.getAccountId().equals(accountId)));
        })));
    }

    private void join(String accountId, String code, long now, Out out)
    {
        Optional<ChatGroupEntity> found = behind(accountId, code, now);
        if (found.isEmpty() || member(found.get().getId(), accountId).isPresent()) {
            out.answers.add(look(accountId, code, now));
            return;
        }
        ChatGroupEntity group = found.get();
        String from = talk.github(group.getLinkBy(now).orElseThrow()).map(GitHubUser::login).orElse("");
        enter(group, accountId, false, now);
        group.useLink();
        tellGroup(group, now, out);
        bring(accountId, group, out);
        note(group.getGeneralId(), accountId, Event.JOINED, from, now, out);
    }

    /** The group a link works for: not past its end, not made by someone who blocked them, and with a place left unless they're in it. */
    private Optional<ChatGroupEntity> behind(String accountId, String code, long now)
    {
        return groups.findByLinkHash(hash(code))
                .filter(group -> group.getLinkBy(now).filter(by -> !blocks.existsById(ChatBlockEntity.id(by, accountId))).isPresent())
                .filter(group -> groupMembers.countByGroupId(group.getId()) < ChatFrame.MAX_PEOPLE || member(group.getId(), accountId).isPresent());
    }

    /**
     * A message in a topic, or in the thread under one of its messages. It reaches whoever it names or answers and everyone who wrote in
     * its thread, but not someone who blocked its sender; it comes back to every list that hid the topic.
     */
    private void send(String accountId, Send send, ChatConversationEntity topic, long now, Out out)
    {
        Optional<ChatMessageEntity> first = send.thread().flatMap(id -> messages.findById(id.toString()))
                .filter(message -> message.getConversationId().equals(topic.getId()) && message.getEvent().isEmpty())
                .map(message -> message.getThread().flatMap(messages::findById).orElse(message));
        if (first.isEmpty() && send.thread().isPresent()) {
            // Its thread isn't here, and its words weren't meant for the whole topic.
            return;
        }
        Optional<ChatMessageEntity> answered = send.replyTo().flatMap(id -> messages.findById(id.toString()))
                .filter(message -> message.getConversationId().equals(topic.getId()));
        ChatMessageEntity message = new ChatMessageEntity(send.id(), topic.getId(), topic.nextNumber(), topic.nextChange(), accountId, send.text(),
                answered.map(known -> UUID.fromString(known.getId())), now, false);
        first.ifPresent(under -> {
            message.inThread(under.getId());
            under.changed(topic.nextChange());
        });
        ChatMessageEntity kept = messages.save(message);
        List<ChatMemberEntity> seats = members.findByConversationId(topic.getId());
        List<ChatMemberEntity> back = seats.stream().filter(seat -> !seat.isListed()).collect(toImmutableList());
        seats.forEach(seat -> seat.list(true));

        Map<String, GitHubUser> logins = githubs(seats);
        Set<String> named = NAMED.matcher(send.text()).results().map(match -> match.group(1).toLowerCase(Locale.ROOT)).collect(toImmutableSet());
        Set<String> reached = new LinkedHashSet<>();
        logins.forEach((id, github) -> {
            if (named.contains(github.login().toLowerCase(Locale.ROOT))) {
                reached.add(id);
            }
        });
        answered.map(ChatMessageEntity::getFromId).ifPresent(reached::add);
        first.ifPresent(under -> {
            reached.add(under.getFromId());
            messages.replies(ImmutableList.of(under.getId())).forEach(reply -> reached.add(reply.getFromId()));
        });
        reached.remove(accountId);
        reached.removeIf(id -> !logins.containsKey(id) || blocks.existsById(ChatBlockEntity.id(id, accountId)));
        reached.forEach(id -> reaches.save(new ChatReachEntity(kept.getId(), id)));

        tellViews(topic, seats, out);
        tell(topic, seats, Stream.concat(first.stream(), Stream.of(kept)).toList(), out);
        tellPins(topic, back, out);
        alert(accountId, kept, topic, logins.keySet(), reached, out);
    }

    /**
     * The phones of whoever it reaches hear it, and of whoever hears every message of the groups they didn't mute, unless it's in a thread or
     * they blocked its sender.
     */
    private void alert(String accountId, ChatMessageEntity message, ChatConversationEntity topic, Set<String> inGroup, Set<String> reached, Out out)
    {
        ChatGroupEntity group = group(topic);
        String from = talk.github(accountId).orElseThrow().login();
        Set<String> muted = membersOf(group).stream().filter(ChatGroupMemberEntity::isMuted).map(ChatGroupMemberEntity::getAccountId)
                .collect(toImmutableSet());
        Map<String, ChatPersonEntity> settings = people.findAllById(inGroup).stream().collect(toImmutableMap(ChatPersonEntity::getAccountId, identity()));
        for (String id : inGroup) {
            ChatPersonEntity them = settings.getOrDefault(id, new ChatPersonEntity(id));
            Notifications wants = them.notifications();
            if (!id.equals(accountId) && (reached.contains(id) ? wants.mentions() : wants.groups() && !muted.contains(id) && message.getThread().isEmpty() &&
                    !blocks.existsById(ChatBlockEntity.id(id, accountId)))) {
                out.alerts.add(new Alert(id, UUID.fromString(topic.getId()), UUID.fromString(message.getId()), from, Optional.of(group.getName()),
                        talk.pushed(them, accountId, message.getText())));
            }
        }
    }

    /** A line about the group in one of its topics, which counts as unread for nobody. */
    private void note(String topicId, String accountId, Event event, String text, long now, Out out)
    {
        note(topicId, accountId, event, text, Optional.empty(), now, out);
    }

    private void note(String topicId, String accountId, Event event, String text, Optional<UUID> about, long now, Out out)
    {
        ChatConversationEntity topic = conversations.findById(topicId).orElseThrow();
        ChatMessageEntity line = messages.save(ChatMessageEntity.event(topicId, topic.nextNumber(), topic.nextChange(), accountId, event, text, about, now, false));
        tell(topic, members.findByConversationId(topicId), ImmutableList.of(line), out);
    }

    /** Everyone hears a message as it stands now, and the one whose thread it's in, whose summary may have changed. */
    private void changed(ChatConversationEntity topic, ChatMessageEntity message, Out out)
    {
        message.changed(topic.nextChange());
        Optional<ChatMessageEntity> first = message.isDeleted() ? message.getThread().flatMap(messages::findById) : Optional.empty();
        first.ifPresent(under -> under.changed(topic.nextChange()));
        tell(topic, members.findByConversationId(topic.getId()), Stream.concat(first.stream(), Stream.of(message)).toList(), out);
    }

    private void tell(ChatConversationEntity topic, Collection<ChatMemberEntity> seats, List<ChatMessageEntity> changed, Out out)
    {
        ChatFrame.Messages page = talk.page(topic.getId(), changed, false);
        seats.stream().filter(ChatMemberEntity::isListed).forEach(seat -> out.tells.add(new Tell(seat.getAccountId(), page)));
    }

    private void tellPins(ChatConversationEntity topic, Collection<ChatMemberEntity> seats, Out out)
    {
        List<ChatMemberEntity> listed = seats.stream().filter(ChatMemberEntity::isListed).collect(toImmutableList());
        if (!listed.isEmpty()) {
            ChatFrame.Pins pins = talk.pins(topic.getId(), any -> true);
            listed.forEach(seat -> out.tells.add(new Tell(seat.getAccountId(), pins)));
        }
    }

    /** Someone new to a group hears each of its topics, with its newest messages. */
    private void bring(String accountId, ChatGroupEntity group, Out out)
    {
        topics(group).forEach(topic -> bring(topic, seat(topic, accountId).orElseThrow(), out));
    }

    private void bring(ChatConversationEntity topic, ChatMemberEntity seat, Out out)
    {
        tellViews(topic, ImmutableList.of(seat), out);
        talk.since(topic, seat.getAccountId(), Optional.empty()).ifPresent(page -> out.tells.add(new Tell(seat.getAccountId(), page)));
        tellPins(topic, ImmutableList.of(seat), out);
    }

    private void tellGroup(ChatGroupEntity group, long now, Out out)
    {
        membersOf(group).forEach(person -> out.tells.add(new Tell(person.getAccountId(), view(group, person.getAccountId(), now))));
    }

    private ChatFrame.Group view(ChatGroupEntity group, String accountId, long now)
    {
        List<ChatGroupMemberEntity> in = membersOf(group);
        ChatGroupMemberEntity me = in.stream().filter(person -> person.getAccountId().equals(accountId)).findFirst().orElseThrow();
        return new ChatFrame.Group(UUID.fromString(group.getId()), group.getName(), UUID.fromString(group.getGeneralId()),
                in.stream()
                        .flatMap(person -> talk.github(person.getAccountId()).stream().map(github -> new ChatFrame.Group.Member(github, person.isAdmin())))
                        .collect(toImmutableList()),
                me.isMuted(),
                me.isPinned(),
                group.getLinkBy(now).filter(by -> me.isAdmin()).flatMap(talk::github).map(from -> new ChatFrame.Group.Link(from, group.getLinkExpiresAt(), group.getLinkUses())));
    }

    private void tellViews(ChatConversationEntity topic, Collection<ChatMemberEntity> seats, Out out)
    {
        out.tells.addAll(views(topic, seats.stream().filter(ChatMemberEntity::isListed).collect(toImmutableList())));
    }

    /** A topic as it stands for each of these people. */
    private List<Tell> views(ChatConversationEntity topic, List<ChatMemberEntity> seats)
    {
        return views(topic, seats, githubs(seats));
    }

    private List<Tell> views(ChatConversationEntity topic, List<ChatMemberEntity> seats, Map<String, GitHubUser> github)
    {
        String id = topic.getId();
        String groupId = topic.getGroupId().orElseThrow();
        Set<String> behind = seats.stream().filter(seat -> seat.getRead() < topic.getMessages()).map(ChatMemberEntity::getAccountId).collect(toImmutableSet());
        Map<String, Integer> unread = counts(behind, () -> messages.unread(id, behind));
        Map<String, Integer> reachedInThreads = counts(behind, () -> messages.reached(id, behind, true));
        Map<String, Integer> reached = counts(behind, () -> messages.reached(id, behind, false));
        Optional<ChatFrame.Conversation.Topic> about = Optional.of(new ChatFrame.Conversation.Topic(UUID.fromString(groupId), topic.getName(), topic.getMessages()));
        return seats.stream().filter(seat -> github.containsKey(seat.getAccountId())).map(seat -> {
            String accountId = seat.getAccountId();
            ChatGroupMemberEntity member = member(groupId, accountId).orElseThrow();
            return new Tell(accountId, new ChatFrame.Conversation(UUID.fromString(id), seat.isListed() ? Status.OPEN : Status.HIDDEN,
                    ImmutableList.of(new ChatFrame.Conversation.Member(github.get(accountId), Optional.of(seat.getRead()))), about,
                    unread.getOrDefault(accountId, 0) + reachedInThreads.getOrDefault(accountId, 0), reached.getOrDefault(accountId, 0),
                    member.isMuted(), member.isPinned()));
        }).collect(toImmutableList());
    }

    private static Map<String, Integer> counts(Set<String> behind, Supplier<List<ChatMessageRepository.Unread>> counted)
    {
        return behind.isEmpty() ? ImmutableMap.of() : counted.get().stream().collect(toImmutableMap(ChatMessageRepository.Unread::getAccountId, each -> (int) each.getMessages()));
    }

    /** The people of these seats, by account. */
    private Map<String, GitHubUser> githubs(Collection<ChatMemberEntity> seats)
    {
        return accounts.findAllById(seats.stream().map(ChatMemberEntity::getAccountId).toList()).stream()
                .filter(account -> account.getGitHub().isPresent())
                .collect(toImmutableMap(account -> account.getId(), account -> account.getGitHub().orElseThrow()));
    }

    /** The conversation a frame is about, or that of the message it's about. */
    private Optional<String> conversationOf(ChatFrame frame)
    {
        Function<UUID, Optional<String>> ofMessage = id -> messages.findById(id.toString()).map(ChatMessageEntity::getConversationId);
        return switch (frame) {
            case Send send -> send.conversation().map(UUID::toString);
            case ChatFrame.Edit edit -> ofMessage.apply(edit.id());
            case ChatFrame.Delete delete -> ofMessage.apply(delete.id());
            case ChatFrame.React react -> ofMessage.apply(react.id());
            case ChatFrame.Pin pin -> ofMessage.apply(pin.id());
            case ChatFrame.Posted posted -> ofMessage.apply(posted.id());
            case ChatFrame.Read read -> Optional.of(read.conversation().toString());
            case ChatFrame.Hide hide -> Optional.of(hide.conversation().toString());
            case ChatFrame.Older older -> Optional.of(older.conversation().toString());
            default -> Optional.empty();
        };
    }

    /** Someone's words, which can still change. */
    private Optional<ChatMessageEntity> message(UUID id)
    {
        return messages.findById(id.toString()).filter(message -> !message.isDeleted() && message.getEvent().isEmpty());
    }

    private List<ChatConversationEntity> topics(ChatGroupEntity group)
    {
        return conversations.findByGroupIdOrderByStartedAtAscIdAsc(group.getId());
    }

    private List<ChatGroupMemberEntity> membersOf(ChatGroupEntity group)
    {
        return groupMembers.findByGroupIdOrderByJoinedAtAscAdminDescIdAsc(group.getId());
    }

    private Optional<ChatMemberEntity> seat(ChatConversationEntity topic, String accountId)
    {
        return members.findById(ChatMemberEntity.id(topic.getId(), accountId));
    }

    private Optional<ChatGroupMemberEntity> member(String groupId, String accountId)
    {
        return groupMembers.findById(ChatGroupMemberEntity.id(groupId, accountId));
    }

    private ChatGroupEntity group(ChatConversationEntity topic)
    {
        return groups.findById(topic.getGroupId().orElseThrow()).orElseThrow();
    }

    /** A group this person is in. */
    private Optional<ChatGroupEntity> group(UUID id, String accountId)
    {
        return groups.findById(id.toString()).filter(group -> member(group.getId(), accountId).isPresent());
    }

    /** A group this person is an admin of. */
    private Optional<ChatGroupEntity> administered(UUID id, String accountId)
    {
        return group(id, accountId).filter(group -> member(group.getId(), accountId).orElseThrow().isAdmin());
    }

    private static String hash(String code)
    {
        return Hashing.sha256().hashString(code, StandardCharsets.UTF_8).toString();
    }
}
