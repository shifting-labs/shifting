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
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Accept;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Answer;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Ask;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Block;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Cancel;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.CatchUp;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Conversation.Status;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Delete;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Edit;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Find;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Found;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.FromServer;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Hide;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Judge;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Message.Event;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Mute;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.OfGroups;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Older;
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
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Unblock;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Unfriend;
import io.github.shiftinglabs.shifting.remote.protocol.GitHubUser;
import io.github.shiftinglabs.shifting.remote.server.RemoteServerProperties;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatBlockEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatConversationEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatFriendEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatMemberEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatMessageEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatPersonEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatRequestEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatBlockRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatConversationRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatFriendRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatMemberRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatMessageRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatPersonRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatReactionRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatRequestRepository;
import io.github.shiftinglabs.shifting.remote.server.entity.AccountEntity;
import io.github.shiftinglabs.shifting.remote.server.repository.AccountRepository;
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
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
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
 * all of it, unlike envelopes. Someone without a GitHub user here has no chat.
 *
 * <p>A first message to someone who isn't a friend opens a request: it waits under their Requests, and its sender can't write more
 * until they accept or write back. A message their privacy or a block keeps from them is withheld: its sender sees it sent, and they
 * never see it, so nobody is told no.
 */
@Service
public class Chats
{
    /** A request waits this long for its answer, and its sender may ask again once it's this old. */
    public static final long REQUEST_LIFETIME = 7 * 24 * 3_600_000L;
    static final int ASKS_PER_DAY = 30;
    /** Direct conversations a person may start a day. */
    static final int STARTS_PER_DAY = 30;
    /** A push shows at most this many characters of a message. */
    static final int PUSHED_TEXT = 500;
    private static final long DAY = 24 * 3_600_000L;
    /** What its sender sees as waiting: anything but accepted or cancelled. */
    private static final Set<ChatRequestEntity.State> PENDING = ImmutableSet.of(WAITING, DECLINED, DROPPED);

    private final AccountRepository accounts;
    private final ChatPersonRepository people;
    private final ChatFriendRepository friends;
    private final ChatRequestRepository requests;
    private final ChatBlockRepository blocks;
    private final ChatConversationRepository conversations;
    private final ChatMemberRepository members;
    private final ChatMessageRepository messages;
    private final ChatReactionRepository reactions;
    private final ChatMessages talk;
    private final ChatGroups groups;
    private final ChatReports reports;
    private final RemoteServerProperties properties;
    private final Clock clock;

