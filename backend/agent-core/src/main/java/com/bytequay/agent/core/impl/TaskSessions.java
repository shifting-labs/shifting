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
package com.bytequay.agent.core.impl;

import com.bytequay.agent.core.AgentLanes;
import com.bytequay.agent.core.AgentSetup;
import com.bytequay.agent.core.ApiApprovals;
import com.bytequay.agent.core.SessionRefs;
import com.bytequay.agent.spi.AgentApprovalHandler;
import com.bytequay.agent.spi.AgentAttachment;
import com.bytequay.agent.spi.AgentDeliveryUncertainException;
import com.bytequay.agent.spi.AgentLaneId;
import com.bytequay.agent.spi.AgentPermissionScope;
import com.bytequay.agent.spi.AgentSessionContext;
import com.bytequay.agent.spi.AgentSessionRef;
import com.bytequay.agent.spi.AgentTurnCommand;
import com.bytequay.agent.spi.AgentTurnFailureKind;
import com.bytequay.agent.spi.AgentTurnInput;
import com.bytequay.agent.spi.AgentTurnResult;
import com.bytequay.agent.spi.AgentUnavailableException;
import com.bytequay.agent.spi.ProviderApprovalDecision;
import com.bytequay.agent.spi.ProviderApprovalRequest;
import com.bytequay.agent.spi.ProviderTurnRef;
import com.bytequay.agent.spi.RunningTurn;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.codej.Access;
import io.github.shiftinglabs.codej.Agent;
import io.github.shiftinglabs.codej.AgentEvent;
import io.github.shiftinglabs.codej.AgentException;
import io.github.shiftinglabs.codej.ApprovalHandler;
import io.github.shiftinglabs.codej.DeliveryUncertainException;
import io.github.shiftinglabs.codej.Input;
import io.github.shiftinglabs.codej.QuestionHandler;
import io.github.shiftinglabs.codej.Session;
import io.github.shiftinglabs.codej.SessionOptions;
import io.github.shiftinglabs.codej.Tool;
import io.github.shiftinglabs.codej.Turn;
import io.github.shiftinglabs.codej.TurnOptions;
import io.github.shiftinglabs.codej.TurnResult;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

/**
 * Task turns on the agent API. The turn service keeps planning a session as it always has, as an {@link AgentSessionContext}; this turns
 * that plan into the API's session options, opens and reuses the task's session, and starts its turns.
 */
public final class TaskSessions
{
    private TaskSessions() {}

    /**
     * What a task's session runs with, and the key a later turn compares to tell whether it may run on the same session.
     */
    public record SessionPlan(SessionOptions options, AgentSetup setup, Key key) {}

    /** What a session was opened with, apart from the handlers, which find the task's turn when they are called. */
    public record Key(Path worktree, AgentPermissionScope scope, boolean asksUser, String instructions, List<String> tools) {}

    static SessionPlan plan(AgentSessionContext context, Map<String, String> environment)
    {
        AgentPermissionScope scope = context.scope();
        List<Tool> tools = ImmutableList.<Tool>builder()
                .addAll(context.sessionTools())
                .addAll(context.codeQueries().map(bridge -> bridge.tool()).stream().iterator())
                .build();
        String instructions = Stream.of(Optional.of(scope.standingInstructions()), Optional.of(context.managedInstructions()),
                        context.codeQueries().map(bridge -> bridge.instruction()))
                .flatMap(Optional::stream)
                .filter(text -> !text.isBlank())
                .collect(joining("\n\n"));
        SessionOptions.Builder options = SessionOptions.in(context.worktree())
                .access(switch (context.access()) {
                    case FULL -> Access.WORKSPACE_WRITE;
                    case READ_ONLY, REVIEW_READ_ONLY -> Access.READ_ONLY;
                    case TOOLS_ONLY, TEXT_ONLY -> Access.TOOLS_ONLY;
                })
                .approvals(approvals(context.approvals()))
                .approvalTimeout(AgentApprovalHandler.WAIT);
        // The session opens with the first turn's model, so that turn runs in the process it opened.
        context.model().ifPresent(options::model);
        context.effort().ifPresent(options::effort);
        if (!instructions.isEmpty()) {
            options.instructions(instructions);
        }
        tools.forEach(options::tool);
        if (context.asksUser()) {
            options.questions(questions(context.approvals()));
        }
        if (scope.network()) {
            options.allowNetwork();
        }
        if (scope.webSearch()) {
            options.allowWebSearch();
        }
        if (scope.commits()) {
            options.allowCommits();
        }
        if (scope.noSubagents()) {
            options.noSubagents();
        }
        else if (scope.readOnlySubagents()) {
            options.readOnlySubagents();
        }
        if (scope.approveEveryCommand()) {
            options.approveEveryCommand();
        }
        if (scope.approveEveryEdit()) {
            options.approveEveryEdit();
        }
        if (scope.fixedSandbox()) {
            options.fixedSandbox();
        }
        scope.writableRoots().forEach(options::writableRoot);
        scope.deniedCommands().forEach(options::denyCommand);
        scope.deniedReads(environment).forEach(path -> options.denyRead(expanded(path, environment)));
        AgentSetup setup = new AgentSetup(scope.unsandboxedCommands(), scope.unixSockets(), scope.reviewerContext(), scope.reviewerRules(), scope.reviewSandboxedCommands());
        Key key = new Key(context.worktree(), scope, context.asksUser(), instructions,
                tools.stream().map(tool -> tool.name() + "\n" + tool.subagents() + "\n" + tool.description() + "\n" + tool.inputSchema()).collect(toImmutableList()));
        return new SessionPlan(options.build(), setup, key);
    }

