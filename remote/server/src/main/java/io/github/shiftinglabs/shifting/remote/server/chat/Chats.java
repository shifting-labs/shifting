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
import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.ListMultimap;
import com.google.common.collect.Lists;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Accept;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Answer;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Ask;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Block;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Cancel;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.CatchUp;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Conversation.Status;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Delete;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.DropFile;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Edit;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Find;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Found;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.FromServer;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Hide;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Judge;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.ListFiles;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Message.Event;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Mute;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.OfGroups;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Older;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Pass;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Person;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Pin;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.PinChat;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Posted;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Privacy;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.React;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Read;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Report;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Repositories;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Request;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Search;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Send;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Settings;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Share;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Unblock;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Unfriend;
import io.github.shiftinglabs.shifting.remote.protocol.GitHubUser;
import io.github.shiftinglabs.shifting.remote.server.RemoteServerProperties;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatBlockEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatConversationEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatFileEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatFriendEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatGroupMemberEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatMemberEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatMessageEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatPersonEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatRequestEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatBlockRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatConversationRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatFriendRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatGroupMemberRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatMemberRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatMessageRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatPersonRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatReactionRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatRequestRepository;
import io.github.shiftinglabs.shifting.remote.server.entity.AccountEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.InviteCodeEntity;
import io.github.shiftinglabs.shifting.remote.server.repository.AccountRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.InviteCodeRepository;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableListMultimap.toImmutableListMultimap;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatRequestEntity.State.ACCEPTED;
import static io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatRequestEntity.State.CANCELLED;
import static io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatRequestEntity.State.DECLINED;
import static io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatRequestEntity.State.DROPPED;
import static io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatRequestEntity.State.WAITING;
import static java.util.Objects.requireNonNull;
import static java.util.function.Function.identity;

/**
 * Chat between the people on this server, by the GitHub users their admins named: friend requests, friends, blocks, each person's
 * settings, their direct conversations, their {@link ChatGroups groups}, and what they {@link ChatReports report}. The server reads and keeps
 * all of it, unlike envelopes, but for each person's {@link ChatMemos memo}, which it only keeps. Someone without a GitHub user here has no
 * chat.
 *
 * <p>A first message to someone who isn't a friend opens a request: it waits under their Requests, and its sender can't write more
 * until they accept or write back. To someone who takes messages from friends only it goes as a friend request with its words, and it's
 * theirs to see once they accept. One a block keeps from them they never see, and its sender sees it sent, so nobody is told no. Whoever
 * comes with someone's invite code is their friend from the start.
 */
@Service
public class Chats
{
    /** A request waits this long for its answer, and its sender may ask again once it's this old. */
    public static final long REQUEST_LIFETIME = 7 * 24 * 3_600_000L;
    static final int ASKS_PER_DAY = 30;
    /** How often in that time someone may ask the same person, though they took each request back. */
    public static final int ASKS_PER_PERSON = 3;
    /** Direct conversations a person may start a day. */
    static final int STARTS_PER_DAY = 30;
    /** Messages in one conversation that only their sender sees; more of them are dropped. */
    public static final int MOST_WITHHELD = 100;
    /** Unread messages are counted no further than this: the apps show 99+. */
    static final int MOST_COUNTED = 200;
    /** A push shows at most this many characters of a message, as does what's pinned. */
    static final int PUSHED_TEXT = 500;
    /** What a push says of someone who came with an invite code. It's nobody's words, so it's there for those who hide a message's text too. */
    static final String JOINED = "Joined with your code";
    private static final long DAY = 24 * 3_600_000L;
    /** What its sender sees as waiting: anything but accepted or cancelled. */
    private static final Set<ChatRequestEntity.State> PENDING = ImmutableSet.of(WAITING, DECLINED, DROPPED);

    private final AccountRepository accounts;
    private final InviteCodeRepository inviteCodes;
    private final ChatPersonRepository people;
    private final ChatFriendRepository friends;
    private final ChatRequestRepository requests;
    private final ChatBlockRepository blocks;
    private final ChatConversationRepository conversations;
    private final ChatGroupMemberRepository groupMembers;
    private final ChatMemberRepository members;
    private final ChatMessageRepository messages;
    private final ChatReactionRepository reactions;
    private final ChatMessages talk;
    private final ChatGroups groups;
    private final ChatMemos memos;
    private final ChatReports reports;
    private final ChatFiles files;
    private final RemoteServerProperties properties;
    private final Clock clock;

