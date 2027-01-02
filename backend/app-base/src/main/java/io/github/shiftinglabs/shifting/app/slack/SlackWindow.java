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
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.service.settings.SourceAccess;
import io.github.shiftinglabs.shifting.app.slack.SlackFailure.Kind;
import io.github.shiftinglabs.shifting.app.slack.SlackGroup.Workspace;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.slack.SlackFailure.Kind.NO_ANSWER;
import static io.github.shiftinglabs.shifting.app.slack.SlackFailure.Kind.REFUSED;
import static io.github.shiftinglabs.shifting.app.slack.SlackFailure.Kind.UNREACHABLE;
import static java.util.Objects.requireNonNull;

/**
 * What the backend asks of Slack. Only a Slack page in the desktop's window reaches Slack, signed in as the user. So each request waits here until
 * the window takes it, does it in that page and says what became of it. None is saved. The window gets a message to post once and never again:
 * Slack would post it again too, so when nothing is heard of one that was taken, nobody can tell whether it is there.
 */
@Service
public class SlackWindow
{
    private static final Duration READ = Duration.ofSeconds(10);
    private static final Duration POST = Duration.ofSeconds(30);
    private static final long POLL_MILLIS = 25_000;
    /** An open window asks again before this is over. */
    private static final Duration THERE = Duration.ofSeconds(40);
    private static final int MOST = 32;
    /** As much as Slack takes in one message. */
    private static final int TEXT = 40_000;
    private static final String NOT_REACHED = "Slack could not be reached: ";
    /** What helps when no page was ever signed in. */
    public static final String NO_PAGE = NOT_REACHED + "add a Slack page in Shifting and sign in there";
    /** Slack's words for a no, as the end of a sentence. */
    private static final Map<String, String> SAYS = ImmutableMap.<String, String>builder()
            .put("channel_not_found", "there is no such conversation, or you are not in it")
            .put("user_not_found", "there is no such person")
            .put("not_in_channel", "you are not in this channel")
            .put("is_archived", "the channel is archived")
            .put("thread_not_found", "the message is gone")
            .put("message_not_found", "the message is gone")
            .put("msg_too_long", "the message is too long")
            .put("restricted_action", "you may not post there")
            .put("restricted_action_read_only_channel", "you may not post there")
            .put("restricted_action_thread_only_channel", "only answers in a thread may be posted there")
            .put("ratelimited", "it was asked too much; wait a few minutes")
            .buildOrThrow();

    private final SlackGroup group;
    private final SlackThreads threads;
    private final Clock clock;
    private final Map<String, Waiting> open = new LinkedHashMap<>();
    private long version;
    private long polls;
    private volatile Instant polledAt = Instant.MIN;
    private boolean closed;

