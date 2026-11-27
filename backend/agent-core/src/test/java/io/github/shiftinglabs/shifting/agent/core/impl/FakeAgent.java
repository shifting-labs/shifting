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
package io.github.shiftinglabs.shifting.agent.core.impl;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.codej.Agent;
import io.github.shiftinglabs.codej.AgentEvent;
import io.github.shiftinglabs.codej.AgentException;
import io.github.shiftinglabs.codej.AgentStatus;
import io.github.shiftinglabs.codej.Approval;
import io.github.shiftinglabs.codej.Capabilities;
import io.github.shiftinglabs.codej.Decision;
import io.github.shiftinglabs.codej.DeliveryUncertainException;
import io.github.shiftinglabs.codej.Input;
import io.github.shiftinglabs.codej.Limits;
import io.github.shiftinglabs.codej.Model;
import io.github.shiftinglabs.codej.Question;
import io.github.shiftinglabs.codej.Session;
import io.github.shiftinglabs.codej.SessionOptions;
import io.github.shiftinglabs.codej.SessionRef;
import io.github.shiftinglabs.codej.Source;
import io.github.shiftinglabs.codej.Tool;
import io.github.shiftinglabs.codej.Turn;
import io.github.shiftinglabs.codej.TurnOptions;
import io.github.shiftinglabs.codej.TurnResult;
import io.github.shiftinglabs.codej.Usage;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static com.google.common.base.Preconditions.checkState;
import static java.util.Objects.requireNonNull;

/**
 * An agent whose sessions and turns a test drives by hand, as the agent API's are driven by a provider's CLI. Every event reaches the
 * turn's listener on the thread that caused it.
 */
