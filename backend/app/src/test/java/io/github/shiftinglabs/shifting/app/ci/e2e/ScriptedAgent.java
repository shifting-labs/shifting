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
package io.github.shiftinglabs.shifting.app.ci.e2e;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.codej.AgentEvent;
import io.github.shiftinglabs.codej.AgentStatus;
import io.github.shiftinglabs.codej.Capabilities;
import io.github.shiftinglabs.codej.Input;
import io.github.shiftinglabs.codej.SessionOptions;
import io.github.shiftinglabs.codej.Source;
import io.github.shiftinglabs.codej.TurnResult;
import io.github.shiftinglabs.codej.Usage;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentResultTool;
import io.github.shiftinglabs.shifting.agent.core.impl.FakeAgent;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentLearningCommit;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentLearningSummary;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultBridge;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultReport;
import io.github.shiftinglabs.shifting.app.agent.runtime.CliLane;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static com.google.common.base.Ascii.truncate;
import static com.google.common.base.Preconditions.checkState;
import static java.util.Objects.requireNonNull;

/** The CI repair tests' agent: each pull request's turns follow the script the test enqueued for it, in its own checkout. */
final class ScriptedAgent
{
    static final AgentLaneId LANE = new AgentLaneId("ci-e2e");

    private static final String CI_MEMORY_TOOL = "read_ci_memory";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final FakeAgent agent = new FakeAgent("codex");
    private final Map<String, AgentScript> scripts = new HashMap<>();
    /** A turn left running, by its pull request: one turn runs in a pull request's checkout at a time. */
    private final Map<PullRequestRef, FakeAgent.FakeTurn> pendingTurns = new HashMap<>();
    private final Map<FakeAgent.FakeTurn, TurnCall> calls = new ConcurrentHashMap<>();
    private final List<TurnCall> turns = new ArrayList<>();
    private final List<MemoryRead> memoryReads = new ArrayList<>();
    private final List<GitAction> gitActions = new ArrayList<>();
    private final List<TurnCall> cancellations = new ArrayList<>();

    ScriptedAgent()
    {
        agent.status(new AgentStatus(AgentStatus.Readiness.READY, Optional.of("test"), "ready", Optional.empty(), new Capabilities(false, false, ImmutableSet.of("text/plain"))));
        agent.onStart(this::run);
        agent.beforeInterrupt(turn -> Optional.ofNullable(calls.get(turn)).ifPresent(this::recordCancellation));
    }

    /** The lane the app runs this agent on. */
    CliLane lane()
    {
        return new CliLane(LANE, LANE.value(), _ -> agent);
    }

    synchronized void reset()
    {
        scripts.clear();
        pendingTurns.clear();
        calls.clear();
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
        requireScript(pullRequest).actions().add(AgentAction.blockedAction());
    }

    void complete(PullRequestRef pullRequest, String finalResponse)
    {
        FakeAgent.FakeTurn turn;
        synchronized (this) {
            turn = pendingTurns.remove(pullRequest);
        }
        checkState(turn != null, "No pending turn for " + pullRequest.fullName());
        turn.result().toCompletableFuture().complete(completed(finalResponse));
    }

    synchronized void enqueueCompleted(PullRequestRef pullRequest, String untrustedFinalResponse, WorktreeAction action)
    {
        requireScript(pullRequest).actions().add(AgentAction.completed(untrustedFinalResponse, action, "worktree-action", Optional.empty(), Optional.empty()));
    }

