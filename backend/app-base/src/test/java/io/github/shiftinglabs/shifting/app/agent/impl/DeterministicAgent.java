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
package io.github.shiftinglabs.shifting.app.agent.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.codej.Access;
import io.github.shiftinglabs.codej.AgentEvent;
import io.github.shiftinglabs.codej.AgentStatus;
import io.github.shiftinglabs.codej.Capabilities;
import io.github.shiftinglabs.codej.Model;
import io.github.shiftinglabs.codej.SessionOptions;
import io.github.shiftinglabs.codej.Source;
import io.github.shiftinglabs.codej.TurnResult;
import io.github.shiftinglabs.codej.Usage;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentResultTool;
import io.github.shiftinglabs.shifting.agent.core.impl.FakeAgent;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultBridge;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultReport;
import io.github.shiftinglabs.shifting.app.agent.runtime.CliLane;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static com.google.common.base.Preconditions.checkState;

/** An agent lane for the app's HTTP tests: each turn answers with its own message at once, unless the test holds it. */
public final class DeterministicAgent
{
    private static final ObjectMapper JSON = new ObjectMapper();

    private final AgentLaneId lane;
    private final FakeAgent agent;
    private final AtomicBoolean holdNextTurn = new AtomicBoolean();
    private final AtomicBoolean imageAttachments = new AtomicBoolean(true);
    private final AtomicLong probeCount = new AtomicLong();
    // Sessions opened before the last reset, which the shared test context's earlier tests made.
    private volatile long openedBefore;
    private final ArrayDeque<AgentStatus.Readiness> probeReadiness = new ArrayDeque<>();
    private final AtomicReference<HeldTurn> heldTurn = new AtomicReference<>();
    private final AtomicReference<DevelopmentResultReport> nextDevelopmentResult = new AtomicReference<>();

    public DeterministicAgent(AgentLaneId lane)
    {
        this.lane = lane;
        this.agent = new FakeAgent(lane.usesClaude() ? "claude" : "codex");
        agent.models(ImmutableList.of(
                new Model("test-model", "Test model", "", ImmutableList.of("high"), Optional.of("high"), true, ImmutableList.of(), true),
                new Model("text-only-model", "Text only", "", ImmutableList.of("high"), Optional.of("high"), false, ImmutableList.of(), false)));
        agent.beforeStatus(this::probe);
        agent.onStart(this::answer);
    }

    /** The lane the app runs this agent on. */
    public CliLane lane()
    {
        return new CliLane(lane, lane.value(), _ -> agent);
    }

    private synchronized void probe()
    {
        probeCount.incrementAndGet();
        AgentStatus.Readiness readiness = Optional.ofNullable(probeReadiness.pollFirst()).orElse(AgentStatus.Readiness.READY);
        agent.status(new AgentStatus(readiness, Optional.of("development"), readiness == AgentStatus.Readiness.SIGN_IN_REQUIRED ? "sign in required" : "ready",
                Optional.empty(), new Capabilities(true, false, imageAttachments.get() ? ImmutableSet.of("image/png") : ImmutableSet.of())));
    }

    private void answer(FakeAgent.FakeTurn turn)
    {
        SessionOptions options = turn.session().options();
        boolean textOnly = options.access() == Access.TOOLS_ONLY && options.tools().isEmpty();
        String response = textOnly ? "{\"title\":\"Name first task\",\"branch\":\"name-first-task\"}" : "deterministic: " + agent.started().getLast().input().text();
        turn.emit(new AgentEvent.Message(Source.root(), "message-" + UUID.randomUUID(), AgentEvent.MessageKind.ANSWER, response));
        if (!textOnly) {
            // The report tool's completed root call, named as a provider names a Shifting tool, with the receipt the tool returns for this turn.
            Optional.ofNullable(nextDevelopmentResult.getAndSet(null)).ifPresent(report -> turn.emit(new AgentEvent.ToolCall(Source.root(), "report-" + UUID.randomUUID(),
                    "shifting/" + DevelopmentResultBridge.TOOL_NAME, AgentEvent.Activity.COMPLETED, Optional.of(DevelopmentResultBridge.TOOL_NAME), Optional.empty(),
                    Optional.of(report(turn, report)))));
        }
        if (!textOnly && holdNextTurn.compareAndSet(true, false)) {
            checkState(heldTurn.compareAndSet(null, new HeldTurn(response, turn)), "a turn is already held");
        }
        else {
            turn.finish(result(response));
        }
    }

    /** Calls the session's report tool, as a provider does; its receipt names the turn Shifting is running. */
    private static String report(FakeAgent.FakeTurn turn, DevelopmentResultReport report)
    {
        try {
            // The receipt's report is the tool's own argument shape.
            return turn.call(DevelopmentResultBridge.TOOL_NAME, JSON.readTree(DevelopmentResultTool.receipt("", report)).get("report").toString());
        }
        catch (Exception failure) {
            throw new IllegalStateException("The report tool failed", failure);
        }
    }

    private static TurnResult result(String response)
    {
        return new TurnResult.Completed(response, new Usage(0, 0, 0, Optional.empty()), Duration.ZERO);
    }

    /** Keeps the next turn running until {@link #completeHeldTurn()} is called. */
    public void holdNextTurn()
    {
        checkState(holdNextTurn.compareAndSet(false, true), "a turn is already waiting to be held");
    }

    public void reportNextTurn(DevelopmentResultReport report)
    {
        checkState(nextDevelopmentResult.compareAndSet(null, report), "a development report is already pending");
    }

    public FakeAgent.FakeTurn heldProviderTurn()
    {
        HeldTurn held = heldTurn.get();
        checkState(held != null, "no turn is held");
        return held.turn();
    }

    /** Answers the held turn; one a stop already ended stays ended. */
    public void completeHeldTurn()
    {
        HeldTurn held = heldTurn.getAndSet(null);
        checkState(held != null, "no turn is held");
        held.turn().result().toCompletableFuture().complete(result(held.response()));
    }

    public synchronized void reset()
    {
        holdNextTurn.set(false);
        nextDevelopmentResult.set(null);
        imageAttachments.set(true);
        probeCount.set(0);
        openedBefore = agent.opened().size();
        probeReadiness.clear();
        HeldTurn held = heldTurn.getAndSet(null);
        if (held != null) {
            held.turn().result().toCompletableFuture().complete(new TurnResult.Interrupted(Duration.ZERO));
        }
    }

    public void disableImageAttachments()
    {
        imageAttachments.set(false);
    }

    /** How many sessions the app opened on this lane since the last reset. */
    public long openCount()
    {
        return agent.opened().size() - openedBefore;
    }

    public long probeCount()
    {
        return probeCount.get();
    }

    public synchronized void probeReadiness(AgentStatus.Readiness... readiness)
    {
        for (AgentStatus.Readiness value : readiness) {
            probeReadiness.addLast(value);
        }
    }

    private record HeldTurn(String response, FakeAgent.FakeTurn turn) {}
}