    public Chats(AccountRepository accounts, ChatPersonRepository people, ChatFriendRepository friends, ChatRequestRepository requests, ChatBlockRepository blocks,
            ChatConversationRepository conversations, ChatMemberRepository members, ChatMessageRepository messages, ChatReactionRepository reactions, ChatMessages talk,
            ChatGroups groups, ChatReports reports, RemoteServerProperties properties, Clock clock)
    {
        this.accounts = requireNonNull(accounts, "accounts is null");
        this.people = requireNonNull(people, "people is null");
        this.friends = requireNonNull(friends, "friends is null");
        this.requests = requireNonNull(requests, "requests is null");
        this.blocks = requireNonNull(blocks, "blocks is null");
        this.conversations = requireNonNull(conversations, "conversations is null");
        this.members = requireNonNull(members, "members is null");
        this.messages = requireNonNull(messages, "messages is null");
        this.reactions = requireNonNull(reactions, "reactions is null");
        this.talk = requireNonNull(talk, "talk is null");
        this.groups = requireNonNull(groups, "groups is null");
        this.reports = requireNonNull(reports, "reports is null");
        this.properties = requireNonNull(properties, "properties is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /**
     * What one chat frame leads to: answers for the device that sent it, frames for every chat device of some people, pushes for
     * their phones, and the people whose {@link ChatFrame.State} may have changed.
     */
    public record Handled(List<ChatFrame> answers, List<Tell> tells, List<Alert> alerts, Set<String> changed)
    {
        public Handled
        {
            answers = ImmutableList.copyOf(answers);
            tells = ImmutableList.copyOf(tells);
            alerts = ImmutableList.copyOf(alerts);
            changed = ImmutableSet.copyOf(changed);
        }

        public static Handled nothing()
        {
            return new Out().handled();
        }
    }

    /** A frame for every chat device of a person. */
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
        final ImmutableList.Builder<Alert> alerts = ImmutableList.builder();
        final ImmutableSet.Builder<String> changed = ImmutableSet.builder();

        Handled handled()
        {
            return new Handled(answers.build(), tells.build(), alerts.build(), changed.build());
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
        List<String> blockedIds = blocks.findByBlockerIdOrderByBlockedAt(accountId).stream().map(ChatBlockEntity::getBlockedId).collect(toImmutableList());
        List<ChatRequestEntity> incoming = incoming(accountId, now).stream().filter(request -> !blockedIds.contains(request.getFromId())).collect(toImmutableList());
        List<ChatRequestEntity> outgoing = outgoing(accountId, now);
        // Read at once, however many they are: every device hears this each time it connects.
        Map<String, Person> known = people(
                Stream.of(friendIds.stream(), blockedIds.stream(), incoming.stream().map(ChatRequestEntity::getFromId), outgoing.stream().map(ChatRequestEntity::getToId))
                        .flatMap(identity())
                        .collect(toImmutableSet()),
                me.repositories());
        return Optional.of(new ChatFrame.State(
                me.privacy(),
                me.notifications(),
                friendIds.stream().map(known::get).filter(Objects::nonNull).collect(toImmutableList()),
                incoming.stream().flatMap(request -> request(request, known.get(request.getFromId()))).collect(toImmutableList()),
                outgoing.stream().flatMap(request -> request(request, known.get(request.getToId()))).collect(toImmutableList()),
                blockedIds.stream().map(known::get).filter(Objects::nonNull).collect(toImmutableList()),
                reports.admins().stream().map(admin -> admin.getGitHub().orElseThrow().id()).collect(toImmutableList()),
                Optional.of(properties.contact()).filter(contact -> !contact.isEmpty()),
                reports.reported(accountId),
                account.filter(AccountEntity::isAdmin).map(admin -> reports.reports(accountId))));
    }

    /** What a device of this person says. Someone without a GitHub user here says nothing. */
    @Transactional
    public Handled handle(String accountId, ChatFrame frame)
    {
        Out out = new Out();
        Optional<AccountEntity> account = chatting(accountId);
        if (account.isEmpty()) {
            return out.handled();
        }
        long now = clock.millis();
        if (frame instanceof Delete delete) {
            reports.deleted(delete.id(), out);
        }
        if (frame instanceof Send send && resent(accountId, send, out) || groups.talk(accountId, frame, now, out)) {
            return out.handled();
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
            case Unfriend unfriend -> other(accountId, unfriend.githubId()).ifPresent(friend -> {
                friends.deleteById(ChatFriendEntity.id(accountId, friend.getId()));
                friends.deleteById(ChatFriendEntity.id(friend.getId(), accountId));
                retell(accountId, friend.getId(), out);
            });
            case Block block -> other(accountId, block.githubId()).ifPresent(blocked -> block(accountId, blocked.getId(), now, out));
            case Unblock unblock -> other(accountId, unblock.githubId()).ifPresent(blocked -> {
                blocks.deleteById(ChatBlockEntity.id(accountId, blocked.getId()));
                retell(accountId, blocked.getId(), out);
            });
            case Report report -> report(accountId, report, now, out);
            case Judge judge -> reports.judge(account.get(), judge, now, message -> takeBack(message, out), out);
            case Send send -> send(accountId, send, now, out);
            case Edit edit -> own(accountId, edit.id()).ifPresent(message -> change(message, () -> message.edit(edit.text(), now), out));
            case Delete delete -> own(accountId, delete.id()).ifPresent(message -> change(message, () -> talk.delete(message), out));
            case React react -> react(accountId, react, now, out);
            case Read read -> seat(read.conversation().toString(), accountId).ifPresent(seat -> {
                long upTo = Math.min(read.number(), seat.conversation().getMessages());
                if (upTo > seat.mine().getRead()) {
                    seat.mine().read(upTo);
                    tellViews(seat, out);
                }
            });
            case Mute mute -> seat(mute.conversation().toString(), accountId).ifPresent(seat -> {
                seat.mine().mute(mute.muted());
                tellViews(seat, out);
            });
            case PinChat pin -> seat(pin.conversation().toString(), accountId).ifPresent(seat -> {
                seat.mine().pin(pin.pinned());
                tellViews(seat, out);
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
            case CatchUp catchUp -> catchUp(accountId, catchUp, now, out);
            case Older older -> seat(older.conversation().toString(), accountId).filter(seat -> status(seat) != Status.HIDDEN)
                    .ifPresent(seat -> out.answers.add(talk.older(seat.conversation().getId(), accountId, older)));
            case Search search -> out.answers.add(talk.search(accountId, search, searchable(accountId, search.in())));
            case OfGroups asked -> groups.handle(accountId, asked, now, out);
            // Only a group's message has a thread, which talk() took.
            case Posted ignored -> {}
            case FromServer ignored -> throw new IllegalArgumentException("Only the server says this");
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
        blocks.deleteNaming(accountId);
        if (!conversationIds.isEmpty()) {
            reactions.deleteIn(conversationIds);
            messages.deleteIn(conversationIds);
            members.deleteIn(conversationIds);
            conversations.deleteAllByIdInBatch(conversationIds);
        }
        return out.handled();
    }

    /** Takes out the reports that were done long ago. */
    @Transactional
    public void tidy()
    {
        reports.tidy(clock.millis());
    }

    private void block(String accountId, String otherId, long now, Out out)
    {
        if (!blocks.existsById(ChatBlockEntity.id(accountId, otherId))) {
            blocks.save(new ChatBlockEntity(accountId, otherId, now));
            retell(accountId, otherId, out);
        }
    }

    /** A report of someone else, or of a message of theirs that this person sees, and with it a block. */
    private void report(String accountId, Report report, long now, Out out)
    {
        Optional<ChatMessageEntity> message = report.message().flatMap(id -> messages.findById(id.toString()))
                .filter(reported -> !reported.isDeleted() && reported.getEvent().isEmpty() && !reported.isWithheld() && !reported.getFromId().equals(accountId))
                .filter(reported -> members.existsById(ChatMemberEntity.id(reported.getConversationId(), accountId)));
        message.map(ChatMessageEntity::getFromId).or(() -> report.githubId().flatMap(id -> other(accountId, id)).map(AccountEntity::getId)).ifPresent(aboutId -> {
            reports.report(accountId, aboutId, message, report, now, out);
            if (report.block()) {
                block(accountId, aboutId, now, out);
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
        return new Found(query, accounts.findTop50ByGithubLoginStartingWithIgnoreCaseOrderByGithubLogin(query).stream()
                .filter(other -> !other.getId().equals(accountId) && other.getGitHub().isPresent() && person(other.getId()).privacy().findable() &&
                        !blocks.existsById(ChatBlockEntity.id(other.getId(), accountId)))
                .map(other -> {
                    int shared = shared(mine, other.getId());
                    return new Found.Match(other.getGitHub().orElseThrow(), shared, askable(accountId, other.getId(), shared));
                })
                .sorted(Comparator.comparingInt(Found.Match::shared).reversed().thenComparing(match -> match.github().login().toLowerCase(Locale.ROOT)))
                .limit(ChatFrame.MAX_FOUND)
                .collect(toImmutableList()));
    }

    /** Whether a friend request from this person would reach the other: not friends yet, no block either way, and the other takes it. */
    private boolean askable(String accountId, String otherId, int shared)
    {
        return !friends.existsById(ChatFriendEntity.id(accountId, otherId)) && !blocks.existsById(ChatBlockEntity.id(accountId, otherId)) &&
                !blocks.existsById(ChatBlockEntity.id(otherId, accountId)) && (person(otherId).privacy().requests() == Privacy.Who.ANYONE || shared > 0);
    }

    /**
     * A friend request, unless they're friends already, the sender blocked them, it's the sender's 31st today, or the sender's last
     * to them is younger than a week. Asking someone who asked first accepts theirs. One the other blocked the sender for, or takes
     * only from people sharing a repository, is kept as dropped: its sender sees it waiting, and the other never hears of it.
     */
    private void ask(String accountId, Ask ask, long now, Out out)
    {
        Optional<AccountEntity> other = other(accountId, ask.githubId());
        if (other.isEmpty() || friends.existsById(ChatFriendEntity.id(accountId, other.get().getId())) ||
                blocks.existsById(ChatBlockEntity.id(accountId, other.get().getId()))) {
            return;
        }
        String otherId = other.get().getId();
        boolean blocked = blocks.existsById(ChatBlockEntity.id(otherId, accountId));
        Optional<ChatRequestEntity> theirs = requests.findByFromIdAndToIdAndStateInAndAskedAtGreaterThan(otherId, accountId, ImmutableSet.of(WAITING), now - REQUEST_LIFETIME)
                .stream().findFirst();
        if (theirs.isPresent() && !blocked) {
            accept(theirs.get(), now, out);
            return;
        }
        if (requests.countByFromIdAndAskedAtGreaterThan(accountId, now - DAY) >= ASKS_PER_DAY ||
                !requests.findByFromIdAndToIdAndStateInAndAskedAtGreaterThan(accountId, otherId, PENDING, now - REQUEST_LIFETIME).isEmpty()) {
            return;
        }
        boolean refused = blocked || person(otherId).privacy().requests() == Privacy.Who.SHARED && shared(person(accountId).repositories(), otherId) == 0;
        requests.save(new ChatRequestEntity(UUID.randomUUID(), accountId, otherId, ask.note(), refused ? DROPPED : WAITING, now));
        out.changed.add(otherId);
    }

    private void accept(ChatRequestEntity request, long now, Out out)
    {
        request.state(ACCEPTED);
        List<ChatFriendEntity> sides = ImmutableList.of(
                new ChatFriendEntity(request.getFromId(), request.getToId(), now),
                new ChatFriendEntity(request.getToId(), request.getFromId(), now));
        for (ChatFriendEntity side : sides) {
            if (!friends.existsById(side.getId())) {
                friends.save(side);
            }
        }
        retell(request.getFromId(), request.getToId(), out);
    }

    /**
     * A message to one person. Writing back accepts a request and brings a hidden conversation back. It's withheld when the
     * other blocked the sender, or, before the other accepted, when it isn't the sender's first or the other's privacy turns it
     * away. The other's phones hear it unless it's withheld, a request, muted, or they turned direct messages off.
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
        if (blocks.existsById(ChatBlockEntity.id(accountId, found.get().theirs().getAccountId()))) {
            return;
        }
        Seat seat = found.get();
        String conversationId = seat.conversation().getId();
        String otherId = seat.theirs().getAccountId();
        seat.mine().accept();
        List<Seat> back = Stream.of(seat, seat.flipped()).filter(side -> !side.mine().isListed()).collect(toImmutableList());
        seat.mine().list(true);
        boolean open = friends.existsById(ChatFriendEntity.id(accountId, otherId)) || seat.theirs().isAccepted();
        boolean withheld = blocks.existsById(ChatBlockEntity.id(otherId, accountId)) ||
                !open && (messages.existsByConversationIdAndFromIdAndWithheldFalseAndEventNull(conversationId, accountId) || !mayMessage(otherId, accountId));
        Optional<UUID> replyTo = send.replyTo().filter(id -> messages.findById(id.toString())
                .filter(message -> message.getConversationId().equals(conversationId) && (!message.isWithheld() || message.getFromId().equals(accountId)))
                .isPresent());
        ChatMessageEntity message = messages.save(new ChatMessageEntity(send.id(), conversationId, seat.conversation().nextNumber(), seat.conversation().nextChange(),
                accountId, send.text(), replyTo, now, withheld));
        if (withheld) {
            out.tells.add(new Tell(accountId, view(seat)));
        }
        else {
            seat.theirs().list(true);
            tellViews(seat, out);
        }
        tellMessage(seat, message, out);
        back.stream().filter(side -> side.mine().isListed()).forEach(side -> tellPins(side, out));
        ChatPersonEntity them = person(otherId);
        if (!withheld && open && !seat.theirs().isMuted() && them.notifications().direct()) {
            out.alerts.add(new Alert(otherId, UUID.fromString(conversationId), send.id(), login(accountId), Optional.empty(),
                    talk.pushed(them, accountId, send.text())));
        }
    }

    /** Whether a message is kept already: its sender's devices hear it again as it stands; someone else's ID changes nothing. */
    private boolean resent(String accountId, Send send, Out out)
    {
        Optional<ChatMessageEntity> known = messages.findById(send.id().toString());
        known.filter(message -> message.getFromId().equals(accountId))
                .ifPresent(message -> out.tells.add(new Tell(accountId, talk.page(message.getConversationId(), ImmutableList.of(message), false))));
        return known.isPresent();
    }

    /** Two people's direct conversation; the first message from one starts it, at most 30 a day each. */
    private Optional<Seat> direct(String accountId, long githubId, long now)
    {
        Optional<AccountEntity> other = other(accountId, githubId);
        if (other.isEmpty()) {
            return Optional.empty();
        }
        String otherId = other.get().getId();
        Optional<ChatConversationEntity> known = conversations.findByFoundBy(ChatConversationEntity.pair(accountId, otherId));
        if (known.isPresent()) {
            return seat(known.get().getId(), accountId);
        }
        if (blocks.existsById(ChatBlockEntity.id(accountId, otherId)) || conversations.countByStartedByAndStartedAtGreaterThan(accountId, now - DAY) >= STARTS_PER_DAY) {
            return Optional.empty();
        }
        ChatConversationEntity started = conversations.save(new ChatConversationEntity(UUID.randomUUID(), accountId, otherId, now));
        return Optional.of(new Seat(
                started,
                members.save(new ChatMemberEntity(started.getId(), accountId, true, true)),
                members.save(new ChatMemberEntity(started.getId(), otherId, false, false))));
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
                .filter(message -> seat(message.getConversationId(), accountId).filter(seat -> status(seat) == Status.OPEN).isPresent())
                .filter(message -> talk.react(accountId, message, react, now))
                .ifPresent(message -> change(message, () -> {}, out));
    }

    /**
     * Pins a message for both, or unpins it, in a conversation open to them; a line there says who pinned it. Someone who blocked them
     * hears neither.
     */
    private void pin(String accountId, Pin pin, long now, Out out)
    {
        messages.findById(pin.id().toString())
                .filter(message -> !message.isDeleted() && message.getEvent().isEmpty() && (!message.isWithheld() || message.getFromId().equals(accountId)))
                .ifPresent(message -> seat(message.getConversationId(), accountId)
                        .filter(seat -> status(seat) == Status.OPEN && !blocks.existsById(ChatBlockEntity.id(accountId, seat.theirs().getAccountId())))
                        .filter(seat -> talk.pin(message, accountId, pin.pinned(), now))
                        .ifPresent(seat -> {
                            if (pin.pinned()) {
                                boolean withheld = message.isWithheld() || blocks.existsById(ChatBlockEntity.id(seat.theirs().getAccountId(), accountId));
                                ChatConversationEntity conversation = seat.conversation();
                                tellMessage(seat, messages.save(ChatMessageEntity.event(conversation.getId(), conversation.nextNumber(), conversation.nextChange(), accountId,
                                        Event.PINNED, "", Optional.of(pin.id()), now, withheld)), out);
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
        boolean blocked = blocks.existsById(ChatBlockEntity.id(accountId, side.theirs().getAccountId()));
        return talk.pins(side.conversation().getId(), message -> (!message.isWithheld() || message.getFromId().equals(accountId)) &&
                (!blocked || message.getPin().orElseThrow().byId().equals(accountId)));
    }

    /** The conversations on a person's list, group topics too, to look through: all of them, one, or a whole group's. */
    private Set<String> searchable(String accountId, Optional<UUID> in)
    {
        Set<String> listed = members.findByAccountId(accountId).stream()
                .filter(ChatMemberEntity::isListed)
                // A request from someone they blocked is on their list still, but hidden.
                .filter(member -> member.isAccepted() || seat(member.getConversationId(), accountId).filter(seat -> status(seat) != Status.HIDDEN).isPresent())
                .map(ChatMemberEntity::getConversationId)
                .collect(toImmutableSet());
        return in.map(UUID::toString)
                .<Set<String>>map(id -> Stream.concat(Stream.of(id), conversations.findByGroupIdOrderByStartedAtAscIdAsc(id).stream().map(ChatConversationEntity::getId))
                        .filter(listed::contains)
                        .collect(toImmutableSet()))
                .orElse(listed);
    }

    /** A message its sender may still change. */
    private Optional<ChatMessageEntity> own(String accountId, UUID id)
    {
        return messages.findById(id.toString()).filter(message -> message.getFromId().equals(accountId) && message.getEvent().isEmpty() && !message.isDeleted());
    }

    /** Takes back a message, in a group's topic or a direct conversation. */
    private void takeBack(ChatMessageEntity message, Out out)
    {
        if (!groups.takeBack(message, out)) {
            change(message, () -> talk.delete(message), out);
        }
    }

    /** One change to a message: it takes the conversation's next change, and whoever sees it hears it as it stands. */
    private void change(ChatMessageEntity message, Runnable apply, Out out)
    {
        Seat fromSender = seat(message.getConversationId(), message.getFromId()).orElseThrow();
        apply.run();
        message.changed(fromSender.conversation().nextChange());
        tellMessage(fromSender, message, out);
    }

    /** Its sender hears a message, and the other too unless it's withheld or the conversation is off their list. */
    private void tellMessage(Seat fromSender, ChatMessageEntity message, Out out)
    {
        ChatFrame.Messages page = talk.page(message.getConversationId(), ImmutableList.of(message), false);
        out.tells.add(new Tell(message.getFromId(), page));
        if (!message.isWithheld() && status(fromSender.flipped()) != Status.HIDDEN) {
            out.tells.add(new Tell(fromSender.theirs().getAccountId(), page));
        }
    }

    /** Each side with the conversation on its list hears how it stands for them. */
    private void tellViews(Seat seat, Out out)
    {
        for (Seat side : ImmutableList.of(seat, seat.flipped())) {
            if (side.mine().isListed()) {
                out.tells.add(new Tell(side.mine().getAccountId(), view(side)));
            }
        }
    }

    /** Once a friendship or block between two people changes, each hears so, and how their direct conversation stands, if they have one. */
    private void retell(String accountId, String otherId, Out out)
    {
        out.changed.add(accountId, otherId);
        conversations.findByFoundBy(ChatConversationEntity.pair(accountId, otherId))
                .flatMap(conversation -> seat(conversation.getId(), accountId))
                .ifPresent(seat -> tellViews(seat, out));
    }

    /**
     * Each conversation on the person's list as it stands, with what changed since the change the device holds, or the newest page
     * of one it doesn't hold or that changed too much, then that it's caught up.
     */
    private void catchUp(String accountId, CatchUp catchUp, long now, Out out)
    {
        Map<String, Long> seen = catchUp.seen().stream().collect(toImmutableMap(held -> held.conversation().toString(), CatchUp.Seen::change, Math::max));
        for (ChatMemberEntity member : members.findByAccountId(accountId)) {
            seat(member.getConversationId(), accountId).ifPresent(seat -> {
                ChatFrame.Conversation stands = view(seat);
                if (stands.status() != Status.HIDDEN) {
                    out.answers.add(stands);
                    talk.since(seat.conversation(), accountId, Optional.ofNullable(seen.get(member.getConversationId()))).ifPresent(out.answers::add);
                    out.answers.add(pins(seat));
                }
            });
        }
        groups.catchUp(accountId, seen, now, out);
        out.answers.add(new ChatFrame.CaughtUp());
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
        if (!seat.mine().isListed() || !friendly && !seat.mine().isAccepted() && blocks.existsById(ChatBlockEntity.id(accountId, otherId))) {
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
                                        member == seat.mine() || person(member.getAccountId()).privacy().receipts() ? Optional.of(member.getRead()) : Optional.empty())))
                        .collect(toImmutableList()),
                Optional.empty(),
                seat.mine().getRead() >= seat.conversation().getMessages() ? 0
                        : (int) messages.unread(seat.conversation().getId(), seat.mine().getAccountId(), seat.mine().getRead()),
                0,
                seat.mine().isMuted(),
                seat.mine().isPinned());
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

    /** What a push shows of a message: all of it, or its start. */
    static String preview(String text)
    {
        return text.codePointCount(0, text.length()) <= PUSHED_TEXT ? text : text.substring(0, text.offsetByCodePoints(0, PUSHED_TEXT)) + "…";
    }

    private String login(String accountId)
    {
        return accounts.findById(accountId).flatMap(AccountEntity::getGitHub).map(GitHubUser::login).orElseThrow();
    }

    /** Someone else here with chat, by their GitHub user. */
    private Optional<AccountEntity> other(String accountId, long githubId)
    {
        return accounts.findByGithubId(githubId).filter(account -> !account.getId().equals(accountId));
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
