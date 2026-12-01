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
package io.github.shiftinglabs.shifting.agent.core;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultReport;
import io.github.shiftinglabs.shifting.core.domain.RuleAuthorization;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/** Canonical provider-neutral payload persisted in task logs and exposed to clients. */
public sealed interface AgentEventPayload
        permits AgentEventPayload.UserMessage, AgentEventPayload.AssistantMessage,
        AgentEventPayload.PlanUpdated, AgentEventPayload.CommandActivity,
        AgentEventPayload.FileActivity, AgentEventPayload.ToolActivity,
        AgentEventPayload.ApprovalRequested, AgentEventPayload.ApprovalResolved,
        AgentEventPayload.UsageUpdated, AgentEventPayload.Lifecycle, AgentEventPayload.Error,
        AgentEventPayload.DevelopmentResult
{
    /** The tool name a compaction of the conversation's context is saved under; the task view and the metrics know it by this name. */
    String CONTEXT_COMPACTION = "Context compaction";

    default Kind kind()
    {
        return switch (this) {
            case UserMessage ignored -> Kind.USER_MESSAGE;
            case AssistantMessage ignored -> Kind.ASSISTANT_MESSAGE;
            case DevelopmentResult ignored -> Kind.DEVELOPMENT_RESULT;
            case PlanUpdated ignored -> Kind.PLAN_UPDATED;
            case CommandActivity ignored -> Kind.COMMAND;
            case FileActivity ignored -> Kind.FILE_CHANGE;
            case ToolActivity ignored -> Kind.TOOL;
            case ApprovalRequested ignored -> Kind.APPROVAL_REQUESTED;
            case ApprovalResolved ignored -> Kind.APPROVAL_RESOLVED;
            case UsageUpdated ignored -> Kind.USAGE;
            case Lifecycle ignored -> Kind.LIFECYCLE;
            case Error ignored -> Kind.ERROR;
        };
    }

    record UserMessage(String text, List<AgentAttachmentReference> attachments, DeliveryKind deliveryKind)
            implements AgentEventPayload
    {
        public UserMessage
        {
            checkText(text, "text");
            attachments = ImmutableList.copyOf(attachments);
            requireNonNull(deliveryKind, "deliveryKind is null");
        }

        /** What the user wrote. Not a getter name, so it is never serialized into the log. */
        public String words()
        {
            return SentWords.of(text);
        }
    }

    record AssistantMessage(MessageKind messageKind, MessagePhase phase, String text)
            implements AgentEventPayload
    {
        public AssistantMessage
        {
            requireNonNull(messageKind, "messageKind is null");
            requireNonNull(phase, "phase is null");
            requireNonNull(text, "text is null");
        }
    }

    record PlanUpdated(List<PlanItem> items)
            implements AgentEventPayload
    {
        public PlanUpdated
        {
            items = ImmutableList.copyOf(items);
        }
    }

    /**
     * The root agent's readiness report; execution completion and Git facts remain separate. Stored payloads carry a
     * learningSummary this record does not read, and the outbox reads them with a mapper that refuses unknown keys.
     */
    @JsonIgnoreProperties("learningSummary")
    record DevelopmentResult(boolean readyForDelivery, Optional<String> message)
            implements AgentEventPayload
    {
        public DevelopmentResult(DevelopmentResultReport report)
        {
            this(report.readyForDelivery(), report.message());
        }

        public DevelopmentResult
        {
            new DevelopmentResultReport(readyForDelivery, message);
        }
    }

    record CommandActivity(
            ActivityState state,
            List<String> argv,
            Optional<String> output,
            Optional<Integer> exitCode,
            boolean truncated,
            Optional<String> cwd,
            Optional<Long> durationMs,
            List<CommandAction> actions,
            boolean background,
            Optional<String> description)
            implements AgentEventPayload
    {
        public CommandActivity
        {
            requireNonNull(state, "state is null");
            argv = ImmutableList.copyOf(argv);
            checkOptionalText(output, "output");
            requireNonNull(exitCode, "exitCode is null");
            checkArgument(argv.stream().noneMatch(String::isBlank), "argv contains a blank value");
            checkOptionalText(cwd, "cwd");
            requireNonNull(durationMs, "durationMs is null");
            durationMs.ifPresent(value -> checkArgument(value >= 0, "durationMs is negative"));
            // A row stored before actions were carried has no field for them, which reads as none.
            actions = actions == null ? ImmutableList.of() : ImmutableList.copyOf(actions);
            checkOptionalText(description, "description");
        }
    }

    record FileActivity(ActivityState state, String relativePath, ChangeKind change, Optional<String> diff)
            implements AgentEventPayload
    {
        public FileActivity
        {
            requireNonNull(state, "state is null");
            checkText(relativePath, "relativePath");
            requireNonNull(change, "change is null");
            requireNonNull(diff, "diff is null");
            Path path = Path.of(relativePath);
            checkArgument(!path.isAbsolute() && !path.normalize().startsWith(".."), "relativePath is unsafe");
        }
    }

    /** Summary is the tool's result or receipt; description, when present, is the line its row shows instead of the name. */
    record ToolActivity(String name, ActivityState state, String summary, Optional<Long> durationMs, Optional<String> description)
            implements AgentEventPayload
    {
        public ToolActivity
        {
            checkText(name, "name");
            requireNonNull(state, "state is null");
            requireNonNull(summary, "summary is null");
            requireNonNull(durationMs, "durationMs is null");
            durationMs.ifPresent(value -> checkArgument(value >= 0, "durationMs is negative"));
            requireNonNull(description, "description is null");
        }
    }

    record ApprovalRequested(
            String approvalId,
            ApprovalKind approvalKind,
            String title,
            String detail,
            /** What the provider asked to be allowed, so a decision is not made blind. */
            List<String> scope,
            /** Whether the action stays inside the provider's sandbox; false on events stored before it existed. */
            boolean sandboxed,
            boolean actionable,
            List<ApprovalOption> availableDecisions)
            implements AgentEventPayload
    {
        public ApprovalRequested
        {
            checkText(approvalId, "approvalId");
            requireNonNull(approvalKind, "approvalKind is null");
            checkText(title, "title");
            requireNonNull(detail, "detail is null");
            scope = ImmutableList.copyOf(scope);
            availableDecisions = ImmutableList.copyOf(availableDecisions);
            checkArgument(scope.stream().noneMatch(String::isBlank), "scope contains a blank value");
            checkArgument(actionable == !availableDecisions.isEmpty(), "availableDecisions must be non-empty exactly when actionable");
        }
    }

    record ApprovalResolved(String approvalId, ApprovalOutcome outcome, boolean forTask, Optional<RuleAuthorization> authorization)
            implements AgentEventPayload
    {
        public ApprovalResolved
        {
            checkText(approvalId, "approvalId");
            requireNonNull(outcome, "outcome is null");
            requireNonNull(authorization, "authorization is null");
            checkArgument(authorization.isEmpty() || outcome == ApprovalOutcome.ALLOWED && !forTask, "a rule authorizes only this request");
            checkArgument(!forTask || outcome == ApprovalOutcome.ALLOWED, "only an allowed approval can cover the task");
        }

        public ApprovalResolved(String approvalId, ApprovalOutcome outcome, boolean forTask)
        {
            this(approvalId, outcome, forTask, Optional.empty());
        }
    }

    record UsageUpdated(UsageSemantics semantics, long inputTokens, long cachedInputTokens, long outputTokens, Optional<BigDecimal> cost)
            implements AgentEventPayload
    {
        public UsageUpdated
        {
            requireNonNull(semantics, "semantics is null");
            requireNonNull(cost, "cost is null");
            checkArgument(inputTokens >= 0 && cachedInputTokens >= 0 && outputTokens >= 0, "token counts must not be negative");
            checkArgument(cost.stream().noneMatch(value -> value.signum() < 0), "cost must not be negative");
        }
    }

    record Lifecycle(LifecyclePhase phase, String message)
            implements AgentEventPayload
    {
        public Lifecycle
        {
            requireNonNull(phase, "phase is null");
            requireNonNull(message, "message is null");
        }
    }

    record Error(String code, String message, boolean retryable)
            implements AgentEventPayload
    {
        public Error
        {
            checkText(code, "code");
            checkText(message, "message");
        }
    }

    enum Kind
    {
        USER_MESSAGE(UserMessage.class),
        ASSISTANT_MESSAGE(AssistantMessage.class),
        DEVELOPMENT_RESULT(DevelopmentResult.class),
        PLAN_UPDATED(PlanUpdated.class),
        COMMAND(CommandActivity.class),
        FILE_CHANGE(FileActivity.class),
        TOOL(ToolActivity.class),
        APPROVAL_REQUESTED(ApprovalRequested.class),
        APPROVAL_RESOLVED(ApprovalResolved.class),
        USAGE(UsageUpdated.class),
        LIFECYCLE(Lifecycle.class),
        ERROR(Error.class);

        private final Class<? extends AgentEventPayload> type;

        Kind(Class<? extends AgentEventPayload> type)
        {
            this.type = type;
        }

        public Class<? extends AgentEventPayload> type()
        {
            return type;
        }
    }

    enum DeliveryKind
    {
        TURN,
        STEER,
        QUEUED
    }

    enum ApprovalKind
    {
        COMMAND,
        FILE_CHANGE,
        OTHER
    }

    enum ApprovalOption
    {
        ALLOW_ONCE,
        ALLOW_FOR_TASK,
        DENY
    }

    enum ApprovalOutcome
    {
        ALLOWED,
        DENIED,
        EXPIRED,
        CANCELLED
    }

    enum LifecyclePhase
    {
        SESSION_OPENED,
        TURN_STARTED,
        TITLE_UPDATED,
        DEVELOPMENT_AUTOMATION_UPDATED,
        WORKTREE_UPDATED,
        QUEUE_CHANGED,
        QUEUED_INPUT_STARTED,
        QUEUED_INPUT_PAUSED,
        TURN_COMPLETED,
        TASK_COMPLETED,
        TASK_FAILED,
        RETRYING,
        RATE_LIMITED,
        INTERRUPTED,
        AGENT_STARTED,
        AGENT_COMPLETED,
        AGENT_FAILED,
        /** The subagent's parent or the user stopped it before it finished; not a failure. */
        AGENT_STOPPED,
        BACKFILL_STARTED,
        BACKFILL_COMPLETED
    }

    enum MessageKind
    {
        ANSWER,
        /** An assistant observation that is not the turn's terminal answer. */
        COMMENTARY,
        REASONING_SUMMARY,
        PLAN_TEXT,
        /** The message an agent was given; on a subagent, the prompt its parent spawned it with. */
        PROMPT
    }

    enum MessagePhase
    {
        PARTIAL,
        FINAL
    }

    enum ActivityState
    {
        STARTED,
        PROGRESS,
        COMPLETED,
        FAILED
    }

    enum ChangeKind
    {
        ADDED,
        MODIFIED,
        DELETED,
        RENAMED
    }

    /** What a shell command did, with the provider's display name and any worktree-relative path. */
    record CommandAction(CommandActionKind kind, Optional<String> name, Optional<String> path, Optional<String> query)
    {
        public CommandAction
        {
            requireNonNull(kind, "kind is null");
            checkOptionalText(name, "name");
            checkOptionalText(path, "path");
            checkOptionalText(query, "query");
        }
    }

    enum CommandActionKind
    {
        READ,
        LIST_FILES,
        SEARCH,
        OTHER
    }

    record PlanItem(String text, PlanItemState state)
    {
        public PlanItem
        {
            checkText(text, "text");
            requireNonNull(state, "state is null");
        }
    }

    enum PlanItemState
    {
        PENDING,
        IN_PROGRESS,
        COMPLETED
    }

    /** What a saved usage sample's counts cover. */
    enum UsageSemantics
    {
        /** Totals across the task's provider session, including earlier turns. */
        CUMULATIVE,
        /** Totals of the current invocation alone: whatever its provider counted before it is already taken out. */
        CUMULATIVE_FOR_INVOCATION,
        DELTA,
        FINAL_FOR_INVOCATION,
        /** The tokens of one finished invocation, with a cost the provider counts across the task's whole session, earlier turns included. */
        FINAL_WITH_SESSION_COST
    }
}