    /** ByteQuay's deny lists name home folders as {@code ~}; the agent API takes absolute paths. */
    private static Path expanded(String path, Map<String, String> environment)
    {
        if (!path.equals("~") && !path.startsWith("~/")) {
            return Path.of(path);
        }
        String home = Optional.ofNullable(environment.get("HOME")).filter(value -> !value.isBlank()).orElseGet(() -> System.getProperty("user.home"));
        return Path.of(home + path.substring(1));
    }

    /** Asks ByteQuay's handler, whose stage is withdrawn when the agent stops waiting. */
    private static ApprovalHandler approvals(AgentApprovalHandler handler)
    {
        return approval -> asked(handler, ApiApprovals.request(approval, Instant.now()), ApiApprovals::decision);
    }

    private static QuestionHandler questions(AgentApprovalHandler handler)
    {
        return question -> asked(handler, ApiApprovals.question(question, Instant.now()), ApiApprovals::answers);
    }

    private static <T> CompletionStage<T> asked(AgentApprovalHandler handler, ProviderApprovalRequest request,
            Function<ProviderApprovalDecision, T> answer)
    {
        CompletableFuture<ProviderApprovalDecision> asked = handler.request(request, AgentApprovalHandler.WAIT).toCompletableFuture();
        CompletableFuture<T> answered = asked.thenApply(answer);
        answered.whenComplete((_, failure) -> {
            if (failure instanceof CancellationException) {
                asked.cancel(false);
            }
        });
        return answered;
    }

    static TaskSession open(AgentLanes lanes, AgentLaneId lane, SessionPlan plan, Optional<AgentSessionRef> resume, boolean reusable)
    {
        Agent agent = lanes.require(lane, plan.setup());
        try {
            Session session = resume.isPresent() ? agent.resumeSession(SessionRefs.api(resume.orElseThrow()), plan.options()) : agent.startSession(plan.options());
            return new TaskSession(session, agent, lane, lanes, plan.key(), reusable);
        }
        catch (AgentException failure) {
            throw new AgentUnavailableException(failure.getMessage(), failure);
        }
    }

