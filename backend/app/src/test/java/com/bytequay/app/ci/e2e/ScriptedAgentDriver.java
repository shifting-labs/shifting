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
package com.bytequay.app.ci.e2e;

import com.bytequay.agent.Tool;
import com.bytequay.agent.core.DevelopmentResultTool;
import com.bytequay.agent.spi.AgentAttachment;
import com.bytequay.agent.spi.AgentCapabilities;
import com.bytequay.agent.spi.AgentDriver;
import com.bytequay.agent.spi.AgentEventSink;
import com.bytequay.agent.spi.AgentLaneId;
import com.bytequay.agent.spi.AgentPermissionPolicy;
import com.bytequay.agent.spi.AgentProviderStatus;
import com.bytequay.agent.spi.AgentSession;
import com.bytequay.agent.spi.AgentSessionContext;
import com.bytequay.agent.spi.AgentSessionRef;
import com.bytequay.agent.spi.AgentTurnCommand;
import com.bytequay.agent.spi.AgentTurnResult;
import com.bytequay.agent.spi.DevelopmentLearningCommit;
import com.bytequay.agent.spi.DevelopmentLearningSummary;
import com.bytequay.agent.spi.DevelopmentResultBridge;
import com.bytequay.agent.spi.DevelopmentResultReport;
import com.bytequay.agent.spi.ProviderAgentEvent;
import com.bytequay.agent.spi.ProviderAgentEventSource;
import com.bytequay.agent.spi.ProviderTurnRef;
import com.bytequay.agent.spi.ProviderUsageSample;
import com.bytequay.agent.spi.RunningTurn;
import com.bytequay.core.domain.PullRequestRef;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import static com.google.common.base.Ascii.truncate;
import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkState;
import static java.util.Objects.requireNonNull;

