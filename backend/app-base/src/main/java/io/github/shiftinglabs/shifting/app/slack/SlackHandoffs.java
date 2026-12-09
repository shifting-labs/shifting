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
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentApproval;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.LogMark;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.TaskLogStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.slack.SlackHandoffView.Status;
import io.github.shiftinglabs.shifting.core.domain.SlackHandoff;
import io.github.shiftinglabs.shifting.core.store.SlackHandoffStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.stereotype.Service;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/** Slack cards' hand-offs and where each stands: its status is read from its task every time, never stored. */
@Service
public class SlackHandoffs
{
    private final SlackHandoffStore handoffs;
    private final AgentTaskStore tasks;
    private final AgentTurnStore turns;
    private final AgentApprovalStore approvals;
    private final TaskLogStore log;
    private final LaneAgents lanes;
    private final WorkspaceStore workspaces;

    public SlackHandoffs(SlackHandoffStore handoffs, AgentTaskStore tasks, AgentTurnStore turns, AgentApprovalStore approvals, TaskLogStore log, LaneAgents lanes,
            WorkspaceStore workspaces)
    {
        this.handoffs = requireNonNull(handoffs, "handoffs is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.approvals = requireNonNull(approvals, "approvals is null");
        this.log = requireNonNull(log, "log is null");
        this.lanes = requireNonNull(lanes, "lanes is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
    }

    public List<SlackHandoff> all()
    {
        return handoffs.all();
    }

    public Optional<SlackHandoff> find(String card)
    {
        return handoffs.find(card);
    }

    /** The card's hand-off while its task can take more words; an ended or failed task's card hands off anew. */
    public Optional<SlackHandoff> live(String card)
    {
        return handoffs.find(card).filter(handoff -> tasks.find(TaskId.valueOf(handoff.taskId()))
                .filter(task -> task.state() == TaskState.OPEN && task.archivedAt().isEmpty()).isPresent());
    }

    public void save(SlackHandoff handoff)
    {
        handoffs.save(handoff);
    }

    /** Where the hand-off stands; empty once its task is deleted. */
    public Optional<SlackHandoffView> view(SlackHandoff handoff)
    {
        return tasks.find(TaskId.valueOf(handoff.taskId())).map(task -> view(handoff, task));
    }

    private SlackHandoffView view(SlackHandoff handoff, AgentTask task)
    {
        Optional<AgentTurn> turn = Optional.ofNullable(turns.findLatest(ImmutableSet.of(task.id())).get(task.id()));
        Optional<String> approval = turn.flatMap(value -> approvals.listPending(value.id(), 1).stream().findFirst()).map(AgentApproval::request)
                .map(request -> request.id().toString());
        Status status = status(task, turn, approval.isPresent());
        Optional<String> answer = status == Status.ANSWERED ? turn.flatMap(value -> answer(task, value)) : Optional.empty();
        Optional<String> reason = status != Status.FAILED ? Optional.empty() : task.terminalReason().or(() -> turn.flatMap(AgentTurn::terminalReason));
        return new SlackHandoffView(task.id().toString(), task.workspaceId(), task.title(), agent(task), turn.map(value -> value.id().toString()),
                // The model the turn asked for until the provider names the one it runs; the watched repository, not the clone it works in.
                turn.flatMap(value -> value.model().or(() -> value.settings().flatMap(AgentTurnSettings::model))),
                task.workspaceId().flatMap(workspaces::findById).map(workspace -> workspace.monitoredRepository().fullName())
                        .orElse(task.repository().toString()), handoff.branch(), status, turn.flatMap(AgentTurn::plan).orElse(ImmutableList.of()),
                approval, answer, reason, handoff.questions(), handoff.plan(), handoff.letThemKnow(), handoff.at(), turn.flatMap(AgentTurn::endedAt),
                handoff.ticket(), false);
    }

    static Status status(AgentTask task, Optional<AgentTurn> turn, boolean waiting)
    {
        if (task.state() == TaskState.FAILED) {
            return Status.FAILED;
        }
        if (waiting) {
            return Status.NEEDS_YOU;
        }
        return turn.map(value -> switch (value.state()) {
            case ACCEPTED -> Status.STARTING;
            case RUNNING -> Status.RUNNING;
            case COMPLETED -> Status.ANSWERED;
            case FAILED -> Status.FAILED;
            // A restart interrupts a turn; the task page offers to continue it, as after Stop.
            case CANCELLED, INTERRUPTED -> Status.STOPPED;
        }).orElse(Status.STARTING);
    }

    private Optional<String> answer(AgentTask task, AgentTurn turn)
    {
        return log.readMarked(task.id(), EnumSet.of(LogMark.ANSWER)).stream()
                .filter(event -> event.turnId().equals(Optional.of(turn.id())))
                .map(AgentEventEnvelope::rootAnswer)
                .flatMap(Optional::stream)
                .reduce((earlier, later) -> later);
    }

    private String agent(AgentTask task)
    {
        try {
            return lanes.label(task.laneId());
        }
        catch (AgentUnavailableException removed) {
            return "Agent";
        }
    }
}
