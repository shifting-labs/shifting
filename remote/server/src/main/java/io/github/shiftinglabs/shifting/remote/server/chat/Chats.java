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
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Answer;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Ask;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Block;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Cancel;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Find;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Found;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Person;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Privacy;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Repositories;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Request;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Settings;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Unblock;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Unfriend;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatBlockEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatFriendEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatPersonEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatRequestEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatBlockRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatFriendRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatPersonRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatRequestRepository;
import io.github.shiftinglabs.shifting.remote.server.entity.AccountEntity;
import io.github.shiftinglabs.shifting.remote.server.repository.AccountRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatRequestEntity.State.ACCEPTED;
import static io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatRequestEntity.State.CANCELLED;
import static io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatRequestEntity.State.DECLINED;
import static io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatRequestEntity.State.DROPPED;
import static io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatRequestEntity.State.WAITING;
import static java.util.Objects.requireNonNull;

/**
 * Chat between the people on this server, by the GitHub users their admins named: friend requests, friends, blocks and each
 * person's privacy. The server reads and keeps all of it, unlike envelopes. Someone without a GitHub user here has no chat.
 */
@Service
public class Chats
{
    /** A request waits this long for its answer, and its sender may ask again once it's this old. */
    public static final long REQUEST_LIFETIME = 7 * 24 * 3_600_000L;
    static final int ASKS_PER_DAY = 30;
    private static final long DAY = 24 * 3_600_000L;
    /** What its sender sees as waiting: anything but accepted or cancelled. */
    private static final Set<ChatRequestEntity.State> PENDING = ImmutableSet.of(WAITING, DECLINED, DROPPED);

    private final AccountRepository accounts;
    private final ChatPersonRepository people;
    private final ChatFriendRepository friends;
    private final ChatRequestRepository requests;
    private final ChatBlockRepository blocks;
    private final Clock clock;