    public SlackWindow(SlackGroup group, SlackThreads threads, Clock clock)
    {
        this.group = requireNonNull(group, "group is null");
        this.threads = requireNonNull(threads, "threads is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public enum Action
    {
        THREAD, HISTORY, CHANNELS, PLACE, POST
    }

    /**
     * One thing for the window to do in a Slack page.
     *
     * @param channel empty only for the list of channels
     * @param ts the first message of the thread to read or to answer in
     * @param text what to post
     * @param expiresAt when nobody waits for it any more, in milliseconds, after which it must not be posted
     */
    public record Request(String id, Action action, String team, Optional<String> channel, Optional<String> ts, Optional<String> text, long expiresAt)
    {
        public Request
        {
            requireNonNull(id, "id is null");
            requireNonNull(action, "action is null");
            requireNonNull(text, "text is null");
            SlackThreads.check(team, channel, ts);
        }
    }

    /**
     * What waits for the window.
     *
     * @param version what the window's next poll names, so that it hears only of what came after this
     */
    public record Snapshot(long version, List<Request> requests)
    {
        public Snapshot
        {
            requests = ImmutableList.copyOf(requests);
        }
    }

    /**
     * What became of a request, with what it was for.
     *
     * @param failure empty when it was done
     * @param reason Slack's own word for its no, such as {@code is_archived}
     * @param posted Slack's link to the message that it took
     */
    public record Answer(Optional<Kind> failure, Optional<String> reason, Optional<SlackThread> thread, Optional<List<Channel>> channels, Optional<String> posted)
    {
        public Answer
        {
            requireNonNull(failure, "failure is null");
            requireNonNull(reason, "reason is null");
            requireNonNull(thread, "thread is null");
            channels = channels.map(ImmutableList::copyOf);
            requireNonNull(posted, "posted is null");
        }
    }

    /** A channel by its name, which is without the number sign in the list of channels. */
    public record Channel(String id, String name)
    {
        public Channel
        {
            requireNonNull(id, "id is null");
            requireNonNull(name, "name is null");
        }
    }

    private static final class Waiting
    {
        private final Request request;
        private boolean taken;
        private Optional<Answer> answer = Optional.empty();

        private Waiting(Request request)
        {
            this.request = request;
        }
    }

    /**
     * The workspace whose links have this host, such as {@code demo.slack.com}.
     *
     * @throws SlackFailure when no page is signed in to it
     */
    public Workspace workspace(String host)
    {
        return group.at(host).orElseThrow(() -> signedOut(host));
    }

    /**
     * A thread, or one message that nobody answered, as Slack has it now. A copy is kept as one of a card is.
     *
     * @throws SlackFailure with the reason when it was not read
     */
    public SlackThread thread(String team, String channel, String ts)
    {
        SlackThread thread = ask(Action.THREAD, team, Optional.of(channel), Optional.of(ts), Optional.empty()).thread().orElseThrow(() -> noAnswer(Action.THREAD));
        if (thread.posts().isEmpty()) {
            throw new SlackFailure(REFUSED, "Slack shows nothing there that somebody wrote");
        }
        threads.given(team, thread, ts);
        return thread;
    }

    /**
     * The last 50 messages of a channel, oldest first, without the answers in their threads.
     *
     * @throws SlackFailure with the reason when they were not read
     */
    public SlackThread history(String team, String channel)
    {
        return ask(Action.HISTORY, team, Optional.of(channel), Optional.empty(), Optional.empty()).thread().orElseThrow(() -> noAnswer(Action.HISTORY));
    }

    /**
     * The channels that the user is in.
     *
     * @throws SlackFailure with the reason when they were not read
     */
    public List<Channel> channels(String team)
    {
        return ask(Action.CHANNELS, team, Optional.empty(), Optional.empty(), Optional.empty()).channels().orElseThrow(() -> noAnswer(Action.CHANNELS));
    }

    /**
     * What Slack calls a place to write in: {@code #release}, or who a conversation is with.
     *
     * @param channel also a person's id, for a conversation that nobody began yet
     * @throws SlackFailure with the reason, also when Slack knows no such place
     */
    public String place(String team, String channel)
    {
        return ask(Action.PLACE, team, Optional.of(channel), Optional.empty(), Optional.empty()).channels().flatMap(found -> found.stream().findFirst()).map(Channel::name)
                .orElseThrow(() -> noAnswer(Action.PLACE));
    }

    /**
     * Posts a message as the user, once.
     *
     * @param threadTs the first message of the thread to answer in; empty to write in the channel itself
     * @param text in Slack's own notation, in which {@code <!channel>} calls everybody
     * @return Slack's link to it
     * @throws SlackFailure with the reason; after {@link Kind#NO_ANSWER} the message may be there all the same
     */
    public String post(String team, String channel, Optional<String> threadTs, String text)
    {
        checkArgument(!text.isBlank() && text.length() <= TEXT, "A message has 1 to %s characters", TEXT);
        return ask(Action.POST, team, Optional.of(channel), threadTs, Optional.of(text)).posted().orElseThrow(() -> noAnswer(Action.POST));
    }

    /** What waits for the window, at the latest after 25 seconds, and at once when something came since that version. */
    public synchronized Snapshot poll(long after)
            throws InterruptedException
    {
        long mine = ++polls;
        polledAt = clock.instant();
        // Whoever polled before this has gone, and would take a message along.
        notifyAll();
        if (after == version && !closed) {
            wait(POLL_MILLIS);
        }
        if (mine != polls) {
            return new Snapshot(after, ImmutableList.of());
        }
        List<Request> requests = open.values().stream().filter(waiting -> !waiting.taken || waiting.request.action() != Action.POST).map(waiting -> waiting.request)
                .collect(toImmutableList());
        open.values().forEach(waiting -> waiting.taken = true);
        return new Snapshot(version, requests);
    }

    /** The window did what was asked, or could not. An answer that nobody waits for any more is dropped. */
    public synchronized void complete(String id, Answer answer)
    {
        requireNonNull(answer, "answer is null");
        Optional.ofNullable(open.get(id)).ifPresent(waiting -> {
            waiting.answer = Optional.of(answer);
            notifyAll();
        });
    }

    /** Ends the open poll, and whoever still waits for Slack, before the shutdown starts waiting for them. */
    @EventListener(ContextClosedEvent.class)
    synchronized void close()
    {
        closed = true;
        notifyAll();
    }

    private Answer ask(Action action, String team, Optional<String> channel, Optional<String> ts, Optional<String> text)
    {
        Instant end = clock.instant().plus(action == Action.POST ? POST : READ);
        Waiting waiting = new Waiting(new Request(UUID.randomUUID().toString(), action, team, channel, ts, text, end.toEpochMilli()));
        await(waiting, end);
        Answer answer = waiting.answer.orElseThrow(() -> waiting.taken ? noAnswer(action) : unreachable());
        answer.failure().ifPresent(kind -> {
            throw switch (kind) {
                case UNREACHABLE -> signedOut(group.workspaces().stream().filter(workspace -> workspace.team().equals(team)).findFirst()
                        .flatMap(workspace -> SourceAccess.host(workspace.url())).orElse("this workspace"));
                case REFUSED -> refused(answer.reason());
                case NO_ANSWER -> noAnswer(action);
            };
        });
        return answer;
    }

    /** Waits for the window as long as it can still answer. */
    private synchronized void await(Waiting waiting, Instant end)
    {
        if (closed || !windowOpen()) {
            return;
        }
        if (open.size() >= MOST) {
            throw new SlackFailure(UNREACHABLE, "Slack was not asked: too much waits for it already. Try again in a moment");
        }
        open.put(waiting.request.id(), waiting);
        version++;
        notifyAll();
        try {
            for (long left = millisTo(end); left > 0 && waiting.answer.isEmpty() && !closed; left = millisTo(end)) {
                wait(left);
            }
        }
        catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        }
        finally {
            open.remove(waiting.request.id());
        }
    }

    private long millisTo(Instant end)
    {
        return Duration.between(clock.instant(), end).toMillis();
    }

    /** Whether a window with a Slack page asked for work just now; without one nothing is read or posted. */
    public boolean windowOpen()
    {
        return polledAt.isAfter(clock.instant().minus(THERE));
    }

    private SlackFailure unreachable()
    {
        return new SlackFailure(UNREACHABLE, group.workspaces().isEmpty() ? NO_PAGE : NOT_REACHED + "open a Slack page in Shifting's window");
    }

    private SlackFailure signedOut(String host)
    {
        return new SlackFailure(UNREACHABLE, group.workspaces().isEmpty() ? NO_PAGE : NOT_REACHED + "sign in to " + host + " in a Slack page of Shifting");
    }

    private static SlackFailure refused(Optional<String> reason)
    {
        // Only a word of Slack's own goes into the sentence, not whatever text stands there.
        String word = reason.filter(value -> value.matches("[a-z0-9_]{1,60}")).orElse("unknown_reason");
        // Being asked too much is no word about the thing itself, so a copy that is kept still counts.
        return new SlackFailure(word.equals("ratelimited") ? UNREACHABLE : REFUSED, "Slack says " + SAYS.getOrDefault(word, "no: " + word.replace('_', ' ')));
    }

    private static SlackFailure noAnswer(Action action)
    {
        return new SlackFailure(NO_ANSWER, action == Action.POST ? "Slack did not confirm the message, so it may be there. Look in Slack before you send it again"
                : "Slack gave no answer. Try again in a moment");
    }
}