public final class FakeAgent
        implements Agent
{
    public static final Capabilities CAPABILITIES = new Capabilities(true, false, ImmutableSet.of("image/png"));

    private final String provider;
    private final List<Opened> opened = new ArrayList<>();
    private final List<Started> started = new ArrayList<>();
    private final List<FakeSession> sessions = new ArrayList<>();
    private final List<Input> steers = new ArrayList<>();
    private final Set<Path> unconfirmed = ConcurrentHashMap.newKeySet();
    private volatile AgentStatus status = new AgentStatus(AgentStatus.Readiness.READY, Optional.of("1.0"), "Ready", Optional.empty(), CAPABILITIES);
    private volatile List<Model> models = ImmutableList.of();
    private volatile Limits limits = new Limits(Optional.empty(), ImmutableList.of(), Optional.of("No limits"));
    private volatile Runnable beforeStatus = () -> {};
    private int statusChecks;
    private FakeSession current;
    private Optional<RuntimeException> openFailure = Optional.empty();
    private Consumer<Opened> beforeOpen = _ -> {};
    private int interrupts;
    private int closes;
    private Optional<String> rejectedModel = Optional.empty();
    private Optional<RuntimeException> startFailure = Optional.empty();
    private Optional<RuntimeException> steerFailure = Optional.empty();
    private boolean completeNextStart;
    private boolean closeFails;
    private boolean keepsProcess;
    private boolean saves = true;
    private Runnable beforeStart = () -> {};
    private Consumer<FakeTurn> onStart = _ -> {};
    private Runnable beforeSteer = () -> {};
    private Consumer<FakeTurn> beforeInterrupt = _ -> {};

    /**
     * @param provider the provider its conversations belong to, as {@link SessionRef#provider()} names it
     */
    public FakeAgent(String provider)
    {
        this.provider = requireNonNull(provider, "provider is null");
    }

    /** A session the agent opened: what it was given, and the conversation it continues. */
    public record Opened(SessionOptions options, Optional<SessionRef> resumed) {}

    /** A turn a session started: its input and options. */
    public record Started(Input input, TurnOptions options) {}

    @Override
    public AgentStatus status()
    {
        beforeStatus.run();
        synchronized (this) {
            statusChecks++;
            return status;
        }
    }

    public synchronized void status(AgentStatus value)
    {
        status = requireNonNull(value, "value is null");
    }

    public void status(AgentStatus.Readiness readiness, String detail)
    {
        status(new AgentStatus(readiness, Optional.of("1.0"), detail, Optional.empty(), CAPABILITIES));
    }

    public void beforeStatus(Runnable action)
    {
        beforeStatus = requireNonNull(action, "action is null");
    }

    public synchronized int statusChecks()
    {
        return statusChecks;
    }

    @Override
    public List<Model> models()
    {
        return models;
    }

    public void models(List<Model> value)
    {
        models = ImmutableList.copyOf(value);
    }

    @Override
    public Limits limits()
    {
        return limits;
    }

    public void limits(Limits value)
    {
        limits = requireNonNull(value, "value is null");
    }

    @Override
    public synchronized Session startSession(SessionOptions options)
    {
        return open(options, Optional.empty());
    }

    @Override
    public synchronized Session resumeSession(SessionRef ref, SessionOptions options)
    {
        checkState(ref.provider().equals(provider), "This conversation belongs to %s, not %s", ref.provider(), provider);
        return open(options, Optional.of(ref));
    }

    private Session open(SessionOptions options, Optional<SessionRef> resumed)
    {
        // The attempt is recorded even when it fails, as a provider is asked before it refuses.
        Opened attempt = new Opened(options, resumed);
        opened.add(attempt);
        beforeOpen.accept(attempt);
        if (openFailure.isPresent()) {
            RuntimeException failure = openFailure.orElseThrow();
            openFailure = Optional.empty();
            throw failure;
        }
        current = new FakeSession(options, resumed.orElseGet(() -> new SessionRef(provider, "1:session-" + opened.size())));
        sessions.add(current);
        return current;
    }

    @Override
    public Set<Path> unconfirmedDirectories()
    {
        return ImmutableSet.copyOf(unconfirmed);
    }

    /** Lists the directory as one whose process could not be shown stopped, until {@link #confirm(Path)}. */
    public void unconfirmed(Path directory)
    {
        unconfirmed.add(directory);
    }

    public void confirm(Path directory)
    {
        unconfirmed.remove(directory);
    }

    @Override
    public void close()
    {
        FakeSession session;
        synchronized (this) {
            session = current;
        }
        if (session != null) {
            session.close();
        }
    }

    /** Runs as each session opens; throwing refuses it, as a provider refuses a conversation it no longer has. */
    public synchronized void beforeOpen(Consumer<Opened> check)
    {
        beforeOpen = requireNonNull(check, "check is null");
    }

    /** How many sessions were closed. */
    public synchronized int closes()
    {
        return closes;
    }

    /** How often a turn was asked to stop, including a turn that had already ended. */
    public synchronized int interrupts()
    {
        return interrupts;
    }

    public synchronized void failNextOpen(RuntimeException failure)
    {
        openFailure = Optional.of(failure);
    }

    /**
     * Makes the next start fail as the agent API reports it: a turn that ends without starting, unsent, or uncertain for a
     * {@link DeliveryUncertainException}.
     */
    public synchronized void failNextStart(RuntimeException failure)
    {
        startFailure = Optional.of(failure);
    }

    public void failNextStartUncertainly()
    {
        failNextStart(new DeliveryUncertainException("fake start was not acknowledged", null));
    }

    public synchronized void completeNextStart()
    {
        completeNextStart = true;
    }

    /**
     * Makes the next stop of a session's process fail, as the agent API stops it: when a turn ends that leaves no process for the next,
     * or when the session closes. The session's directory is then unconfirmed, and the session takes no more turns.
     */
    public synchronized void failNextClose()
    {
        closeFails = true;
    }

    /** Whether a finished turn leaves its session's process for the next turn. */
    public synchronized void keepProcess(boolean value)
    {
        keepsProcess = value;
    }

    /** Whether a session's conversation is saved, so a later session can continue it. */
    public synchronized void saves(boolean value)
    {
        saves = value;
    }

    public synchronized void beforeStart(Runnable action)
    {
        beforeStart = requireNonNull(action, "action is null");
    }

    /** Runs as each turn starts, once the provider has it, as a script of what the turn does. */
    public synchronized void onStart(Consumer<FakeTurn> script)
    {
        onStart = requireNonNull(script, "script is null");
    }

    public synchronized void beforeSteer(Runnable action)
    {
        beforeSteer = requireNonNull(action, "action is null");
    }

    /** Runs as a running turn is asked to stop, before it ends. */
    public synchronized void beforeInterrupt(Consumer<FakeTurn> action)
    {
        beforeInterrupt = requireNonNull(action, "action is null");
    }

    /** Makes the next steer fail the way the given failure says: refused, or never answered. */
    public synchronized void failNextSteer(RuntimeException failure)
    {
        steerFailure = Optional.of(failure);
    }

    public synchronized List<Opened> opened()
    {
        return ImmutableList.copyOf(opened);
    }

    public synchronized List<Started> started()
    {
        return ImmutableList.copyOf(started);
    }

    /** The sessions the agent opened, in order. */
    public synchronized List<FakeSession> sessions()
    {
        return ImmutableList.copyOf(sessions);
    }

    /** Makes the lane refuse {@code model}, as a DeepSeek key that does not list it does; empty accepts every model. */
    public synchronized void rejectModel(Optional<String> model)
    {
        rejectedModel = model;
    }

    public synchronized boolean accepts(Optional<String> model)
    {
        return model.isEmpty() || !model.equals(rejectedModel);
    }

    public synchronized List<Input> steers()
    {
        return ImmutableList.copyOf(steers);
    }

    /** The turn running now, which the test finishes. */
    public synchronized FakeTurn turn()
    {
        checkState(current != null && current.running != null && !current.running.result.isDone(), "no fake turn is running");
        return current.running;
    }

    /** Answers the running turn and completes it. */
    public void complete(String answer)
    {
        turn().complete(answer);
    }

    /** A session of the fake agent. */
    public final class FakeSession
            implements Session
    {
        private final SessionOptions options;
        private final SessionRef ref;
        private FakeTurn running;
        private boolean closed;
        /** Whether a process runs for the session: from its opening, or its next turn, until a stop shows it ended. */
        private boolean alive = true;
        /** Whether a stop of its process failed, which a later close tries again. */
        private boolean unstopped;

        private FakeSession(SessionOptions options, SessionRef ref)
        {
            this.options = options;
            this.ref = ref;
        }

        @Override
        public Optional<SessionRef> ref()
        {
            synchronized (FakeAgent.this) {
                return saves ? Optional.of(ref) : Optional.empty();
            }
        }

        @Override
        public Turn start(Input input, TurnOptions turnOptions, Consumer<AgentEvent> listener)
        {
            Runnable before;
            Optional<RuntimeException> failure;
            FakeTurn refused = new FakeTurn(this, input, listener);
            synchronized (FakeAgent.this) {
                checkState(!closed, "fake session is closed");
                checkState(!unstopped, "The session's process could not be shown to have stopped, so it takes no more turns");
                checkState(running == null || running.result.isDone(), "a fake turn is already running");
                failure = startFailure;
                startFailure = Optional.empty();
                if (failure.isPresent()) {
                    running = refused;
                }
                before = beforeStart;
            }
            if (failure.isPresent()) {
                TurnResult.Failure kind = failure.orElseThrow() instanceof DeliveryUncertainException ? TurnResult.Failure.DELIVERY_UNCERTAIN : TurnResult.Failure.NOT_SENT;
                refused.result.complete(new TurnResult.Failed(kind, failure.orElseThrow().getMessage(), false, Duration.ZERO));
                return refused;
            }
            before.run();
            Consumer<FakeTurn> after;
            boolean completeAtOnce;
            FakeTurn turn;
            synchronized (FakeAgent.this) {
                started.add(new Started(input, turnOptions));
                alive = true;
                turn = new FakeTurn(this, input, listener);
                running = turn;
                after = onStart;
                completeAtOnce = completeNextStart;
                completeNextStart = false;
            }
            turn.emit(new AgentEvent.Started(Source.root()));
            after.accept(turn);
            if (completeAtOnce) {
                turn.complete("immediate response");
            }
            return turn;
        }

        @Override
        public boolean keepsProcess()
        {
            synchronized (FakeAgent.this) {
                return keepsProcess && alive && !unstopped && !closed && running != null && running.result.isDone();
            }
        }

        @Override
        public void close()
        {
            FakeTurn turn;
            boolean earlier;
            synchronized (FakeAgent.this) {
                closed = true;
                closes++;
                turn = running;
                earlier = unstopped;
            }
            if (turn != null) {
                turn.end(new TurnResult.Interrupted(Duration.ZERO), false);
            }
            boolean stopped;
            synchronized (FakeAgent.this) {
                // The running turn's own stop just failed, so this close was that attempt; a later close tries again.
                stopped = !(unstopped && !earlier) && stop();
            }
            if (!stopped) {
                throw new AgentException("The session's process could not be shown to have exited");
            }
            unconfirmed.remove(options.workingDirectory());
        }

        /** Stops the session's process, under the agent's lock; a failed stop leaves the directory unconfirmed. */
        private boolean stop()
        {
            if (!alive) {
                return true;
            }
            if (closeFails) {
                closeFails = false;
                unstopped = true;
                unconfirmed.add(options.workingDirectory());
                return false;
            }
            alive = false;
            unstopped = false;
            return true;
        }

        public SessionOptions options()
        {
            return options;
        }

        /** The conversation this session continues, or the new one it began. */
        public SessionRef reference()
        {
            return ref;
        }
    }

    /** A turn of a fake session. */
    public final class FakeTurn
            implements Turn
    {
        private final FakeSession session;
        private final Input input;
        private final Consumer<AgentEvent> listener;
        private final CompletableFuture<TurnResult> result = new CompletableFuture<>();
        private int events;

        private FakeTurn(FakeSession session, Input input, Consumer<AgentEvent> listener)
        {
            this.session = session;
            this.input = input;
            this.listener = listener;
        }

        @Override
        public CompletionStage<TurnResult> result()
        {
            return result;
        }

        @Override
        public TurnResult await()
                throws InterruptedException
        {
            try {
                return result.get();
            }
            catch (ExecutionException impossible) {
                throw new IllegalStateException("A fake turn's result never fails", impossible);
            }
        }

        @Override
        public void steer(Input input)
        {
            Runnable before;
            synchronized (FakeAgent.this) {
                before = beforeSteer;
            }
            before.run();
            synchronized (FakeAgent.this) {
                checkState(!result.isDone(), "fake turn has ended");
                if (steerFailure.isPresent()) {
                    RuntimeException failure = steerFailure.orElseThrow();
                    steerFailure = Optional.empty();
                    throw failure;
                }
                steers.add(input);
            }
        }

        @Override
        public CompletionStage<TurnResult> interrupt()
        {
            synchronized (FakeAgent.this) {
                interrupts++;
            }
            if (!result.isDone()) {
                Consumer<FakeTurn> before;
                synchronized (FakeAgent.this) {
                    before = beforeInterrupt;
                }
                before.accept(this);
                end(new TurnResult.Interrupted(Duration.ZERO), false);
            }
            return result;
        }

        /** Delivers {@code event}; a listener that fails is passed over, as the agent API logs it and carries on. */
        public void emit(AgentEvent event)
        {
            try {
                listener.accept(event);
            }
            catch (RuntimeException ignored) {
                // The agent API logs a failed listener; the turn goes on.
            }
        }

        /** Says {@code text} as the turn's answer, without ending it. */
        public void say(String text)
        {
            emit(new AgentEvent.Message(Source.root(), "message-" + ++events, AgentEvent.MessageKind.ANSWER, text));
        }

        /** Calls one of the session's tools, as the model would. */
        public String call(String tool, String arguments)
                throws Exception
        {
            Tool found = session.options.tools().stream().filter(value -> value.name().equals(tool)).findFirst()
                    .orElseThrow(() -> new IllegalStateException("The session has no tool " + tool));
            return found.call(arguments);
        }

        /** Asks the session's approval handler, as the provider would before an action, for as long as the session waits. */
        public CompletionStage<Decision> ask(Approval approval)
        {
            return ask(approval, session.options.approvalTimeout());
        }

        /**
         * Asks the session's approval handler, as the agent API does: past {@code timeout}, or when the handler fails, the answer is a
         * denial, and an answer that ends without the handler's cancels the handler's own.
         */
        public CompletionStage<Decision> ask(Approval approval, Duration timeout)
        {
            return heard(() -> session.options.approvals().decide(approval), timeout, Decision.DENY);
        }

        /** As the agent API asks: a closed session's turns are over, so its late requests ask nobody. */
        private <T> CompletionStage<T> heard(Supplier<CompletionStage<T>> handler, Duration timeout, T unanswered)
        {
            synchronized (FakeAgent.this) {
                if (session.closed) {
                    return CompletableFuture.completedFuture(unanswered);
                }
            }
            return asked(handler, timeout, unanswered);
        }

        public CompletionStage<Map<String, List<String>>> question(Question question)
        {
            return question(question, session.options.approvalTimeout());
        }

        /** Asks the session's question handler, as {@link #ask(Approval, Duration)} asks the approval handler; unanswered, it has no answers. */
        public CompletionStage<Map<String, List<String>>> question(Question question, Duration timeout)
        {
            return heard(() -> session.options.questions().orElseThrow().answer(question), timeout, ImmutableMap.of());
        }

        private static <T> CompletionStage<T> asked(Supplier<CompletionStage<T>> handler, Duration timeout, T unanswered)
        {
            CompletableFuture<T> heard = new CompletableFuture<>();
            CompletableFuture<T> asked;
            try {
                asked = handler.get().toCompletableFuture();
            }
            catch (RuntimeException failure) {
                return CompletableFuture.completedFuture(unanswered);
            }
            AtomicBoolean expired = new AtomicBoolean();
            asked.whenComplete((value, failure) -> {
                if (!expired.get()) {
                    heard.complete(failure == null && value != null ? value : unanswered);
                }
            });
            heard.whenComplete((_, _) -> asked.cancel(false));
            // Past the wait, the handler's stage is withdrawn before the agent hears nobody answered: the agent API's answer reaches
            // the provider's process, which takes longer than this fake's own script does.
            CompletableFuture.delayedExecutor(timeout.toMillis(), TimeUnit.MILLISECONDS).execute(() -> {
                expired.set(true);
                asked.cancel(false);
                heard.complete(unanswered);
            });
            return heard;
        }

        public void complete(String answer)
        {
            say(answer);
            finish(new TurnResult.Completed(answer, new Usage(0, 0, 0, Optional.empty()), Duration.ZERO));
        }

        public void fail(TurnResult.Failure failure, String message, boolean retryable)
        {
            finish(new TurnResult.Failed(failure, message, retryable, Duration.ZERO));
        }

        /** Ends the turn as {@code result}; a turn ends once. */
        public void finish(TurnResult value)
        {
            checkState(end(value, false), "fake turn has already ended");
        }

        /** As {@link #finish}, for a provider that could not show the turn's work stopped: the agent stops the process even if it kept it. */
        public void finishUnquiet(TurnResult value)
        {
            checkState(end(value, true), "fake turn has already ended");
        }

        /** As the agent API ends a turn: a process the next turn will not reuse is stopped before the result comes. */
        private boolean end(TurnResult value, boolean unquiet)
        {
            synchronized (FakeAgent.this) {
                if (result.isDone()) {
                    return false;
                }
                if (unquiet || !keepsProcess) {
                    session.stop();
                }
            }
            return result.complete(value);
        }

        public FakeSession session()
        {
            return session;
        }

        /** What the turn was started with. */
        public Input input()
        {
            return input;
        }
    }
}