final class ScriptedAgentDriver
        implements AgentDriver
{
    static final AgentLaneId LANE = new AgentLaneId("ci-e2e");

    private final Map<String, AgentScript> scripts = new HashMap<>();
    /** A turn left running, by its pull request: one turn runs in a pull request's checkout at a time. */
    private static final String CI_MEMORY_TOOL = "read_ci_memory";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final Map<PullRequestRef, CompletableFuture<AgentTurnResult>> pendingTurns = new HashMap<>();
    private final List<TurnCall> turns = new ArrayList<>();
    private final List<MemoryRead> memoryReads = new ArrayList<>();
    private final List<GitAction> gitActions = new ArrayList<>();
    private final List<TurnCall> cancellations = new ArrayList<>();

    synchronized void reset()
    {
        scripts.clear();
        pendingTurns.clear();
        turns.clear();
        memoryReads.clear();
        gitActions.clear();
        cancellations.clear();
    }

    synchronized void bind(PullRequestRef pullRequest)
    {
        requireNonNull(pullRequest, "pullRequest is null");
        scripts.put(remoteUrl(pullRequest), new AgentScript(pullRequest, new ArrayDeque<>()));
    }

    synchronized void enqueueBlocked(PullRequestRef pullRequest)
    {
        AgentScript script = requireScript(pullRequest);
        script.actions().add(AgentAction.blockedAction());
    }

    void complete(PullRequestRef pullRequest, String finalResponse)
    {
        CompletableFuture<AgentTurnResult> completion;
        synchronized (this) {
            completion = pendingTurns.remove(pullRequest);
        }
        checkState(completion != null, "No pending turn for " + pullRequest.fullName());
        completion.complete(new AgentTurnResult(AgentTurnResult.State.COMPLETED, Optional.of(finalResponse), Optional.empty(), Duration.ZERO, true));
    }

    synchronized void enqueueCompleted(PullRequestRef pullRequest, String untrustedFinalResponse, WorktreeAction action)
    {
        AgentScript script = requireScript(pullRequest);
        script.actions().add(AgentAction.completed(untrustedFinalResponse, action, "worktree-action", Optional.empty(), Optional.empty()));
    }

    synchronized void enqueueCompleted(
            PullRequestRef pullRequest,
            String untrustedFinalResponse,
            WorktreeAction action,
            String actionName,
            Optional<String> memoryQuery,
            Optional<String> changedPath)
    {
        AgentScript script = requireScript(pullRequest);
        script.actions().add(AgentAction.completed(untrustedFinalResponse, action, actionName, memoryQuery, changedPath));
    }

    synchronized void enqueueFailed(PullRequestRef pullRequest, AgentTurnResult.State state, String reason)
    {
        AgentScript script = requireScript(pullRequest);
        script.actions().add(AgentAction.failed(state, reason));
    }

    synchronized List<TurnCall> turns()
    {
        return ImmutableList.copyOf(turns);
    }

    synchronized List<TurnCall> cancellations()
    {
        return ImmutableList.copyOf(cancellations);
    }

    synchronized List<MemoryRead> memoryReads()
    {
        return ImmutableList.copyOf(memoryReads);
    }

    synchronized List<GitAction> gitActions()
    {
        return ImmutableList.copyOf(gitActions);
    }

    @Override
    public AgentLaneId id()
    {
        return LANE;
    }

    @Override
    public AgentCapabilities capabilities()
    {
        return new AgentCapabilities(false, false, false, ImmutableSet.of(AgentPermissionPolicy.AUTO, AgentPermissionPolicy.CI_AUTOFIX), ImmutableSet.of("text/plain"));
    }

    @Override
    public AgentProviderStatus probe()
    {
        return new AgentProviderStatus(LANE, AgentProviderStatus.Readiness.READY, Optional.of("test"), "ready", capabilities());
    }

    @Override
    public AgentSession open(AgentSessionContext context, AgentEventSink events)
    {
        requireNonNull(context, "context is null");
        requireNonNull(events, "events is null");
        Path canonical = context.worktree().toAbsolutePath().normalize();
        AgentScript script;
        synchronized (this) {
            script = scripts.get(E2eGitRepository.git(canonical, "config", "--get", "remote.origin.url"));
        }
        checkState(script != null, "No agent script bound to worktree " + canonical);
        AgentSessionRef reference = context.sessionReference().orElseGet(() -> new AgentSessionRef(LANE, 1, "ci-e2e-" + context.taskId()));
        return new ScriptedSession(context, events, script, reference);
    }

    private synchronized StartedAction takeAction(AgentScript script, Path worktree, AgentTurnCommand command, String instructions)
    {
        checkState(!script.actions().isEmpty(), "No agent turn scripted for " + script.pullRequest().fullName());
        AgentAction action = script.actions().removeFirst();
        TurnCall call = new TurnCall(script.pullRequest(), worktree, command.turnId(), truncate(command.message(), 4096, "…"), instructions, command.attachments());
        turns.add(call);
        return new StartedAction(action, call);
    }

    private synchronized void recordCancellation(TurnCall call)
    {
        cancellations.add(call);
    }

    private synchronized void recordMemoryRead(MemoryRead read)
    {
        memoryReads.add(read);
    }

    private synchronized void recordGitAction(GitAction action)
    {
        gitActions.add(action);
    }

    private AgentScript requireScript(PullRequestRef pullRequest)
    {
        requireNonNull(pullRequest, "pullRequest is null");
        AgentScript script = scripts.get(remoteUrl(pullRequest));
        checkState(script != null && script.pullRequest().equals(pullRequest), "No agent script bound for " + pullRequest.fullName());
        return script;
    }

    private static String remoteUrl(PullRequestRef pullRequest)
    {
        return "https://github.com/" + pullRequest.repoFullName() + ".git";
    }

    record TurnCall(PullRequestRef pullRequest, Path worktree, String turnId, String message, String instructions, List<AgentAttachment> attachments)
    {
        TurnCall
        {
            attachments = ImmutableList.copyOf(attachments);
        }
    }

    record MemoryRead(PullRequestRef pullRequest, Optional<String> query, String markdown) {}

    record GitAction(PullRequestRef pullRequest, Path worktree, String name) {}

    private record StartedAction(AgentAction action, TurnCall call) {}

    @FunctionalInterface
    interface WorktreeAction
    {
        void run(Path worktree);
    }

    private final class ScriptedSession
            implements AgentSession
    {
        private final AgentSessionContext context;
        private final AgentEventSink events;
        private final AgentScript script;
        private final AgentSessionRef reference;

        private ScriptedSession(AgentSessionContext context, AgentEventSink events, AgentScript script, AgentSessionRef reference)
        {
            this.context = context;
            this.events = events;
            this.script = script;
            this.reference = reference;
        }

        @Override
        public AgentSessionRef reference()
        {
            return reference;
        }

        private Optional<Tool> optionalTool(String name)
        {
            return context.sessionTools().stream().filter(tool -> tool.name().equals(name)).findFirst();
        }

        private Tool tool(String name)
        {
            return optionalTool(name).orElseThrow(() -> new IllegalStateException("The session has no " + name + " tool"));
        }

        @Override
        public RunningTurn start(AgentTurnCommand command)
        {
            StartedAction started = takeAction(script, context.worktree(), command, context.managedInstructions());
            AgentAction action = started.action();
            TurnCall call = started.call();
            events.emit(new ProviderAgentEvent.Lifecycle(
                    Optional.of("started-" + command.turnId()),
                    ProviderAgentEvent.LifecyclePhase.TURN_STARTED,
                    "Scripted agent turn started"));
            // The agent reaches ByteQuay only through the session's tools, as a provider does.
            action.memoryQuery().ifPresent(query -> recordMemoryRead(new MemoryRead(script.pullRequest(), Optional.of(query),
                    call(tool(CI_MEMORY_TOOL), "{\"query\": " + quoted(query) + "}"))));
            action.action().run(context.worktree());
            if (!action.waitsForCancellation()) {
                recordGitAction(new GitAction(script.pullRequest(), context.worktree(), action.actionName()));
                events.emit(new ProviderAgentEvent.Command(
                        Optional.of("command-" + command.turnId()),
                        action.result().state() == AgentTurnResult.State.COMPLETED
                                ? ProviderAgentEvent.ActivityState.COMPLETED
                                : ProviderAgentEvent.ActivityState.FAILED,
                        ImmutableList.of("ci-e2e", action.actionName()),
                        Optional.empty(),
                        Optional.of(action.result().state() == AgentTurnResult.State.COMPLETED ? 0 : 1),
                        false,
                        ProviderAgentEventSource.item("command-" + command.turnId())));
                action.changedPath().ifPresent(path -> events.emit(new ProviderAgentEvent.FileChange(
                        Optional.of("file-" + command.turnId()),
                        path,
                        ProviderAgentEvent.ChangeKind.MODIFIED,
                        Optional.empty(),
                        ProviderAgentEventSource.root())));
                events.emit(new ProviderAgentEvent.Usage(new ProviderUsageSample(
                        Optional.of("usage-" + command.turnId()),
                        ProviderUsageSample.Semantics.FINAL_FOR_INVOCATION,
                        1,
                        0,
                        1,
                        Optional.empty())));
            }
            if (action.untrustedFinalResponse().isPresent()) {
                events.emit(new ProviderAgentEvent.Message(
                        Optional.of("final-" + command.turnId()),
                        ProviderAgentEvent.MessagePhase.FINAL,
                        action.untrustedFinalResponse().orElseThrow(),
                        ProviderAgentEventSource.root()));
            }
            if (!action.waitsForCancellation()) {
                Optional<Tool> reporting = optionalTool(DevelopmentResultBridge.TOOL_NAME);
                if (reporting.isPresent() && action.result().state() == AgentTurnResult.State.COMPLETED) {
                    // The tool offers a learning summary only on a turn that may write one.
                    Optional<DevelopmentLearningSummary> learningSummary = Optional.of(reporting.orElseThrow())
                            .filter(report -> report.inputSchema().contains("learningSummary"))
                            .map(ignored -> new DevelopmentLearningSummary(
                                    "Summarize the delivered development change.",
                                    ImmutableList.of(new DevelopmentLearningCommit(
                                            E2eGitRepository.git(context.worktree(), "rev-parse", "HEAD"),
                                            E2eGitRepository.git(context.worktree(), "log", "-1", "--format=%s"),
                                            E2eGitRepository.git(context.worktree(), "show", "--format=", "--stat", "--no-ext-diff", "HEAD"))),
                                    Optional.empty(),
                                    "",
                                    ImmutableList.of()));
                    // The report tool's completed root call, carrying the receipt the tool returns for this turn.
                    String receipt = call(reporting.orElseThrow(), arguments(new DevelopmentResultReport(true, Optional.empty(), learningSummary)));
                    events.emit(new ProviderAgentEvent.Tool(
                            Optional.of("report-" + command.turnId()),
                            "bytequay/" + DevelopmentResultBridge.TOOL_NAME,
                            ProviderAgentEvent.ActivityState.COMPLETED,
                            DevelopmentResultBridge.TOOL_NAME,
                            new ProviderAgentEventSource(Optional.empty(), Optional.empty(), Optional.empty(),
                                    Optional.of("ci-e2e-" + command.turnId()), Optional.of("report-" + command.turnId())),
                            Optional.empty(),
                            Optional.empty(),
                            Optional.of(new ProviderAgentEvent.ToolOutput(DevelopmentResultBridge.TOOL_NAME, receipt))));
                }
                events.emit(new ProviderAgentEvent.Lifecycle(Optional.of("finished-" + command.turnId()), lifecycle(action.result().state()), action.result().state().name()));
            }
            CompletableFuture<AgentTurnResult> completion = action.waitsForCancellation() ? new CompletableFuture<>() : CompletableFuture.completedFuture(action.result());
            if (action.waitsForCancellation()) {
                synchronized (ScriptedAgentDriver.this) {
                    pendingTurns.put(script.pullRequest(), completion);
                }
            }
            return new ScriptedRunningTurn(call, completion);
        }

        @Override
        public void close() {}
    }

    private static String call(Tool tool, String arguments)
    {
        try {
            return tool.call(arguments);
        }
        catch (Exception failure) {
            throw new IllegalStateException("The " + tool.name() + " tool failed", failure);
        }
    }

    /** The report as the report tool takes it: the receipt's report is the tool's own argument shape. */
    private static String arguments(DevelopmentResultReport report)
    {
        try {
            return JSON.readTree(DevelopmentResultTool.receipt("", report)).get("report").toString();
        }
        catch (JsonProcessingException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static String quoted(String text)
    {
        try {
            return JSON.writeValueAsString(text);
        }
        catch (JsonProcessingException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private final class ScriptedRunningTurn
            implements RunningTurn
    {
        private final TurnCall call;
        private final CompletableFuture<AgentTurnResult> completion;

        private ScriptedRunningTurn(TurnCall call, CompletableFuture<AgentTurnResult> completion)
        {
            this.call = call;
            this.completion = completion;
        }

        @Override
        public ProviderTurnRef reference()
        {
            return new ProviderTurnRef("ci-e2e-" + call.turnId());
        }

        @Override
        public CompletionStage<AgentTurnResult> completion()
        {
            return completion;
        }

        @Override
        public void cancel()
        {
            recordCancellation(call);
            completion.complete(new AgentTurnResult(AgentTurnResult.State.CANCELLED, Optional.empty(), Optional.of("cancelled by test"), Duration.ZERO, true));
        }
    }

    private record AgentScript(PullRequestRef pullRequest, ArrayDeque<AgentAction> actions) {}

    private record AgentAction(
            Optional<String> untrustedFinalResponse,
            WorktreeAction action,
            AgentTurnResult result,
            boolean waitsForCancellation,
            String actionName,
            Optional<String> memoryQuery,
            Optional<String> changedPath)
    {
        private AgentAction
        {
            requireNonNull(untrustedFinalResponse, "untrustedFinalResponse is null");
            requireNonNull(action, "action is null");
            requireNonNull(result, "result is null");
            requireNonNull(actionName, "actionName is null");
            requireNonNull(memoryQuery, "memoryQuery is null");
            requireNonNull(changedPath, "changedPath is null");
        }

        private static AgentAction blockedAction()
        {
            return new AgentAction(
                    Optional.empty(),
                    ignored -> {},
                    new AgentTurnResult(AgentTurnResult.State.CANCELLED, Optional.empty(), Optional.of("cancelled by test"), Duration.ZERO, true),
                    true,
                    "blocked",
                    Optional.empty(),
                    Optional.empty());
        }

        private static AgentAction completed(String untrustedFinalResponse, WorktreeAction action, String actionName, Optional<String> memoryQuery, Optional<String> changedPath)
        {
            return new AgentAction(
                    Optional.of(untrustedFinalResponse),
                    action,
                    new AgentTurnResult(AgentTurnResult.State.COMPLETED, Optional.of(untrustedFinalResponse), Optional.empty(), Duration.ZERO, true),
                    false,
                    actionName,
                    memoryQuery,
                    changedPath);
        }

        private static AgentAction failed(AgentTurnResult.State state, String reason)
        {
            checkArgument(state == AgentTurnResult.State.FAILED || state == AgentTurnResult.State.INTERRUPTED, "Failed action state must be FAILED or INTERRUPTED");
            return new AgentAction(
                    Optional.empty(),
                    ignored -> {},
                    new AgentTurnResult(state, Optional.empty(), Optional.of(reason), Duration.ZERO, true),
                    false,
                    state.name().toLowerCase(Locale.ROOT),
                    Optional.empty(),
                    Optional.empty());
        }
    }

    private static ProviderAgentEvent.LifecyclePhase lifecycle(AgentTurnResult.State state)
    {
        return state == AgentTurnResult.State.COMPLETED ? ProviderAgentEvent.LifecyclePhase.TURN_COMPLETED : ProviderAgentEvent.LifecyclePhase.INTERRUPTED;
    }
}
