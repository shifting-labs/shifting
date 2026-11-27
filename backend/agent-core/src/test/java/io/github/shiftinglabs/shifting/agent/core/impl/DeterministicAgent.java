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

import io.github.shiftinglabs.codej.AgentEvent;
import io.github.shiftinglabs.codej.AgentStatus;
import io.github.shiftinglabs.codej.Approval;
import io.github.shiftinglabs.codej.Decision;
import io.github.shiftinglabs.codej.Input;
import io.github.shiftinglabs.codej.Source;
import io.github.shiftinglabs.codej.TurnResult;
import io.github.shiftinglabs.codej.Usage;
import io.github.shiftinglabs.shifting.agent.core.SessionRefs;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentSessionRef;
import io.github.shiftinglabs.shifting.agent.spi.AgentTurnFailureKind;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletionStage;

import static com.google.common.collect.ImmutableList.toImmutableList;

/** The turn service tests' agent: a lane's {@link FakeAgent}, driven by the names these tests use. */
final class DeterministicAgent
{
    static final AgentLaneId LANE_ID = new AgentLaneId("deterministic");

    private final AgentLaneId laneId;
    private final FakeAgent agent;

    DeterministicAgent()
    {
        this(LANE_ID);
    }

    DeterministicAgent(AgentLaneId laneId)
    {
        this.laneId = laneId;
        this.agent = new FakeAgent(laneId.usesClaude() ? "claude" : "codex");
        readiness(AgentStatus.Readiness.READY);
    }

    AgentLaneId id()
    {
        return laneId;
    }

    FakeAgent agent()
    {
        return agent;
    }

    void readiness(AgentStatus.Readiness readiness)
    {
        agent.status(new AgentStatus(readiness, Optional.of("test"), readiness == AgentStatus.Readiness.TEMPORARILY_UNAVAILABLE ? "deterministic lane unavailable" : "ready",
                Optional.empty(), FakeAgent.CAPABILITIES));
    }

    void unavailable()
    {
        readiness(AgentStatus.Readiness.TEMPORARILY_UNAVAILABLE);
    }

    int probeCount()
    {
        return agent.statusChecks();
    }

    /** Runs at the start of every status check, such as a latch that holds the check while a test looks at the task. */
    void beforeProbe(Runnable action)
    {
        agent.beforeStatus(action);
    }

    void failProbe(RuntimeException failure)
    {
        agent.beforeStatus(() -> {
            throw failure;
        });
    }

    void unsupportedModel(Optional<String> model)
    {
        agent.rejectModel(model);
    }

    void failNextStart()
    {
        agent.failNextStart(new IllegalStateException("deterministic start failed"));
    }

    /** The next start fails the way a lost provider answer does: the turn may or may not have started. */
    void failNextStartUncertainly()
    {
        agent.failNextStartUncertainly();
    }

    void completeNextStart()
    {
        agent.completeNextStart();
    }

    /** Makes the next session close report a process it could not show stopped. */
    void failNextCloseVerification()
    {
        agent.failNextClose();
    }

    void beforeStart(Runnable action)
    {
        agent.beforeStart(action);
    }

    void afterStart(Runnable action)
    {
        agent.onStart(_ -> action.run());
    }

    void beforeCancel(Runnable action)
    {
        agent.beforeInterrupt(_ -> action.run());
    }

    void beforeSteer(Runnable action)
    {
        agent.beforeSteer(action);
    }

    void failNextSteer(RuntimeException failure)
    {
        agent.failNextSteer(failure);
    }

    void enableReuse()
    {
        agent.keepProcess(true);
    }

    void sessionSaved(boolean saved)
    {
        agent.saves(saved);
    }

    /** The turn running now, to emit its events or end it. */
    FakeAgent.FakeTurn turn()
    {
        return agent.turn();
    }

    void emit(AgentEvent event)
    {
        turn().emit(event);
    }

    void emitUsage(Usage usage)
    {
        emit(new AgentEvent.UsageUpdate(Source.root(), usage));
    }

    CompletionStage<Decision> requestApproval(Approval approval, Duration timeout)
    {
        return turn().ask(approval, timeout);
    }

    void complete(String response)
    {
        agent.complete(response);
    }

    /** Ends the running turn as one whose provider could not show its work stopped, so the agent stops the turn's process. */
    void completeUnverified(String response)
    {
        FakeAgent.FakeTurn turn = turn();
        turn.say(response);
        turn.finishUnquiet(new TurnResult.Failed(TurnResult.Failure.PROVIDER_ERROR, "provider activity could not be shown stopped", false, Duration.ZERO));
    }

    /** Fails the running turn outside a result, as a crashed provider does, so the agent stops the turn's process. */
    void failCompletion(RuntimeException failure)
    {
        turn().finishUnquiet(new TurnResult.Failed(TurnResult.Failure.PROVIDER_ERROR, failure.getMessage(), false, Duration.ZERO));
    }

    void fail(String reason, AgentTurnFailureKind failureKind)
    {
        turn().fail(failureKind == AgentTurnFailureKind.AUTHENTICATION_REQUIRED ? TurnResult.Failure.SIGN_IN_REQUIRED : TurnResult.Failure.PROVIDER_ERROR, reason, false);
    }

    /** Fails the running turn the way a busy model service does: the failure may pass, and the process is stopped. */
    void failTransiently(String reason)
    {
        turn().fail(TurnResult.Failure.PROVIDER_ERROR, reason, true);
    }

    List<FakeAgent.Opened> openedContexts()
    {
        return agent.opened();
    }

    /** Each session's conversation, as Shifting saves it. */
    List<AgentSessionRef> openedReferences()
    {
        return agent.sessions().stream().map(session -> SessionRefs.saved(laneId, session.reference())).collect(toImmutableList());
    }

    /** The saved conversation the last session resumed, as Shifting saves it. */
    Optional<AgentSessionRef> resumed()
    {
        return resumed(agent.opened().getLast());
    }

    Optional<AgentSessionRef> resumed(FakeAgent.Opened opened)
    {
        return opened.resumed().map(ref -> SessionRefs.saved(laneId, ref));
    }

    List<FakeAgent.Started> commands()
    {
        return agent.started();
    }

    List<Input> steers()
    {
        return agent.steers();
    }
}