    /**
     * Starts a turn and waits, as a provider's own start did, until the provider has it.
     *
     * @throws AgentUnavailableException when the provider never had the turn
     * @throws AgentDeliveryUncertainException when it may or may not have
     */
    static RunningTurn start(TaskSession session, AgentTurnCommand command, Consumer<AgentEvent> listener)
    {
        CompletableFuture<Void> started = new CompletableFuture<>();
        TurnOptions options = TurnOptions.defaults();
        options = command.model().map(options::withModel).orElse(options);
        options = command.effort().map(options::withEffort).orElse(options);
        options = command.serviceTier().map(options::withServiceTier).orElse(options);
        if (!command.maximumRuntime().isZero()) {
            options = options.withTimeLimit(command.maximumRuntime());
        }
        Turn turn;
        try {
            turn = session.session().start(input(command.message(), command.attachments()), options, event -> {
                if (event instanceof AgentEvent.Started) {
                    started.complete(null);
                }
                listener.accept(event);
            });
        }
        catch (IllegalStateException | IllegalArgumentException refused) {
            throw new AgentUnavailableException(refused.getMessage(), refused);
        }
        CompletableFuture<TurnResult> result = turn.result().toCompletableFuture();
        try {
            CompletableFuture.anyOf(started, result).get();
        }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            turn.interrupt();
            throw new AgentDeliveryUncertainException("Interrupted while the provider took the turn", interrupted);
        }
        catch (ExecutionException impossible) {
            throw new IllegalStateException("A turn's result never fails", impossible);
        }
        if (!started.isDone()) {
            TurnResult ended = result.join();
            String reason = ended instanceof TurnResult.Failed failed ? failed.message() : "The provider did not take the turn";
            if (ended instanceof TurnResult.Failed failed && failed.failure() == TurnResult.Failure.DELIVERY_UNCERTAIN) {
                throw new AgentDeliveryUncertainException(reason, new IllegalStateException(reason));
            }
            throw new AgentUnavailableException(reason);
        }
        return new ApiTurn(new ProviderTurnRef(command.turnId()), turn, session);
    }

    /**
     * ByteQuay's result for an API turn. The agent API reports a result once the turn's process has stopped, or once it could not show
     * it stopped, when it leaves the working directory unconfirmed.
     */
    static AgentTurnResult result(TurnResult result, boolean cancelled, boolean quiescent)
    {
        return switch (result) {
            case TurnResult.Completed completed -> new AgentTurnResult(AgentTurnResult.State.COMPLETED, Optional.of(completed.finalText()).filter(text -> !text.isBlank()),
                    Optional.empty(), completed.elapsed(), quiescent);
            case TurnResult.Interrupted interrupted -> new AgentTurnResult(cancelled ? AgentTurnResult.State.CANCELLED : AgentTurnResult.State.INTERRUPTED,
                    Optional.empty(), Optional.of("Stopped"), interrupted.elapsed(), quiescent);
            case TurnResult.Failed failed -> new AgentTurnResult(
                    failed.failure() == TurnResult.Failure.DELIVERY_UNCERTAIN ? AgentTurnResult.State.INTERRUPTED : AgentTurnResult.State.FAILED,
                    Optional.empty(),
                    Optional.of(failed.message()).filter(text -> !text.isBlank()).or(() -> Optional.of("The turn failed")),
                    failed.elapsed(),
                    quiescent,
                    failed.failure() == TurnResult.Failure.SIGN_IN_REQUIRED ? Optional.of(AgentTurnFailureKind.AUTHENTICATION_REQUIRED) : Optional.empty(),
                    failed.retryable() && failed.failure() != TurnResult.Failure.DELIVERY_UNCERTAIN);
        };
    }

    private static Input input(String message, List<AgentAttachment> attachments)
    {
        Input input = Input.text(message);
        for (AgentAttachment attachment : attachments) {
            input = input.withAttachment(attachment.path(), attachment.mediaType());
        }
        return input;
    }

    /** A task's open session, with what it was opened with. */
    public static class TaskSession
    {
        private final Session session;
        private final Agent agent;
        private final AgentLaneId lane;
        private final AgentLanes lanes;
        private final Key key;
        private volatile boolean reusable;

        TaskSession(Session session, Agent agent, AgentLaneId lane, AgentLanes lanes, Key key, boolean reusable)
        {
            this.session = requireNonNull(session, "session is null");
            this.agent = requireNonNull(agent, "agent is null");
            this.lane = requireNonNull(lane, "lane is null");
            this.lanes = requireNonNull(lanes, "lanes is null");
            this.key = requireNonNull(key, "key is null");
            this.reusable = reusable;
        }

        public Session session()
        {
            return session;
        }

        public Key key()
        {
            return key;
        }

        /** Whether it keeps a process for the task's next turn, which owns the working copy until the session closes. */
        public boolean retained()
        {
            return reusable && session.keepsProcess();
        }

        /** Whether the agent keeps a process for a next turn this session no longer takes. */
        boolean keepsUnwantedProcess()
        {
            return !reusable && session.keepsProcess();
        }

        /** It takes no other turn, as when its turn handed the work on for delivery. */
        public void preventReuse()
        {
            reusable = false;
        }

        /** The conversation ByteQuay saves, once the provider has saved it. */
        public Optional<AgentSessionRef> reference()
        {
            return session.ref().map(ref -> SessionRefs.saved(lane, ref));
        }

        /**
         * Stops the session's process.
         *
         * @throws AgentException when it could not be shown to have stopped
         */
        public void close()
        {
            try {
                session.close();
            }
            catch (AgentException failure) {
                throw new AgentUnavailableException(failure.getMessage(), failure);
            }
        }

        /** Whether the agent showed that the processes working in this session's worktree stopped. */
        boolean quiescent()
        {
            return !agent.unconfirmedDirectories().contains(key.worktree());
        }
    }

    /** An API turn as the turn service watches one. */
    private static final class ApiTurn
            implements RunningTurn
    {
        private final ProviderTurnRef reference;
        private final Turn turn;
        private final TaskSession session;
        private volatile boolean cancelled;

        private ApiTurn(ProviderTurnRef reference, Turn turn, TaskSession session)
        {
            this.reference = reference;
            this.turn = turn;
            this.session = session;
        }

        @Override
        public ProviderTurnRef reference()
        {
            return reference;
        }

        @Override
        public CompletionStage<AgentTurnResult> completion()
        {
            // Only ByteQuay's own stop is a cancellation; a closed session interrupts the turn.
            return turn.result().thenApply(result -> result(result, cancelled, session.quiescent()));
        }

        @Override
        public void steer(AgentTurnInput input)
        {
            try {
                turn.steer(TaskSessions.input(input.message(), input.attachments()));
            }
            catch (DeliveryUncertainException uncertain) {
                throw new AgentDeliveryUncertainException(uncertain.getMessage(), uncertain);
            }
            catch (AgentException | IllegalStateException | UnsupportedOperationException refused) {
                throw new AgentUnavailableException(refused.getMessage(), refused);
            }
        }

        @Override
        public void cancel()
        {
            cancelled = true;
            turn.interrupt();
        }
    }
}