    public Chats(AccountRepository accounts, InviteCodeRepository inviteCodes, ChatPersonRepository people, ChatFriendRepository friends, ChatRequestRepository requests,
            ChatBlockRepository blocks, ChatConversationRepository conversations, ChatGroupMemberRepository groupMembers, ChatMemberRepository members,
            ChatMessageRepository messages, ChatReactionRepository reactions, ChatMessages talk, ChatGroups groups, ChatMemos memos, ChatReports reports,
            ChatFiles files, RemoteServerProperties properties, Clock clock)
    {
        this.accounts = requireNonNull(accounts, "accounts is null");
        this.inviteCodes = requireNonNull(inviteCodes, "inviteCodes is null");
        this.people = requireNonNull(people, "people is null");
        this.friends = requireNonNull(friends, "friends is null");
        this.requests = requireNonNull(requests, "requests is null");
        this.blocks = requireNonNull(blocks, "blocks is null");
        this.conversations = requireNonNull(conversations, "conversations is null");
        this.groupMembers = requireNonNull(groupMembers, "groupMembers is null");
        this.members = requireNonNull(members, "members is null");
        this.messages = requireNonNull(messages, "messages is null");
        this.reactions = requireNonNull(reactions, "reactions is null");
        this.talk = requireNonNull(talk, "talk is null");
        this.groups = requireNonNull(groups, "groups is null");
        this.memos = requireNonNull(memos, "memos is null");
        this.reports = requireNonNull(reports, "reports is null");
        this.files = requireNonNull(files, "files is null");
        this.properties = requireNonNull(properties, "properties is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /**
     * What one chat frame leads to: answers for the device that sent it, frames for every chat device of some people, what some
     * people's devices then {@link #catchUp catch up} on, pushes for their phones, the people whose {@link ChatFrame.State} may
     * have changed, and how many people its message reached.
     */
    public record Handled(List<ChatFrame> answers, List<Tell> tells, ListMultimap<String, UUID> brings, List<Alert> alerts, Set<String> changed, int reached)
    {
        public Handled
        {
            answers = ImmutableList.copyOf(answers);
            tells = ImmutableList.copyOf(tells);
            brings = ImmutableListMultimap.copyOf(brings);
            alerts = ImmutableList.copyOf(alerts);
            changed = ImmutableSet.copyOf(changed);
        }

        public static Handled nothing()
        {
            return new Out().handled();
        }
    }

    /** A frame for every chat device of a person, or a page that each of them gets as if it had asked for it, which is read only once its turn comes. */
    public record Tell(String accountId, ChatFrame frame)
    {
        public Tell
        {
            requireNonNull(accountId, "accountId is null");
            requireNonNull(frame, "frame is null");
        }
    }

    /** A new message for a person's phones: who sent it, where, in which group, and its text unless they hide it. */
    public record Alert(String accountId, UUID conversation, UUID message, String from, Optional<String> group, Optional<String> text)
    {
        public Alert
        {
            requireNonNull(accountId, "accountId is null");
            requireNonNull(conversation, "conversation is null");
            requireNonNull(message, "message is null");
            requireNonNull(from, "from is null");
            requireNonNull(group, "group is null");
            requireNonNull(text, "text is null");
        }
    }

    /** One person's side of a direct conversation, and the other's. */
    private record Seat(ChatConversationEntity conversation, ChatMemberEntity mine, ChatMemberEntity theirs)
    {
        Seat flipped()
        {
            return new Seat(conversation, theirs, mine);
        }
    }

    /** What a frame leads to, gathered as it's handled. */
    static final class Out
    {
        final ImmutableList.Builder<ChatFrame> answers = ImmutableList.builder();
        final ImmutableList.Builder<Tell> tells = ImmutableList.builder();
        final ImmutableListMultimap.Builder<String, UUID> brings = ImmutableListMultimap.builder();
        final ImmutableList.Builder<Alert> alerts = ImmutableList.builder();
        final ImmutableSet.Builder<String> changed = ImmutableSet.builder();
        int reached;

        Handled handled()
        {
            return new Handled(answers.build(), tells.build(), brings.build(), alerts.build(), changed.build(), reached);
        }
    }

    /** What a person's chat devices hear; empty for someone without a GitHub user here. */
    @Transactional(readOnly = true)
    public Optional<ChatFrame.State> state(String accountId)
    {
        Optional<AccountEntity> account = chatting(accountId);
        if (account.isEmpty()) {
            return Optional.empty();
        }
        long now = clock.millis();
        ChatPersonEntity me = person(accountId);
        List<String> friendIds = friends.findByAccountIdOrderBySince(accountId).stream().map(ChatFriendEntity::getFriendId).collect(toImmutableList());
        List<Long> blockedPeople = blocks.findByBlockerIdOrderByBlockedAt(accountId).stream().map(ChatBlockEntity::getGithubId).collect(toImmutableList());
        Map<Long, String> here = blockedPeople.isEmpty() ? ImmutableMap.of()
                : accounts.findByGithubIdIn(blockedPeople).stream().collect(toImmutableMap(blocked -> blocked.getGitHub().orElseThrow().id(), AccountEntity::getId));
        List<String> blockedIds = blockedPeople.stream().map(here::get).filter(Objects::nonNull).collect(toImmutableList());
        List<ChatRequestEntity> incoming = incoming(accountId, now).stream().filter(request -> !blockedIds.contains(request.getFromId())).collect(toImmutableList());
        List<ChatRequestEntity> outgoing = outgoing(accountId, now);
        // Read at once, however many they are: every device hears this each time it connects.
        Map<String, Person> known = people(
                Stream.of(friendIds.stream(), blockedIds.stream(), incoming.stream().map(ChatRequestEntity::getFromId), outgoing.stream().map(ChatRequestEntity::getToId))
                        .flatMap(identity())
                        .collect(toImmutableSet()),
                me.repositories());
        List<Request> received = incoming.stream().flatMap(request -> request(request, known.get(request.getFromId()))).limit(ChatFrame.MAX_LISTED).collect(toImmutableList());
        List<Request> sent = outgoing.stream().flatMap(request -> request(request, known.get(request.getToId()))).limit(ChatFrame.MAX_LISTED).collect(toImmutableList());
        return Optional.of(new ChatFrame.State(
                me.privacy(),
                me.notifications(),
                friendIds.stream().map(known::get).filter(Objects::nonNull).limit(ChatFrame.MAX_LISTED).collect(toImmutableList()),
                received,
                sent,
                blockedIds.stream().map(known::get).filter(Objects::nonNull).limit(ChatFrame.MAX_LISTED).collect(toImmutableList()),
                reports.admins().stream().map(admin -> admin.getGitHub().orElseThrow().id()).collect(toImmutableList()),
                Optional.of(properties.contact()).filter(contact -> !contact.isEmpty()),
                reports.reported(accountId),
                account.filter(AccountEntity::isAdmin).map(admin -> reports.reports(accountId, received, sent)),
                files.room(accountId),
                memos.of(accountId),
                properties.keptDays(),
                true));
    }

    /** Whether someone turned chat on here, so others may count on meeting them there. */
    @Transactional(readOnly = true)
    public boolean isOn(AccountEntity account)
    {
        return account.getGitHub().isPresent() && !account.isSuspended() && people.existsById(account.getId());
    }

    /**
     * This person's chat is on, and their memo with it: they're friends from now on with whoever made the invite code they came with, and with
     * whoever came with one of theirs, once both have chat on. Their chat starts with a line that says so, a message like any other to whoever made the
     * code. It happens once, so it doesn't undo what either does later, and not to someone who blocked the other before.
     */
    @Transactional
    public Handled meet(String accountId)
    {
        Out out = new Out();
        chatting(accountId).ifPresent(account -> {
            kept(accountId);
            memos.open(accountId, clock.millis(), out);
            for (InviteCodeEntity code : inviteCodes.notMet(accountId, account.getEmail())) {
                Optional<AccountEntity> maker = code.getMadeBy().flatMap(accounts::findById).filter(this::isOn);
                Optional<AccountEntity> guest = code.getUsedBy().flatMap(accounts::findByEmail).filter(this::isOn);
                if (maker.isPresent() && guest.isPresent()) {
                    code.meet();
                    welcome(guest.get().getId(), maker.get().getId(), clock.millis(), out);
                }
            }
        });
        return out.handled();
    }

    private void welcome(String guestId, String makerId, long now, Out out)
    {
        if (talk.blocked(guestId, makerId) || talk.blocked(makerId, guestId)) {
            return;
        }
        befriend(guestId, makerId, now);
        out.changed.add(guestId);
        out.changed.add(makerId);
        Seat seat = between(guestId, makerId).orElseGet(() -> start(guestId, makerId, now));
        ChatConversationEntity conversation = seat.conversation();
        ChatMessageEntity line = ChatMessageEntity.event(conversation.getId(), conversation.nextNumber(), conversation.nextChange(), guestId, Event.JOINED, login(makerId),
                Optional.empty(), now, false);
        say(seat, line, out);
        ring(seat, line, login(guestId), Optional.of(JOINED), out);
    }

    /** What a device of this person says. Someone without a GitHub user here says nothing. */
    @Transactional
    public Handled handle(String accountId, ChatFrame frame)
    {
        Out out = new Out();
        Optional<ChatMessageEntity> going = frame instanceof Delete delete ? messages.findById(delete.id().toString()).filter(message -> !message.isDeleted()) : Optional.empty();
        handle(accountId, frame, out);
        // Only once it's gone: anyone may ask to delete anything, and each time an admin's devices would hear of every report again.
        going.filter(ChatMessageEntity::isDeleted).ifPresent(message -> reports.deleted(UUID.fromString(message.getId()), out));
        return out.handled();
    }

    private void handle(String accountId, ChatFrame frame, Out out)
    {
        Optional<AccountEntity> account = chatting(accountId);
        if (account.isEmpty()) {
            return;
        }
        long now = clock.millis();
        if (frame instanceof Send send && (resent(accountId, send, out) || !files.here(accountId, send.files())) || memos.talk(accountId, frame, now, out) ||
                groups.talk(accountId, frame, now, out)) {
            return;
        }
        switch (frame) {
            case Repositories repositories -> {
                // ponytail: others see how many they share with this person with the server's next look at everyone, within ten minutes.
                if (kept(accountId).repositories(repositories.repositories())) {
                    out.changed.add(accountId);
                }
            }
            case Settings settings -> {
                // ponytail: others see a read mark appear or go with their conversation's next change.
                kept(accountId).settings(settings.privacy(), settings.notifications());
                out.changed.add(accountId);
            }
            case Find find -> out.answers.add(find(accountId, find.query()));
            case Ask ask -> {
                ask(accountId, ask, now, out);
                out.changed.add(accountId);
            }
            case Answer answer -> {
                requests.findById(answer.request().toString())
                        .filter(request -> request.getToId().equals(accountId) && request.getState() == WAITING && request.getAskedAt() > now - REQUEST_LIFETIME)
                        .filter(request -> !talk.blocked(accountId, request.getFromId()) && !talk.blocked(request.getFromId(), accountId))
                        .ifPresent(request -> {
                            if (answer.choice() == Answer.Choice.ACCEPT) {
                                accept(request, now, out);
                            }
                            else {
                                request.state(DECLINED);
                            }
                        });
                out.changed.add(accountId);
            }
            case Cancel cancel -> {
                requests.findById(cancel.request().toString())
                        .filter(request -> request.getFromId().equals(accountId) && PENDING.contains(request.getState()))
                        .ifPresent(request -> {
                            request.state(CANCELLED);
                            out.changed.add(request.getToId());
                        });
                out.changed.add(accountId);
            }
            case Unfriend unfriend -> other(accountId, unfriend.githubId())
                    .filter(friend -> friends.existsById(ChatFriendEntity.id(accountId, friend.getId()))).ifPresent(friend -> {
                        friends.deleteById(ChatFriendEntity.id(accountId, friend.getId()));
                        friends.deleteById(ChatFriendEntity.id(friend.getId(), accountId));
                        retell(accountId, friend.getId(), out);
                    });
            case Block block -> known(accountId, block.githubId(), now).ifPresent(blocked -> block(accountId, blocked, now, out));
            case Unblock unblock -> blocks.findById(ChatBlockEntity.id(accountId, unblock.githubId())).ifPresent(block -> {
                blocks.delete(block);
                out.changed.add(accountId);
                other(accountId, unblock.githubId()).ifPresent(blocked -> blockChanged(accountId, blocked.getId(), out));
            });
            case Report report -> report(accountId, report, now, out);
            case Judge judge -> reports.judge(account.get(), judge, now, message -> takeBack(message, out), out);
            case ChatFrame.ListSuspensions asked -> account.filter(AccountEntity::isAdmin)
                    .flatMap(admin -> reports.suspensions(accountId, asked.after()))
                    .ifPresent(out.answers::add);
            case Send send -> send(accountId, send, now, out);
            case Edit edit -> own(accountId, edit.id())
                    .filter(message -> message.getWork().isEmpty() && mayTouch(accountId, message))
                    .ifPresent(message -> {
                        change(message, () -> message.edit(edit.text(), now), out);
                        asked(message, out).ifPresent(request -> request.note(note(edit.text())));
                    });
            case Delete delete -> own(accountId, delete.id()).ifPresent(message -> {
                change(message, () -> talk.delete(message, out), out);
                asked(message, out).ifPresent(request -> request.state(CANCELLED));
            });
            case React react -> react(accountId, react, now, out);
            case Read read -> seat(read.conversation().toString(), accountId).ifPresent(seat -> {
                long upTo = Math.min(read.number(), seat.conversation().getMessages());
                if (upTo > seat.mine().getRead()) {
                    seat.mine().read(upTo);
                    tellView(seat, out);
                    // With receipts off, the other doesn't even hear that something was read.
                    if (sharesRead(accountId, seat.theirs().getAccountId())) {
                        tellView(seat.flipped(), out);
                    }
                }
            });
            case Mute mute -> seat(mute.conversation().toString(), accountId).ifPresent(seat -> {
                seat.mine().mute(mute.muted());
                tellView(seat, out);
            });
            case PinChat pin -> seat(pin.conversation().toString(), accountId).ifPresent(seat -> {
                seat.mine().pin(pin.pinned());
                tellView(seat, out);
            });
            case Pin pin -> pin(accountId, pin, now, out);
            case Accept accept -> seat(accept.conversation().toString(), accountId).filter(seat -> status(seat) == Status.REQUEST).ifPresent(seat -> {
                seat.mine().accept();
                tellViews(seat, out);
            });
            case Hide hide -> seat(hide.conversation().toString(), accountId).filter(seat -> seat.mine().isListed()).ifPresent(seat -> {
                seat.mine().list(false);
                // Off its list now, so the side that hid it hears so here.
                out.tells.add(new Tell(accountId, view(seat)));
            });
            case CatchUp ignored -> throw new IllegalArgumentException("Caught up on one conversation at a time");
            case Older older -> seat(older.conversation().toString(), accountId).filter(seat -> status(seat) != Status.HIDDEN)
                    .ifPresent(seat -> out.answers.add(talk.older(seat.conversation().getId(), accountId, older)));
            case Search search -> out.answers.add(talk.search(accountId, search, conversations.findAllById(searchable(accountId, search.in()))));
            case ListFiles list -> out.answers.add(files.list(accountId, list, list.in().isPresent() ? searchable(accountId, list.in()) : ImmutableSet.of()));
            case DropFile drop -> files.own(accountId, drop.id()).ifPresent(file -> drop(file, out));
            case OfGroups asked -> groups.handle(accountId, asked, now, out);
            // Only a group's message has a thread, which talk() took.
            case Posted ignored -> {}
            // These are of the device, not only of its person.
            case Pass ignored -> {}
            case Share ignored -> throw new IllegalArgumentException("Its device says it");
            case FromServer ignored -> throw new IllegalArgumentException("Only the server says this");
        }
    }

    /**
     * How far a person's work is, as this device of theirs says: in a message of its own where a conversation is open to them, which the next
     * of these changes. It's news to nobody but whom it's for, once something came of it. One who blocked its sender never sees it, and
     * its sender sees it as ever.
     */
    @Transactional
    public Handled share(String accountId, UUID deviceId, Share share)
    {
        Out out = new Out();
        long now = clock.millis();
        if (chatting(accountId).isPresent() && !groups.share(accountId, deviceId, share, now, out)) {
            seat(share.conversation().toString(), accountId)
                    .filter(seat -> status(seat) == Status.OPEN && !talk.blocked(accountId, seat.theirs().getAccountId()))
                    .ifPresent(seat -> share(seat, deviceId, share, now, out));
        }
        return out.handled();
    }

    private void share(Seat seat, UUID deviceId, Share share, long now, Out out)
    {
        String accountId = seat.mine().getAccountId();
        boolean blocked = talk.blocked(seat.theirs().getAccountId(), accountId);
        Optional<ChatMessageEntity> known = messages.findById(share.id().toString());
        if (known.isEmpty()) {
            if (talk.mayShow(accountId)) {
                ChatConversationEntity conversation = seat.conversation();
                say(seat, ChatMessageEntity.work(share.id(), conversation.getId(), conversation.nextNumber(), conversation.nextChange(), accountId, share.work(), deviceId, now,
                        blocked), out);
            }
            return;
        }
        known.filter(message -> ChatMessages.changes(message, accountId, share) && (message.isWithheld() || !blocked)).ifPresent(message -> {
            Optional<WorkNews> news = WorkNews.of(login(accountId), message.getWork().orElseThrow(), share.work());
            change(message, () -> message.show(share.work(), deviceId, now), out);
            news.filter(ignored -> !message.isWithheld() && share.work().whom().contains(github(seat.theirs().getAccountId())))
                    .ifPresent(end -> ring(seat, message, end.from(), Optional.of(end.text()), out));
        });
    }

    /** Work that goes on where nobody is to say so any more is shown as waiting for its computer, since that was here last. */
    @Transactional
    public Handled away(Function<UUID, Optional<Long>> goneSince)
    {
        Out out = new Out();
        for (ChatMessageEntity message : messages.findByWorkOnNotNull()) {
            goneSince.apply(message.getWorkOn().orElseThrow()).ifPresent(since -> changeAnywhere(message, () -> message.away(since), out));
        }
        return out.handled();
    }

    /**
     * Takes a person off chat with their account: their settings, friendships, requests, blocks and direct conversations, either way,
     * their place in groups, and what they wrote there. What the others hear of it comes back.
     */
    @Transactional
    public Handled forget(String accountId)
    {
        Out out = new Out();
        long now = clock.millis();
        reports.forget(accountId, out);
        // The group updates below must have neither the filenames nor the text previews of deleted messages.
        files.forget(accountId);
        groups.forget(accountId, now, out);
        // Its topics gone, only their direct conversations are left.
        List<String> conversationIds = members.findByAccountId(accountId).stream().map(ChatMemberEntity::getConversationId).collect(toImmutableList());
        conversationIds.forEach(id -> seat(id, accountId).ifPresent(seat -> out.tells.add(new Tell(seat.theirs().getAccountId(), over(UUID.fromString(id))))));
        friends.findByAccountIdOrderBySince(accountId).forEach(friend -> out.changed.add(friend.getFriendId()));
        incoming(accountId, now).forEach(request -> out.changed.add(request.getFromId()));
        outgoing(accountId, now).forEach(request -> out.changed.add(request.getToId()));
        people.findById(accountId).ifPresent(people::delete);
        friends.deleteNaming(accountId);
        requests.deleteNaming(accountId);
        // Not the others' blocks of them, which hold should they come back.
        blocks.deleteBy(accountId);
        if (!conversationIds.isEmpty()) {
            files.deleteIn(conversationIds);
            reactions.deleteIn(conversationIds);
            messages.deleteIn(conversationIds);
            members.deleteIn(conversationIds);
            conversations.deleteAllByIdInBatch(conversationIds);
        }
        return out.handled();
    }

    /** Takes out expired friend requests, old reports, files no message named, and what was said longer ago than this server keeps chat. */
    @Transactional
    public void tidy()
    {
        long now = clock.millis();
        requests.deleteExpired(now - REQUEST_LIFETIME);
        reports.tidy(now);
        files.tidy(now);
        talk.tidy(now);
    }

    private void block(String accountId, AccountEntity other, long now, Out out)
    {
        if (!talk.blocked(accountId, other.getId())) {
            // Nor does what they named them in before count as unread any more.
            talk.unreach(accountId, other.getId());
            blocks.save(new ChatBlockEntity(accountId, other.getGitHub().orElseThrow().id(), now));
            out.changed.add(accountId);
            blockChanged(accountId, other.getId(), out);
        }
    }

    /** Only the person who changed the block hears the new counts and pins. Their devices dropped a hidden request, including its words. */
    private void blockChanged(String accountId, String otherId, Out out)
    {
        groups.blockChanged(accountId, otherId, out);
        between(accountId, otherId).filter(seat -> seat.mine().isListed()).ifPresent(seat -> {
            ChatFrame.Conversation conversation = view(seat);
            if (conversation.status() == Status.REQUEST) {
                out.brings.put(accountId, conversation.id());
                return;
            }
            out.tells.add(new Tell(accountId, conversation));
            if (conversation.status() != Status.HIDDEN) {
                out.tells.add(new Tell(accountId, pins(seat)));
            }
        });
    }

    /** A report of someone else, or of a message of theirs that this person sees, and with it a block. */
    private void report(String accountId, Report report, long now, Out out)
    {
        Optional<ChatMessageEntity> message = report.message().flatMap(id -> messages.findById(id.toString()))
                .filter(reported -> !reported.isDeleted() && reported.getEvent().isEmpty() && reported.getWork().isEmpty() && !reported.isWithheld() &&
                        !reported.getFromId().equals(accountId))
                .filter(reported -> members.existsById(ChatMemberEntity.id(reported.getConversationId(), accountId)));
        message.flatMap(reported -> accounts.findById(reported.getFromId())).or(() -> report.githubId().flatMap(id -> known(accountId, id, now))).ifPresent(about -> {
            reports.report(accountId, about.getId(), message, report, now, out);
            if (report.block()) {
                block(accountId, about, now, out);
            }
        });
    }

    /**
     * People here whose usernames start with the query: not this person, nobody who turned searches off or blocked them. Those who
     * share the most repositories with them come first. ponytail: looks at the first 50 by username, enough for a team's server.
     */
    private Found find(String accountId, String query)
    {
        Set<String> mine = person(accountId).repositories();
        long me = github(accountId);
        List<AccountEntity> candidates = accounts.findTop50ByGithubLoginStartingWithIgnoreCaseOrderByGithubLogin(query).stream()
                .filter(other -> !other.getId().equals(accountId) && other.getGitHub().isPresent() && !other.isSuspended())
                .collect(toImmutableList());
        Map<String, ChatPersonEntity> settings = people.findAllById(candidates.stream().map(AccountEntity::getId).toList()).stream()
                .collect(toImmutableMap(ChatPersonEntity::getAccountId, identity()));
        Set<String> blocked = blocks.findAllById(candidates.stream()
                        .flatMap(other -> Stream.of(ChatBlockEntity.id(other.getId(), me), ChatBlockEntity.id(accountId, other.getGitHub().orElseThrow().id())))
                        .toList()).stream()
                .map(ChatBlockEntity::getId)
                .collect(toImmutableSet());
        Set<String> friendly = friends.findAllById(candidates.stream().map(other -> ChatFriendEntity.id(accountId, other.getId())).toList()).stream()
                .map(ChatFriendEntity::getFriendId)
                .collect(toImmutableSet());
        return new Found(query, candidates.stream()
                .filter(other -> !blocked.contains(ChatBlockEntity.id(other.getId(), me)))
                .filter(other -> !settings.containsKey(other.getId()) || settings.get(other.getId()).isFindable())
                .map(other -> {
                    GitHubUser github = other.getGitHub().orElseThrow();
                    Optional<ChatPersonEntity> person = Optional.ofNullable(settings.get(other.getId()));
                    int shared = shared(mine, person);
                    boolean askable = !friendly.contains(other.getId()) && !blocked.contains(ChatBlockEntity.id(accountId, github.id())) &&
                            (shared > 0 || person.map(ChatPersonEntity::privacy).orElse(Privacy.DEFAULT).requests() == Privacy.Who.ANYONE);
                    return new Found.Match(github, shared, askable);
                })
                .sorted(Comparator.comparingInt(Found.Match::shared).reversed().thenComparing(match -> match.github().login().toLowerCase(Locale.ROOT)))
                .limit(ChatFrame.MAX_FOUND)
                .collect(toImmutableList()));
    }

    /**
     * A friend request, unless they're friends already, the sender blocked them, it's the sender's 31st today, or the sender's last
     * to them is younger than a week, or three of those they took back are. Asking someone who asked first accepts theirs. One the
     * other blocked the sender for, or takes only from people sharing a repository, is kept as dropped: its sender sees it waiting,
     * and the other never hears of it.
     */
    private void ask(String accountId, Ask ask, long now, Out out)
    {
        known(accountId, ask.githubId(), now).ifPresent(other -> ask(accountId, other.getId(), ask.note(), now, out));
    }

    private void ask(String accountId, String otherId, Optional<String> note, long now, Out out)
    {
        if (friends.existsById(ChatFriendEntity.id(accountId, otherId)) || talk.blocked(accountId, otherId)) {
            return;
        }
        boolean blocked = talk.blocked(otherId, accountId);
        Optional<ChatRequestEntity> theirs = requests.findByFromIdAndToIdAndStateInAndAskedAtGreaterThan(otherId, accountId, ImmutableSet.of(WAITING), now - REQUEST_LIFETIME)
                .stream().findFirst();
        if (theirs.isPresent() && !blocked) {
            accept(theirs.get(), now, out);
            return;
        }
        if (requests.countByFromIdAndAskedAtGreaterThan(accountId, now - DAY) >= ASKS_PER_DAY ||
                requests.countByFromIdAndToIdAndAskedAtGreaterThan(accountId, otherId, now - REQUEST_LIFETIME) >= ASKS_PER_PERSON ||
                !requests.findByFromIdAndToIdAndStateInAndAskedAtGreaterThan(accountId, otherId, PENDING, now - REQUEST_LIFETIME).isEmpty()) {
            return;
        }
        boolean refused = blocked || person(otherId).privacy().requests() == Privacy.Who.SHARED && shared(person(accountId).repositories(), otherId) == 0;
        requests.save(new ChatRequestEntity(UUID.randomUUID(), accountId, otherId, note, refused ? DROPPED : WAITING, now));
        out.changed.add(otherId);
    }

    private void accept(ChatRequestEntity request, long now, Out out)
    {
        request.state(ACCEPTED);
        befriend(request.getFromId(), request.getToId(), now);
        List<ChatMessageEntity> waited = release(request.getFromId(), request.getToId());
        retell(request.getFromId(), request.getToId(), out);
        for (List<ChatMessageEntity> page : Lists.partition(waited, ChatFrame.MAX_PAGE)) {
            out.tells.addAll(talk.news(page.getFirst().getConversationId(), page, ImmutableList.of(request.getFromId(), request.getToId())));
        }
    }

    /** The friend request a message went as, which says what the message says and goes with it. */
    private Optional<ChatRequestEntity> asked(ChatMessageEntity message, Out out)
    {
        if (!message.isUntilFriends()) {
            return Optional.empty();
        }
        String toId = seat(message.getConversationId(), message.getFromId()).orElseThrow().theirs().getAccountId();
        Optional<ChatRequestEntity> request = requests.findByFromIdAndToIdAndStateInAndAskedAtGreaterThan(message.getFromId(), toId, PENDING, message.getSentAt() - 1).stream()
                .filter(asked -> asked.getAskedAt() == message.getSentAt())
                .findFirst();
        request.ifPresent(ignored -> out.changed.addAll(ImmutableSet.of(message.getFromId(), toId)));
        return request;
    }

    /** What waited until these two are friends, for both to see from now on. */
    private List<ChatMessageEntity> release(String accountId, String otherId)
    {
        return between(accountId, otherId).map(seat -> {
            List<ChatMessageEntity> waited = messages.findByConversationIdAndUntilFriendsTrueAndDeletedFalseOrderByNumber(seat.conversation().getId());
            waited.forEach(message -> {
                message.release();
                message.changed(seat.conversation().nextChange());
            });
            if (!waited.isEmpty()) {
                seat.mine().list(true);
                seat.theirs().list(true);
            }
            return waited;
        }).orElse(ImmutableList.of());
    }

    private void befriend(String accountId, String otherId, long now)
    {
        for (ChatFriendEntity side : ImmutableList.of(new ChatFriendEntity(accountId, otherId, now), new ChatFriendEntity(otherId, accountId, now))) {
            if (!friends.existsById(side.getId())) {
                friends.save(side);
            }
        }
    }

    /**
     * A message to one person. Writing back accepts a request and brings a hidden conversation back. It's withheld when the
     * other blocked the sender, or, before the other accepted, when it isn't the sender's first, has files, or the other's privacy
     * turns it away; then it asks to be friends, and waits for that. The other's phones hear it unless it's withheld, a request, muted, or
     * they turned direct messages off.
     */
    private void send(String accountId, Send send, long now, Out out)
    {
        Optional<Seat> found = send.conversation()
                .map(conversation -> seat(conversation.toString(), accountId))
                .orElseGet(() -> direct(accountId, send.githubId().orElseThrow(), now));
        if (found.isEmpty()) {
            // The other left the server meanwhile, and this device hadn't heard.
            send.conversation().ifPresent(conversation -> out.answers.add(over(conversation)));
            return;
        }
        if (talk.blocked(accountId, found.get().theirs().getAccountId())) {
            return;
        }
        Seat seat = found.get();
        String conversationId = seat.conversation().getId();
        String otherId = seat.theirs().getAccountId();
        boolean open = friends.existsById(ChatFriendEntity.id(accountId, otherId)) || seat.theirs().isAccepted();
        boolean blocked = talk.blocked(otherId, accountId);
        boolean turnedAway = !open && !mayMessage(otherId, accountId);
        boolean withheld = blocked || turnedAway ||
                !open && (!send.files().isEmpty() || messages.existsByConversationIdAndFromIdAndWithheldFalseAndEventNull(conversationId, accountId));
        if (withheld && messages.withheld(conversationId, accountId, Limit.of(MOST_WITHHELD)).size() == MOST_WITHHELD) {
            return;
        }
        Optional<UUID> replyTo = send.replyTo().filter(id -> messages.findById(id.toString())
                .filter(message -> message.getConversationId().equals(conversationId) && (!message.isWithheld() || message.getFromId().equals(accountId)))
                .isPresent());
        ChatMessageEntity message = new ChatMessageEntity(send.id(), conversationId, seat.conversation().nextNumber(), seat.conversation().nextChange(),
                accountId, send.text(), replyTo, now, withheld);
        if (turnedAway && !blocked) {
            message.keepUntilFriends();
        }
        talk.attach(message, send, out);
        say(seat, message, out);
        if (turnedAway) {
            // A block keeps the request away as well, and its sender sees no difference.
            ask(accountId, otherId, note(send.text()), now, out);
            out.changed.add(accountId);
        }
        if (!withheld && open) {
            ring(seat, message, login(accountId), talk.pushed(person(otherId), accountId, send), out);
        }
    }

    /** Something new in a conversation, which is back on the lists of those who see it. */
    private void say(Seat seat, ChatMessageEntity message, Out out)
    {
        seat.mine().accept();
        List<Seat> back = Stream.of(seat, seat.flipped()).filter(side -> !side.mine().isListed()).collect(toImmutableList());
        seat.mine().list(true);
        messages.save(message);
        if (message.isWithheld()) {
            out.tells.add(new Tell(seat.mine().getAccountId(), view(seat)));
        }
        else {
            seat.theirs().list(true);
            tellViews(seat, out);
        }
        tellMessage(seat, message, out);
        back.stream().filter(side -> side.mine().isListed()).forEach(side -> tellPins(side, out));
    }

    /** The other's phones hear of a message too, unless they muted the conversation or turned direct messages off. */
    private void ring(Seat seat, ChatMessageEntity message, String from, Optional<String> text, Out out)
    {
        String accountId = seat.theirs().getAccountId();
        if (seat.theirs().isListed() && !seat.theirs().isMuted() && person(accountId).notifications().direct()) {
            out.alerts.add(new Alert(accountId, UUID.fromString(message.getConversationId()), UUID.fromString(message.getId()), from, Optional.empty(), text));
        }
    }

    /** An existing send stays a duplicate even if its sender has since left the group and may no longer see its replies or reactions. */
    private boolean resent(String accountId, Send send, Out out)
    {
        Optional<ChatMessageEntity> known = messages.findById(send.id().toString());
        known.filter(message -> message.getFromId().equals(accountId))
                .filter(message -> members.existsById(ChatMemberEntity.id(message.getConversationId(), accountId)))
                .ifPresent(message -> out.tells.addAll(talk.news(message.getConversationId(), ImmutableList.of(message), ImmutableList.of(accountId))));
        return known.isPresent();
    }

    /** Two people's direct conversation; the first message from one starts it, at most 30 a day each. */
    private Optional<Seat> direct(String accountId, long githubId, long now)
    {
        Optional<AccountEntity> other = known(accountId, githubId, now);
        if (other.isEmpty()) {
            return Optional.empty();
        }
        String otherId = other.get().getId();
        Optional<Seat> known = between(accountId, otherId);
        if (known.isPresent() || talk.blocked(accountId, otherId) || conversations.countByStartedByAndStartedAtGreaterThan(accountId, now - DAY) >= STARTS_PER_DAY) {
            return known;
        }
        return Optional.of(start(accountId, otherId, now));
    }

    /** One person's side of their direct conversation with another, if they have one. */
    private Optional<Seat> between(String accountId, String otherId)
    {
        return conversations.findByFoundBy(ChatConversationEntity.pair(accountId, otherId)).flatMap(conversation -> seat(conversation.getId(), accountId));
    }

    private Seat start(String accountId, String otherId, long now)
    {
        ChatConversationEntity started = conversations.save(new ChatConversationEntity(UUID.randomUUID(), accountId, otherId, now));
        return new Seat(
                started,
                members.save(new ChatMemberEntity(started.getId(), accountId, true, true)),
                members.save(new ChatMemberEntity(started.getId(), otherId, false, false)));
    }

    /** Whether this person takes a message request from someone who isn't their friend. */
    private boolean mayMessage(String accountId, String fromId)
    {
        Privacy.Who who = person(accountId).privacy().messages();
        return who == Privacy.Who.ANYONE || who == Privacy.Who.SHARED && shared(person(fromId).repositories(), accountId) > 0;
    }

    /** A person's one reaction to a message they see, in a conversation open to them: set, replaced, or taken back. */
    private void react(String accountId, React react, long now, Out out)
    {
        messages.findById(react.id().toString())
                .filter(message -> !message.isDeleted() && message.getEvent().isEmpty() && (!message.isWithheld() || message.getFromId().equals(accountId)))
                .filter(message -> mayTouch(accountId, message))
                .filter(message -> talk.react(accountId, message, react, now))
                .ifPresent(message -> change(message, () -> {}, out));
    }

    /** Pins a message for both, or unpins it, whoever pinned it, unless either blocked the other; a line there says who pinned it. */
    private void pin(String accountId, Pin pin, long now, Out out)
    {
        messages.findById(pin.id().toString())
                .filter(message -> !message.isDeleted() && message.getEvent().isEmpty() && (!message.isWithheld() || message.getFromId().equals(accountId)))
                .filter(message -> mayTouch(accountId, message))
                .ifPresent(message -> seat(message.getConversationId(), accountId)
                        .filter(seat -> status(seat) == Status.OPEN && !talk.blocked(accountId, seat.theirs().getAccountId()))
                        .filter(seat -> talk.pin(message, accountId, pin.pinned(), now))
                        .ifPresent(seat -> {
                            if (pin.pinned()) {
                                ChatConversationEntity conversation = seat.conversation();
                                tellMessage(seat, messages.save(ChatMessageEntity.event(conversation.getId(), conversation.nextNumber(), conversation.nextChange(), accountId,
                                        Event.PINNED, "", Optional.of(pin.id()), now, message.isWithheld())), out);
                            }
                            tellPins(seat, out);
                            tellPins(seat.flipped(), out);
                        }));
    }

    private void tellPins(Seat side, Out out)
    {
        if (status(side) != Status.HIDDEN) {
            out.tells.add(new Tell(side.mine().getAccountId(), pins(side)));
        }
    }

    /** The pinned messages one side sees: not the other's withheld ones, nor what someone they blocked pinned. */
    private ChatFrame.Pins pins(Seat side)
    {
        String accountId = side.mine().getAccountId();
        boolean blocked = talk.blocked(accountId, side.theirs().getAccountId());
        return talk.pins(side.conversation().getId(), message -> (!message.isWithheld() || message.getFromId().equals(accountId)) &&
                (!blocked || message.getPin().orElseThrow().byId().equals(accountId)));
    }

    /** The conversations on a person's list, group topics too, to look through: all of them, one, or a whole group's. */
    private Set<String> searchable(String accountId, Optional<UUID> in)
    {
        List<ChatMemberEntity> candidates = in.map(UUID::toString)
                .map(id -> members.findAllById(Stream.concat(Stream.of(id), conversations.findByGroupIdOrderByStartedAtAscIdAsc(id).stream().map(ChatConversationEntity::getId))
                        .map(conversation -> ChatMemberEntity.id(conversation, accountId)).toList()))
                .orElseGet(() -> members.findByAccountId(accountId));
        return candidates.stream()
                .filter(ChatMemberEntity::isListed)
                // A request from someone they blocked is on their list still, but hidden.
                .filter(member -> member.isAccepted() || seat(member.getConversationId(), accountId).filter(seat -> status(seat) != Status.HIDDEN).isPresent())
                .map(ChatMemberEntity::getConversationId)
                .collect(toImmutableSet());
    }

    /** A message its sender may still change. */
    private Optional<ChatMessageEntity> own(String accountId, UUID id)
    {
        return messages.findById(id.toString()).filter(message -> message.getFromId().equals(accountId) && message.getEvent().isEmpty() && !message.isDeleted());
    }

    /** Takes back a message, wherever it is. */
    private void takeBack(ChatMessageEntity message, Out out)
    {
        changeAnywhere(message, () -> talk.delete(message, out), out);
    }

    /** Takes back a file, and with it a message that has nothing else in it. */
    private void drop(ChatFileEntity file, Out out)
    {
        Optional<ChatMessageEntity> message = file.getMessageId().map(id -> messages.findById(id).orElseThrow());
        // A memo's may say more, which only its person's devices know: they take back one left with nothing.
        if (message.filter(in -> in.getText().isEmpty() && in.getSealed().isEmpty() && files.isOnlyOne(file)).isPresent()) {
            reports.deleted(UUID.fromString(message.get().getId()), out);
            takeBack(message.get(), out);
            return;
        }
        Runnable delete = () -> files.delete(ImmutableList.of(file));
        message.ifPresentOrElse(in -> changeAnywhere(in, delete, out), delete);
        out.changed.add(file.getAccountId());
    }

    /** A person can change or react to their private message, or to one in an open conversation without a block on either side. */
    private boolean mayTouch(String accountId, ChatMessageEntity message)
    {
        return message.isWithheld() || seat(message.getConversationId(), accountId)
                .filter(seat -> status(seat) == Status.OPEN && !talk.blocked(seat.theirs().getAccountId(), accountId) && !talk.blocked(accountId, seat.theirs().getAccountId()))
                .isPresent();
    }

    /** One change to a message, in a memo, a group's topic or a direct conversation. */
    private void changeAnywhere(ChatMessageEntity message, Runnable apply, Out out)
    {
        if (!memos.change(message, apply, out) && !groups.change(message, apply, out)) {
            change(message, apply, out);
        }
    }

    /** One change to a message between two people: it takes the conversation's next change, and whoever sees it hears it as it stands. */
    private void change(ChatMessageEntity message, Runnable apply, Out out)
    {
        Seat fromSender = seat(message.getConversationId(), message.getFromId()).orElseThrow();
        boolean counted = message.getWork().isEmpty() && message.getNumber() > fromSender.theirs().getRead();
        apply.run();
        message.changed(fromSender.conversation().nextChange());
        boolean both = tellMessage(fromSender, message, out);
        if (both && counted && message.isDeleted()) {
            tellView(fromSender.flipped(), out);
        }
    }

    /** Its sender hears a message, and the other too unless it's withheld or the conversation is off their list. Returns whether both heard. */
    private boolean tellMessage(Seat fromSender, ChatMessageEntity message, Out out)
    {
        boolean both = !message.isWithheld() && status(fromSender.flipped()) != Status.HIDDEN;
        out.tells.addAll(talk.news(message.getConversationId(), ImmutableList.of(message),
                both ? ImmutableList.of(message.getFromId(), fromSender.theirs().getAccountId()) : ImmutableList.of(message.getFromId())));
        return both;
    }

    /** Both sides hear how the conversation stands for them. */
    private void tellViews(Seat seat, Out out)
    {
        tellView(seat, out);
        tellView(seat.flipped(), out);
    }

    /** One side hears it, with the conversation on its list. */
    private void tellView(Seat side, Out out)
    {
        if (side.mine().isListed()) {
            out.tells.add(new Tell(side.mine().getAccountId(), view(side)));
        }
    }

    /** Once two people become friends, or are friends no more, each hears so, and how their direct conversation stands, if they have one. */
    private void retell(String accountId, String otherId, Out out)
    {
        tellOne(accountId, otherId, out);
        tellOne(otherId, accountId, out);
    }

    /** One of two people hears that what they are to the other changed. */
    private void tellOne(String accountId, String otherId, Out out)
    {
        out.changed.add(accountId);
        between(accountId, otherId).ifPresent(seat -> tellView(seat, out));
    }

    /**
     * What a person's device catches up on: each direct conversation on their list, then each of their groups, followed by its topics
     * on the list. Empty for someone without a GitHub user here.
     */
    @Transactional(readOnly = true)
    public Optional<List<UUID>> toCatchUp(String accountId)
    {
        return chatting(accountId).map(ignored -> {
            ListMultimap<Optional<String>, String> byGroup = members.listed(accountId).stream()
                    .collect(toImmutableListMultimap(ChatConversationEntity::getGroupId, ChatConversationEntity::getId));
            return Stream.concat(
                            byGroup.get(Optional.empty()).stream(),
                            groupMembers.findByAccountIdOrderByJoinedAt(accountId).stream().map(ChatGroupMemberEntity::getGroupId)
                                    .flatMap(group -> Stream.concat(Stream.of(group), byGroup.get(Optional.of(group)).stream())))
                    .map(UUID::fromString)
                    .collect(toImmutableList());
        });
    }

    /**
     * One of these as it stands, with what changed since the change the device holds, or the newest page of one it doesn't hold or
     * that changed too much. Nothing for one that's off the person's list by now.
     */
    @Transactional(readOnly = true)
    public List<ChatFrame> catchUp(String accountId, UUID id, Optional<Long> seen)
    {
        Out out = new Out();
        if (!memos.catchUp(accountId, id, seen, out) && !groups.catchUp(accountId, id, seen, clock.millis(), out)) {
            seat(id.toString(), accountId).filter(seat -> status(seat) != Status.HIDDEN).ifPresent(seat -> {
                out.answers.add(view(seat));
                talk.since(seat.conversation(), accountId, seen).ifPresent(out.answers::add);
                out.answers.add(pins(seat));
            });
        }
        return out.answers.build();
    }

    /**
     * Off one side's list until a message reaches them, or while it's a request from someone they blocked; open between friends or
     * once both accepted; otherwise a request for them to accept, or their own, waiting on the other.
     */
    private Status status(Seat seat)
    {
        String accountId = seat.mine().getAccountId();
        String otherId = seat.theirs().getAccountId();
        boolean friendly = friends.existsById(ChatFriendEntity.id(accountId, otherId));
        if (!seat.mine().isListed() || !friendly && !seat.mine().isAccepted() && talk.blocked(accountId, otherId)) {
            return Status.HIDDEN;
        }
        if (friendly || seat.mine().isAccepted() && seat.theirs().isAccepted()) {
            return Status.OPEN;
        }
        return seat.mine().isAccepted() ? Status.WAITING : Status.REQUEST;
    }

    /** A conversation as it stands for one side: how far each read shows for them, and for the other only with read receipts on. */
    private ChatFrame.Conversation view(Seat seat)
    {
        return new ChatFrame.Conversation(
                UUID.fromString(seat.conversation().getId()),
                status(seat),
                Stream.of(seat.mine(), seat.theirs())
                        .flatMap(member -> accounts.findById(member.getAccountId()).flatMap(AccountEntity::getGitHub).stream()
                                .map(github -> new ChatFrame.Conversation.Member(github,
                                        member == seat.mine() || sharesRead(member.getAccountId(), seat.mine().getAccountId()) ? Optional.of(member.getRead()) : Optional.empty())))
                        .collect(toImmutableList()),
                Optional.empty(),
                seat.mine().getRead() >= seat.conversation().getMessages() ? 0
                        : messages.unread(seat.conversation().getId(), seat.mine().getAccountId(), seat.mine().getRead(), Limit.of(MOST_COUNTED)).size(),
                0,
                seat.mine().isMuted(),
                seat.mine().isPinned());
    }

    private boolean sharesRead(String reader, String other)
    {
        return person(reader).privacy().receipts() && !talk.blocked(reader, other);
    }

    /** One person's side of a direct conversation they're in. */
    private Optional<Seat> seat(String conversationId, String accountId)
    {
        return conversations.findById(conversationId).filter(conversation -> conversation.getGroupId().isEmpty()).flatMap(conversation -> {
            List<ChatMemberEntity> both = members.findByConversationId(conversationId);
            Optional<ChatMemberEntity> mine = both.stream().filter(member -> member.getAccountId().equals(accountId)).findFirst();
            Optional<ChatMemberEntity> theirs = both.stream().filter(member -> !member.getAccountId().equals(accountId)).findFirst();
            return mine.isPresent() && theirs.isPresent() ? Optional.of(new Seat(conversation, mine.get(), theirs.get())) : Optional.empty();
        });
    }

    /** What a friend request says for a message: all of it, or as much of its start as a note holds; nothing where it's only files. */
    private static Optional<String> note(String text)
    {
        String words = ChatFrame.BLANK.trimFrom(text);
        if (words.length() > ChatFrame.MAX_NOTE) {
            // Not half of a character that takes two.
            int end = ChatFrame.MAX_NOTE - 1;
            words = words.substring(0, Character.isLowSurrogate(words.charAt(end)) ? end - 1 : end) + "…";
        }
        return Optional.of(words).filter(some -> !some.isEmpty());
    }

    /** What a push shows of a message: all of it, or its start. */
    static String preview(String text)
    {
        return text.codePointCount(0, text.length()) <= PUSHED_TEXT ? text : text.substring(0, text.offsetByCodePoints(0, PUSHED_TEXT)) + "…";
    }

    private String login(String accountId)
    {
        return accounts.findById(accountId).flatMap(AccountEntity::getGitHub).map(GitHubUser::login).orElseThrow();
    }

    private long github(String accountId)
    {
        return accounts.findById(accountId).flatMap(AccountEntity::getGitHub).map(GitHubUser::id).orElseThrow();
    }

    /** Someone else here with chat, by their GitHub user. */
    private Optional<AccountEntity> other(String accountId, long githubId)
    {
        return accounts.findByGithubId(githubId).filter(account -> !account.getId().equals(accountId));
    }

    /**
     * The same, if this person can find them, or knows them already: as a friend, from a request of theirs, a conversation or a
     * group. Whoever turned being found off isn't given away to anyone else who tries their GitHub user.
     */
    private Optional<AccountEntity> known(String accountId, long githubId, long now)
    {
        return other(accountId, githubId).filter(other -> person(other.getId()).privacy().findable() ||
                friends.existsById(ChatFriendEntity.id(accountId, other.getId())) ||
                requests.countByFromIdAndToIdAndAskedAtGreaterThan(other.getId(), accountId, now - REQUEST_LIFETIME) > 0 ||
                conversations.findByFoundBy(ChatConversationEntity.pair(accountId, other.getId())).isPresent() ||
                groupMembers.together(accountId, other.getId()));
    }

    private Optional<AccountEntity> chatting(String accountId)
    {
        return accounts.findById(accountId).filter(account -> account.getGitHub().isPresent());
    }

    /** A person's settings as kept, or the defaults. */
    private ChatPersonEntity person(String accountId)
    {
        return people.findById(accountId).orElseGet(() -> new ChatPersonEntity(accountId));
    }

    /** A person's settings to change, kept from now on. */
    private ChatPersonEntity kept(String accountId)
    {
        return people.findById(accountId).orElseGet(() -> people.save(new ChatPersonEntity(accountId)));
    }

    /** Those of these who have a GitHub user here, by account, each with how many repositories they share with someone who follows {@code mine}. */
    private Map<String, Person> people(Set<String> accountIds, Set<String> mine)
    {
        Map<String, ChatPersonEntity> kept = people.findAllById(accountIds).stream().collect(toImmutableMap(ChatPersonEntity::getAccountId, identity()));
        return accounts.findAllById(accountIds).stream()
                .filter(account -> account.getGitHub().isPresent())
                .collect(toImmutableMap(
                        AccountEntity::getId,
                        account -> new Person(account.getGitHub().orElseThrow(), shared(mine, Optional.ofNullable(kept.get(account.getId()))))));
    }

    private static Stream<Request> request(ChatRequestEntity request, Person person)
    {
        return Stream.ofNullable(person).map(someone -> new Request(UUID.fromString(request.getId()), someone, request.getNote(), request.getAskedAt(),
                request.getNote().filter(OffensiveWords::in).isPresent()));
    }

    /** Requests for this person to answer, the latest first. */
    private List<ChatRequestEntity> incoming(String accountId, long now)
    {
        return requests.findByToIdAndStateAndAskedAtGreaterThanOrderByAskedAtDesc(accountId, WAITING, now - REQUEST_LIFETIME);
    }

    /** Requests this person waits on, the latest first. */
    private List<ChatRequestEntity> outgoing(String accountId, long now)
    {
        return requests.findByFromIdAndStateInAndAskedAtGreaterThanOrderByAskedAtDesc(accountId, PENDING, now - REQUEST_LIFETIME);
    }

    private int shared(Set<String> mine, String otherId)
    {
        return shared(mine, people.findById(otherId));
    }

    private static int shared(Set<String> mine, Optional<ChatPersonEntity> other)
    {
        return (int) other.stream().flatMap(person -> person.repositories().stream()).filter(mine::contains).count();
    }

    /** A direct conversation with someone who left the server, which takes it off the other's devices. */
    private static ChatFrame.Conversation over(UUID conversation)
    {
        return new ChatFrame.Conversation(conversation, Status.HIDDEN, ImmutableList.of(), Optional.empty(), 0, 0, false, false);
    }
}