    synchronized void enqueueCompleted(
            PullRequestRef pullRequest,
            String untrustedFinalResponse,
            WorktreeAction action,
            String actionName,
            Optional<String> memoryQuery,
            Optional<String> changedPath)
    {
        requireScript(pullRequest).actions().add(AgentAction.completed(untrustedFinalResponse, action, actionName, memoryQuery, changedPath));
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

    private void run(FakeAgent.FakeTurn turn)
    {
        SessionOptions options = turn.session().options();
        Path worktree = options.workingDirectory();
        AgentScript script;
        synchronized (this) {
            script = scripts.get(E2eGitRepository.git(worktree.toAbsolutePath().normalize(), "config", "--get", "remote.origin.url"));
        }
        checkState(script != null, "No agent script bound to worktree " + worktree);
        StartedAction started = takeAction(script, worktree, turn.input(), options.instructions().orElse(""));
        AgentAction action = started.action();
        calls.put(turn, started.call());
        // The agent reaches ByteQuay only through the session's tools, as a provider does.
        action.memoryQuery().ifPresent(query -> recordMemoryRead(new MemoryRead(script.pullRequest(), Optional.of(query),
                call(turn, CI_MEMORY_TOOL, "{\"query\": " + quoted(query) + "}"))));
        action.action().run(worktree);
        boolean succeeded = action.result() instanceof TurnResult.Completed;
        if (!action.waitsForCancellation()) {
            recordGitAction(new GitAction(script.pullRequest(), worktree, action.actionName()));
            turn.emit(new AgentEvent.Command(Source.root(), "command-" + UUID.randomUUID(), "ci-e2e " + action.actionName(),
                    succeeded ? AgentEvent.Activity.COMPLETED : AgentEvent.Activity.FAILED, "", false, OptionalInt.of(succeeded ? 0 : 1), Optional.empty(),
                    ImmutableList.of(), Optional.empty(), false, Optional.empty()));
            action.changedPath().ifPresent(path -> turn.emit(new AgentEvent.FileChange(Source.root(), "file-" + UUID.randomUUID(), Path.of(path),
                    AgentEvent.Change.MODIFIED, Optional.empty())));
            turn.emit(new AgentEvent.UsageUpdate(Source.root(), new Usage(1, 0, 1, Optional.empty())));
        }
        action.untrustedFinalResponse().ifPresent(response -> turn.emit(new AgentEvent.Message(Source.root(), "final-" + UUID.randomUUID(),
                AgentEvent.MessageKind.ANSWER, response)));
        if (action.waitsForCancellation()) {
            synchronized (this) {
                pendingTurns.put(script.pullRequest(), turn);
            }
            return;
        }
        Optional<String> reporting = options.tools().stream().filter(tool -> tool.name().equals(DevelopmentResultBridge.TOOL_NAME))
                .map(tool -> tool.inputSchema()).findFirst();
        if (reporting.isPresent() && succeeded) {
            // The tool offers a learning summary only on a turn that may write one.
            Optional<DevelopmentLearningSummary> learningSummary = reporting.filter(schema -> schema.contains("learningSummary"))
                    .map(ignored -> new DevelopmentLearningSummary(
                            "Summarize the delivered development change.",
                            ImmutableList.of(new DevelopmentLearningCommit(
                                    E2eGitRepository.git(worktree, "rev-parse", "HEAD"),
                                    E2eGitRepository.git(worktree, "log", "-1", "--format=%s"),
                                    E2eGitRepository.git(worktree, "show", "--format=", "--stat", "--no-ext-diff", "HEAD"))),
                            Optional.empty(),
                            "",
                            ImmutableList.of()));
            // The report tool's completed root call, named as a provider names a ByteQuay tool, with the receipt the tool returns for this turn.
            String receipt = call(turn, DevelopmentResultBridge.TOOL_NAME, arguments(new DevelopmentResultReport(true, Optional.empty(), learningSummary)));
            turn.emit(new AgentEvent.ToolCall(Source.root(), "report-" + UUID.randomUUID(), "bytequay/" + DevelopmentResultBridge.TOOL_NAME,
                    AgentEvent.Activity.COMPLETED, Optional.of(DevelopmentResultBridge.TOOL_NAME), Optional.empty(), Optional.of(receipt)));
        }
        turn.finish(action.result());
    }

    private synchronized StartedAction takeAction(AgentScript script, Path worktree, Input input, String instructions)
    {
        checkState(!script.actions().isEmpty(), "No agent turn scripted for " + script.pullRequest().fullName());
        AgentAction action = script.actions().removeFirst();
        TurnCall call = new TurnCall(script.pullRequest(), worktree, truncate(input.text(), 4096, "…"), instructions, input.attachments());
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

    private static String call(FakeAgent.FakeTurn turn, String tool, String arguments)
    {
        try {
            return turn.call(tool, arguments);
        }
        catch (Exception failure) {
            throw new IllegalStateException("The " + tool + " tool failed", failure);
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

    private static TurnResult completed(String finalResponse)
    {
        return new TurnResult.Completed(finalResponse, new Usage(0, 0, 0, Optional.empty()), Duration.ZERO);
    }

    record TurnCall(PullRequestRef pullRequest, Path worktree, String message, String instructions, List<Input.Attachment> attachments)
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

    private record AgentScript(PullRequestRef pullRequest, ArrayDeque<AgentAction> actions) {}

    private record AgentAction(
            Optional<String> untrustedFinalResponse,
            WorktreeAction action,
            TurnResult result,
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

        /** A turn that runs until the test stops it. */
        private static AgentAction blockedAction()
        {
            return new AgentAction(Optional.empty(), ignored -> {}, new TurnResult.Interrupted(Duration.ZERO), true, "blocked", Optional.empty(), Optional.empty());
        }

        private static AgentAction completed(String untrustedFinalResponse, WorktreeAction action, String actionName, Optional<String> memoryQuery, Optional<String> changedPath)
        {
            return new AgentAction(Optional.of(untrustedFinalResponse), action, ScriptedAgent.completed(untrustedFinalResponse), false, actionName, memoryQuery,
                    changedPath);
        }
    }
}