    public Chats(AccountRepository accounts, ChatPersonRepository people, ChatFriendRepository friends, ChatRequestRepository requests, ChatBlockRepository blocks,
            Clock clock)
    {
        this.accounts = requireNonNull(accounts, "accounts is null");
        this.people = requireNonNull(people, "people is null");
        this.friends = requireNonNull(friends, "friends is null");
        this.requests = requireNonNull(requests, "requests is null");
        this.blocks = requireNonNull(blocks, "blocks is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** What a person's chat devices hear; empty for someone without a GitHub user here. */
    @Transactional(readOnly = true)
    public Optional<ChatFrame.State> state(String accountId)
    {
        if (chatting(accountId).isEmpty()) {
            return Optional.empty();
        }
        long now = clock.millis();
        Set<String> mine = person(accountId).repositories();
        List<ChatBlockEntity> blocked = blocks.findByBlockerIdOrderByBlockedAt(accountId);
        Set<String> blockedIds = blocked.stream().map(ChatBlockEntity::getBlockedId).collect(toImmutableSet());
        return Optional.of(new ChatFrame.State(
                person(accountId).privacy(),
                friends.findByAccountIdOrderBySince(accountId).stream().flatMap(friend -> person(friend.getFriendId(), mine).stream()).collect(toImmutableList()),
                requests.findByToIdAndStateAndAskedAtGreaterThanOrderByAskedAtDesc(accountId, WAITING, now - REQUEST_LIFETIME).stream()
                        .filter(request -> !blockedIds.contains(request.getFromId()))
                        .flatMap(request -> request(request, request.getFromId(), mine))
                        .collect(toImmutableList()),
                requests.findByFromIdAndStateInAndAskedAtGreaterThanOrderByAskedAtDesc(accountId, PENDING, now - REQUEST_LIFETIME).stream()
                        .flatMap(request -> request(request, request.getToId(), mine))
                        .collect(toImmutableList()),
                blocked.stream().flatMap(block -> person(block.getBlockedId(), mine).stream()).collect(toImmutableList())));
    }

    /** What a device of this person asks the server; for a search, what it found. Someone without a GitHub user here asks nothing. */
    @Transactional
    public Optional<ChatFrame> handle(String accountId, ChatFrame frame)
    {
        Optional<AccountEntity> me = chatting(accountId);
        if (me.isEmpty()) {
            return Optional.empty();
        }
        long now = clock.millis();
        switch (frame) {
            case Repositories repositories -> kept(accountId).repositories(repositories.repositories());
            case Settings settings -> kept(accountId).privacy(settings.privacy());
            case Find find -> {
                return Optional.of(find(accountId, find.query()));
            }
            case Ask ask -> ask(accountId, ask, now);
            case Answer answer -> requests.findById(answer.request().toString())
                    .filter(request -> request.getToId().equals(accountId) && request.getState() == WAITING && request.getAskedAt() > now - REQUEST_LIFETIME)
                    .ifPresent(request -> {
                        if (answer.choice() == Answer.Choice.ACCEPT) {
                            accept(request, now);
                        }
                        else {
                            request.state(DECLINED);
                        }
                    });
            case Cancel cancel -> requests.findById(cancel.request().toString())
                    .filter(request -> request.getFromId().equals(accountId) && PENDING.contains(request.getState()))
                    .ifPresent(request -> request.state(CANCELLED));
            case Unfriend unfriend -> other(accountId, unfriend.githubId()).ifPresent(friend -> {
                friends.deleteById(ChatFriendEntity.id(accountId, friend.getId()));
                friends.deleteById(ChatFriendEntity.id(friend.getId(), accountId));
            });
            case Block block -> other(accountId, block.githubId())
                    .filter(blocked -> !blocks.existsById(ChatBlockEntity.id(accountId, blocked.getId())))
                    .ifPresent(blocked -> blocks.save(new ChatBlockEntity(accountId, blocked.getId(), now)));
            case Unblock unblock -> other(accountId, unblock.githubId()).ifPresent(blocked -> blocks.deleteById(ChatBlockEntity.id(accountId, blocked.getId())));
            case Found ignored -> throw new IllegalArgumentException("Only the server finds people");
            case ChatFrame.State ignored -> throw new IllegalArgumentException("Only the server tells a person their state");
        }
        return Optional.empty();
    }

    /** Takes a person off chat with their account: their settings, friendships, requests and blocks, either way. */
    @Transactional
    public void forget(String accountId)
    {
        people.findById(accountId).ifPresent(people::delete);
        friends.deleteNaming(accountId);
        requests.deleteNaming(accountId);
        blocks.deleteNaming(accountId);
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
    private void ask(String accountId, Ask ask, long now)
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
            accept(theirs.get(), now);
            return;
        }
        if (requests.countByFromIdAndAskedAtGreaterThan(accountId, now - DAY) >= ASKS_PER_DAY ||
                !requests.findByFromIdAndToIdAndStateInAndAskedAtGreaterThan(accountId, otherId, PENDING, now - REQUEST_LIFETIME).isEmpty()) {
            return;
        }
        boolean refused = blocked || person(otherId).privacy().requests() == Privacy.Who.SHARED && shared(person(accountId).repositories(), otherId) == 0;
        requests.save(new ChatRequestEntity(UUID.randomUUID(), accountId, otherId, ask.note(), refused ? DROPPED : WAITING, now));
    }

    private void accept(ChatRequestEntity request, long now)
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

    private Optional<Person> person(String accountId, Set<String> mine)
    {
        return accounts.findById(accountId).flatMap(AccountEntity::getGitHub).map(github -> new Person(github, shared(mine, accountId)));
    }

    private Stream<Request> request(ChatRequestEntity request, String otherId, Set<String> mine)
    {
        return person(otherId, mine).stream().map(person -> new Request(UUID.fromString(request.getId()), person, request.getNote(), request.getAskedAt()));
    }

    private int shared(Set<String> mine, String otherId)
    {
        return (int) person(otherId).repositories().stream().filter(mine::contains).count();
    }
}
