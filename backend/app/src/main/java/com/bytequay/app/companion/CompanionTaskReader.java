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
package com.bytequay.app.companion;

import com.bytequay.agent.core.AgentApproval;
import com.bytequay.agent.core.AgentEventEnvelope;
import com.bytequay.agent.core.AgentEventOutboxEntry;
import com.bytequay.agent.core.AgentEventOutboxPayload;
import com.bytequay.agent.core.AgentEventPayload;
import com.bytequay.agent.core.AgentEventPayload.DeliveryKind;
import com.bytequay.agent.core.AgentEventSource;
import com.bytequay.agent.core.AgentInputDelivery;
import com.bytequay.agent.core.AgentStorageException;
import com.bytequay.agent.core.AgentTask;
import com.bytequay.agent.core.AgentTurn;
import com.bytequay.agent.core.BlobRef;
import com.bytequay.agent.core.ChildSummary;
import com.bytequay.agent.core.EventId;
import com.bytequay.agent.core.InvalidAgentRequestException;
import com.bytequay.agent.core.QueuedAgentInput;
import com.bytequay.agent.core.QueuedInputId;
import com.bytequay.agent.core.TaskId;
import com.bytequay.agent.core.TurnId;
import com.bytequay.agent.core.store.AgentApprovalStore;
import com.bytequay.agent.core.store.AgentEventOutboxStore;
import com.bytequay.agent.core.store.AgentTaskStore;
import com.bytequay.agent.core.store.AgentTurnStore;
import com.bytequay.agent.core.store.QueuedInputStore;
import com.bytequay.agent.core.store.SteerDeliveryStore;
import com.bytequay.agent.core.store.TaskLogStore;
import com.bytequay.agent.spi.DevelopmentQuestion;
import com.bytequay.agent.spi.DevelopmentResultReport;
import com.bytequay.agent.spi.ProviderApprovalRequest;
import com.bytequay.app.agent.RelatedPullRequests;
import com.bytequay.app.agent.RelatedWorkspaceWork.LinkedPullRequest;
import com.bytequay.app.agent.RunningTask;
import com.bytequay.app.companion.CompanionTaskContract.ActivityStep;
import com.bytequay.app.companion.CompanionTaskContract.CurrentRequest;
import com.bytequay.app.companion.CompanionTaskContract.CurrentSubagent;
import com.bytequay.app.companion.CompanionTaskContract.CurrentTurn;
import com.bytequay.app.companion.CompanionTaskContract.Decision;
import com.bytequay.app.companion.CompanionTaskContract.Detail;
import com.bytequay.app.companion.CompanionTaskContract.Option;
import com.bytequay.app.companion.CompanionTaskContract.OriginalRequest;
import com.bytequay.app.companion.CompanionTaskContract.PlanStep;
import com.bytequay.app.companion.CompanionTaskContract.Question;
import com.bytequay.app.companion.CompanionTaskContract.QueuedInput;
import com.bytequay.app.companion.CompanionTaskContract.RelatedPullRequest;
import com.bytequay.app.companion.CompanionTaskContract.Result;
import com.bytequay.app.companion.CompanionTaskContract.Scope;
import com.bytequay.app.companion.CompanionTaskContract.Subagent;
import com.bytequay.app.notices.AppNotice;
import com.bytequay.app.notices.AppNoticeService;
import com.bytequay.app.utils.ContextText;
import com.bytequay.core.domain.AssistantReport;
import com.bytequay.core.review.AgentReview;
import com.bytequay.core.review.AgentReviewStore;
import com.bytequay.core.review.ReviewSummary;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.bytequay.app.companion.CompanionReadBounds.fits;
import static com.bytequay.app.companion.CompanionReadBounds.identity;
import static com.bytequay.app.companion.CompanionReadBounds.text;
import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/**
 * Reads compact durable facts and indexed, task-owned input blobs, and a running turn's step titles from the newest page of its
 * log; never replays history or calls a provider.
 */
@Service
public class CompanionTaskReader
{
    private static final Pattern SENTENCE_END = Pattern.compile("[.!?](?=\\s|$)");

    private final CompanionCatalogService catalog;
    private final CompanionResultEvidence evidence;
    private final AgentTaskStore tasks;
    private final AgentReviewStore reviews;
    private final AgentTurnStore turns;
    private final AgentApprovalStore approvals;
    private final QueuedInputStore queues;
    private final AgentEventOutboxStore outbox;
    private final SteerDeliveryStore deliveries;
    private final TaskLogStore logs;
    private final AppNoticeService notices;
    private final RelatedPullRequests related;
    private final ObjectMapper mapper;
    private final Clock clock;

    public CompanionTaskReader(CompanionCatalogService catalog, CompanionResultEvidence evidence, AgentTaskStore tasks, AgentReviewStore reviews, AgentTurnStore turns,
            AgentApprovalStore approvals, QueuedInputStore queues, AgentEventOutboxStore outbox, SteerDeliveryStore deliveries, TaskLogStore logs, AppNoticeService notices,
            RelatedPullRequests related, ObjectMapper mapper, Clock clock)
    {
        this.catalog = requireNonNull(catalog, "catalog is null");
        this.evidence = requireNonNull(evidence, "evidence is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.approvals = requireNonNull(approvals, "approvals is null");
        this.queues = requireNonNull(queues, "queues is null");
        this.outbox = requireNonNull(outbox, "outbox is null");
        this.deliveries = requireNonNull(deliveries, "deliveries is null");
        this.logs = requireNonNull(logs, "logs is null");
        this.notices = requireNonNull(notices, "notices is null");
        this.related = requireNonNull(related, "related is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public Detail detail(String workspaceId, String taskId)
    {
        checkArgument(identity(workspaceId), "Invalid workspace ID");
        catalog.watchedWorkspace(workspaceId);
        TaskId id = TaskId.valueOf(CompanionRequestContract.uuid(taskId));
        AgentTask task = tasks.find(id).filter(value -> value.workspaceId().filter(workspaceId::equals).isPresent())
                .orElseThrow(() -> new CompanionReadUnavailable(HttpStatus.NOT_FOUND, "Task was not found in this workspace"));
        Optional<AgentTurn> active = turns.findActive(id).filter(turn -> turn.taskId().equals(id) && turn.state().active());
        // To the phone, interactive means it takes follow-ups: an open review does, through its Reviewer composer.
        boolean openReview = CompanionTaskInput.openReview(reviews, task).isPresent();
        long now = clock.millis();
        Optional<OriginalRequest> original = originalRequest(id);
        Optional<CurrentTurn> current = active.map(turn -> currentTurn(turn, now));
        long resultExpiresAt = CompanionResultRetention.expiresAt(task, Instant.ofEpochMilli(now));
        Optional<Result> result = resultExpiresAt <= now ? Optional.empty() : Optional.ofNullable(turns.findLatestDevelopmentResults(ImmutableSet.of(id)).get(id))
                .filter(turn -> turn.taskId().equals(id)).flatMap(turn -> result(turn, resultExpiresAt)).or(() -> task.summary().map(summary -> {
                    String displayed = text(summary.finalResponse(), 16 * 1024);
                    return new Result(Optional.empty(), displayed, Optional.empty(), task.updatedAt().toEpochMilli(), resultExpiresAt, !displayed.equals(summary.finalResponse()),
                            Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), 0, Optional.empty(), Optional.empty(), ImmutableList.of());
                })).or(() -> verdict(task, resultExpiresAt)).map(found -> withNext(withEvidence(found, evidence.of(task), turns.countRequested(id)), id));
        List<QueuedAgentInput> queued = queues.pending(id, 33);
        List<QueuedInput> inputs = new ArrayList<>(queued.stream().limit(32).filter(input -> input.taskId().equals(id) && !input.state().historical())
                .map(input -> new QueuedInput(input.id().toString(), input.state().name(), input.createdAt().toEpochMilli(), input.updatedAt().toEpochMilli())).toList());
        boolean queueTruncated = queued.size() > inputs.size();
        List<ChildSummary> children = task.summary().map(summary -> summary.children()).orElse(ImmutableList.of());
        List<Subagent> subagents = new ArrayList<>(children.stream().limit(32).filter(child -> identity(child.threadId()))
                .map(child -> new Subagent(child.threadId(), text(child.label(), 2000), child.outcome().name(),
                        child.startedAt().map(Instant::toEpochMilli), child.endedAt().map(Instant::toEpochMilli))).toList());
        boolean subagentsTruncated = children.size() > subagents.size() || children.stream().limit(32).anyMatch(child -> !text(child.label(), 2000).equals(child.label()));
        List<AgentApproval> pending = active.map(turn -> approvals.listPending(turn.id(), 17)).orElse(ImmutableList.of());
        List<Decision> decisions = new ArrayList<>();
        boolean unavailable = pending.size() > 16;
        for (AgentApproval approval : pending.stream().limit(16).toList()) {
            if (approval.request().expiresAt().toEpochMilli() <= now) {
                continue;
            }
            Optional<Decision> decision = active.filter(turn -> approval.pending() && approval.request().taskId().equals(id)
                    && approval.request().turnId().equals(turn.id())).flatMap(ignored -> decision(approval));
            if (decision.isEmpty()) {
                unavailable = true;
            }
            else {
                decisions.add(decision.orElseThrow());
            }
        }
        List<RelatedPullRequest> relatedPullRequests = new ArrayList<>(task.interactive() ? relatedPullRequests(workspaceId, id) : ImmutableList.of());
        boolean truncated = !text(task.title(), 2000).equals(task.title()) || !text(task.repository().toString(), 1600).equals(task.repository().toString())
                || original.map(OriginalRequest::truncated).orElse(false) || current.flatMap(CurrentTurn::request).map(CurrentRequest::truncated).orElse(false)
                || result.map(Result::truncated).orElse(false) || current.map(CurrentTurn::planTruncated).orElse(false)
                || current.map(CurrentTurn::subagentsTruncated).orElse(false);
        while (true) {
            Detail detail = new Detail(1, now, workspaceId, taskId, text(task.title(), 2000), text(task.repository().toString(), 1600), RunningTask.agent(task.laneId()),
                    task.state().name(),
                    task.version(), task.interactive() || openReview, CompanionTaskInput.availability(task, openReview, active.isPresent(), !queued.isEmpty()),
                    task.updatedAt().toEpochMilli(), original, current, result, inputs, queueTruncated,
                    subagents, subagentsTruncated, decisions, unavailable, truncated || queueTruncated || subagentsTruncated || unavailable, relatedPullRequests);
            if (fits(mapper, detail)) {
                return detail;
            }
            truncated = true;
            if (!relatedPullRequests.isEmpty()) {
                relatedPullRequests.removeLast();
            }
            else if (result.isPresent()) {
                result = Optional.empty();
            }
            else if (original.isPresent()) {
                original = Optional.empty();
            }
            else if (current.flatMap(CurrentTurn::request).isPresent()) {
                CurrentTurn turn = current.orElseThrow();
                current = Optional.of(new CurrentTurn(turn.turnId(), turn.state(), turn.createdAt(), turn.startedAt(), turn.elapsedMilliseconds(),
                        turn.cancellationRequested(), Optional.empty(), turn.plan(), turn.planTruncated(), turn.subagents(), turn.subagentsTruncated(),
                        turn.activity(), turn.activityCount()));
            }
            else if (current.filter(turn -> !turn.activity().isEmpty()).isPresent()) {
                CurrentTurn turn = current.orElseThrow();
                current = Optional.of(new CurrentTurn(turn.turnId(), turn.state(), turn.createdAt(), turn.startedAt(), turn.elapsedMilliseconds(),
                        turn.cancellationRequested(), turn.request(), turn.plan(), turn.planTruncated(), turn.subagents(), turn.subagentsTruncated(),
                        turn.activity().subList(0, turn.activity().size() - 1), turn.activityCount()));
            }
            else if (current.flatMap(CurrentTurn::plan).filter(plan -> !plan.isEmpty()).isPresent()) {
                CurrentTurn turn = current.orElseThrow();
                List<PlanStep> plan = turn.plan().orElseThrow();
                current = Optional.of(new CurrentTurn(turn.turnId(), turn.state(), turn.createdAt(), turn.startedAt(), turn.elapsedMilliseconds(),
                        turn.cancellationRequested(), turn.request(), Optional.of(plan.subList(0, plan.size() - 1)), true, turn.subagents(), turn.subagentsTruncated(),
                        turn.activity(), turn.activityCount()));
            }
            else if (current.flatMap(CurrentTurn::subagents).filter(items -> !items.isEmpty()).isPresent()) {
                CurrentTurn turn = current.orElseThrow();
                List<CurrentSubagent> items = turn.subagents().orElseThrow();
                current = Optional.of(new CurrentTurn(turn.turnId(), turn.state(), turn.createdAt(), turn.startedAt(), turn.elapsedMilliseconds(),
                        turn.cancellationRequested(), turn.request(), turn.plan(), turn.planTruncated(), Optional.of(items.subList(0, items.size() - 1)), true,
                        turn.activity(), turn.activityCount()));
            }
            else if (!subagents.isEmpty()) {
                subagents.removeLast();
                subagentsTruncated = true;
            }
            else if (!inputs.isEmpty()) {
                inputs.removeLast();
                queueTruncated = true;
            }
            else if (!decisions.isEmpty()) {
                decisions.removeLast();
                unavailable = true;
            }
            else {
                throw new IllegalStateException("Task identity does not fit the companion display budget");
            }
        }
    }

    /**
     * The pull requests the Mac's task panel switcher lists, in its order, read from stored rows only. The list is a convenience; a read that
     * fails leaves it out rather than the task.
     */
    private List<RelatedPullRequest> relatedPullRequests(String workspaceId, TaskId id)
    {
        try {
            return related.list(workspaceId, id.toString()).stream().limit(30).map(CompanionTaskReader::relatedPullRequest).collect(toImmutableList());
        }
        catch (RuntimeException unavailable) {
            return ImmutableList.of();
        }
    }

    private static RelatedPullRequest relatedPullRequest(RelatedPullRequests.Item item)
    {
        Optional<LinkedPullRequest> pullRequest = item.pullRequest();
        Optional<RelatedPullRequests.TaskRef> task = item.task().filter(ref -> identity(ref.taskId()) && identity(ref.workspaceId()));
        String title = pullRequest.map(LinkedPullRequest::title).or(() -> task.map(RelatedPullRequests.TaskRef::title)).orElse("");
        Optional<String> state = pullRequest.map(value -> value.state().toLowerCase(Locale.ROOT))
                .map(value -> ImmutableSet.of("open", "closed", "merged").contains(value) ? value : "unknown");
        return new RelatedPullRequest(item.relation().name(), text(item.repo(), 1600), pullRequest.map(LinkedPullRequest::number), text(title, 2000), state,
                pullRequest.map(LinkedPullRequest::draft).orElse(false), task.map(RelatedPullRequests.TaskRef::taskId), task.map(RelatedPullRequests.TaskRef::workspaceId),
                task.map(ref -> text(ref.state(), 32)));
    }

    private CurrentTurn currentTurn(AgentTurn turn, long now)
    {
        Optional<List<PlanStep>> plan = turn.plan().map(items -> items.stream().limit(32)
                .map(item -> new PlanStep(text(item.text(), 2000), item.state().name())).collect(toImmutableList()));
        boolean truncated = turn.plan().map(items -> items.size() > 32 || items.stream().limit(32)
                .anyMatch(item -> !text(item.text(), 2000).equals(item.text()))).orElse(false);
        Optional<List<CurrentSubagent>> children = turn.subagents().map(snapshot -> snapshot.children().stream()
                .map(child -> new CurrentSubagent(child.id(), child.parentId(), child.label(), child.state().name(), child.observedAt().toEpochMilli()))
                .collect(toImmutableList()));
        Steps steps = steps(turn);
        return new CurrentTurn(turn.id().toString(), turn.state().name(), turn.createdAt().toEpochMilli(), turn.startedAt().map(Instant::toEpochMilli),
                Math.max(0, now - turn.startedAt().orElse(turn.createdAt()).toEpochMilli()), turn.cancellationRequestedAt().isPresent(), currentRequest(turn), plan, truncated,
                children, turn.subagents().map(snapshot -> snapshot.truncated()).orElse(false), steps.newest(), steps.count());
    }

    private record Steps(List<ActivityStep> newest, int count) {}

    /**
     * The turn's own steps in the newest page of its log, newest first, each named once by its first event and given its latest
     * state, as a task card's step line names it: what it read, searched, edited or ran.
     */
    private Steps steps(AgentTurn turn)
    {
        List<AgentEventEnvelope> events;
        try {
            events = logs.readHistory(turn.taskId(), OptionalLong.empty(), OptionalLong.empty()).events();
        }
        catch (AgentStorageException | InvalidAgentRequestException ignored) {
            // The steps are a convenience; a damaged log leaves them out rather than the task.
            return new Steps(ImmutableList.of(), 0);
        }
        Map<String, ActivityStep> byItem = new LinkedHashMap<>();
        for (AgentEventEnvelope event : events) {
            if (event.turnId().filter(turn.id()::equals).isEmpty() || event.source().parentProviderThreadId().isPresent()) {
                continue;
            }
            String item = event.source().providerThreadId().orElse("") + "\n" + event.source().providerItemId().orElse(event.eventId().toString());
            step(event).ifPresent(step -> byItem.merge(item, step, (first, later) -> new ActivityStep(first.kind(), first.target(), later.state(), first.at())));
        }
        List<ActivityStep> all = ImmutableList.copyOf(byItem.values()).reverse();
        return new Steps(all.stream().limit(8).collect(toImmutableList()), all.size());
    }

    private static Optional<ActivityStep> step(AgentEventEnvelope event)
    {
        long at = event.occurredAt().toEpochMilli();
        return switch (event.payload()) {
            case AgentEventPayload.CommandActivity command -> Optional.of(command(command, at));
            case AgentEventPayload.FileActivity file -> Optional.of(new ActivityStep(switch (file.change()) {
                case ADDED -> "add";
                case MODIFIED -> "edit";
                case DELETED -> "delete";
                case RENAMED -> "rename";
            }, target(file.relativePath()), state(file.state()), at));
            case AgentEventPayload.ToolActivity tool when !AgentEventPayload.CONTEXT_COMPACTION.equals(tool.name()) -> Optional.of(new ActivityStep(switch (tool.name()) {
                case "Read" -> "read";
                case "Grep", "Web search", "WebSearch", "WebFetch" -> "search";
                case "Glob" -> "list";
                default -> "tool";
            }, target(tool.summary().isBlank() ? tool.name() : tool.summary()), state(tool.state()), at));
            default -> Optional.empty();
        };
    }

    /** A command named as the desktop names it: what it parsed as reading, listing or searching, else its own label or command line. */
    private static ActivityStep command(AgentEventPayload.CommandActivity command, long at)
    {
        String state = state(command.state());
        Optional<AgentEventPayload.CommandAction> parsed = command.description().isPresent() ? Optional.empty()
                : command.actions().stream().filter(action -> action.kind() != AgentEventPayload.CommandActionKind.OTHER).findFirst();
        if (parsed.isPresent()) {
            AgentEventPayload.CommandAction action = parsed.orElseThrow();
            return switch (action.kind()) {
                case READ -> new ActivityStep("read", target(action.name().or(action::path).orElse("file")), state, at);
                case LIST_FILES -> new ActivityStep("list", target(action.name().or(action::path).orElse("files")), state, at);
                case SEARCH -> new ActivityStep("search", target(action.query().or(action::name).orElse("files") + action.path().map(path -> " in " + path).orElse("")), state, at);
                case OTHER -> throw new IllegalStateException("A parsed action is never OTHER");
            };
        }
        List<String> argv = command.argv();
        // A login shell's command line is the command inside it.
        String line = argv.size() == 3 && argv.get(0).matches("\\S*/(ba|z)?sh") && argv.get(1).matches("-l?c") ? argv.get(2) : String.join(" ", argv);
        return new ActivityStep("run", target(command.description().orElse(line.isBlank() ? "command" : line)), state, at);
    }

    private static String target(String value)
    {
        String line = value.strip().lines().findFirst().orElse("");
        return text(line.isEmpty() ? "…" : line, 300);
    }

    private static String state(AgentEventPayload.ActivityState state)
    {
        return switch (state) {
            case STARTED, PROGRESS -> "running";
            case COMPLETED -> "done";
            case FAILED -> "failed";
        };
    }

    private Optional<OriginalRequest> originalRequest(TaskId taskId)
    {
        return outbox.firstUserMessage(taskId).filter(entry -> entry.taskId().equals(taskId) && entry.turnId().isPresent())
                .flatMap(entry -> input(entry, false).map(value -> {
                    String turnId = entry.turnId().orElseThrow().toString();
                    return new OriginalRequest(turnId, value.text(), value.truncated(), evidence.label(taskId, turnId, value.text()));
                }));
    }

    private Optional<CurrentRequest> currentRequest(AgentTurn turn)
    {
        List<AgentInputDelivery> confirmed = deliveries.latestDelivered(turn.taskId(), turn.id());
        if (!confirmed.isEmpty()) {
            AgentInputDelivery latest = confirmed.getFirst();
            // Equal admission and completion timestamps do not prove which guidance was latest.
            if (!latest.taskId().equals(turn.taskId()) || !latest.turnId().equals(turn.id()) || latest.state() != AgentInputDelivery.State.DELIVERED
                    || (confirmed.size() > 1 && latest.createdAt().equals(confirmed.get(1).createdAt()) && latest.updatedAt().equals(confirmed.get(1).updatedAt()))) {
                return Optional.empty();
            }
            // A missing latest blob must not make earlier input appear to be current.
            return outbox.find(EventId.steerMessage(latest.id())).filter(entry -> entry.taskId().equals(turn.taskId()) && entry.turnId().equals(Optional.of(turn.id())))
                    .flatMap(entry -> input(entry, true));
        }
        if (turn.idempotencyKey().startsWith("queue:")) {
            return queuedRequest(turn);
        }
        return outbox.firstUserMessage(turn.taskId(), turn.id())
                .filter(entry -> entry.taskId().equals(turn.taskId()) && entry.turnId().equals(Optional.of(turn.id())))
                .flatMap(entry -> input(entry, false));
    }

    private Optional<CurrentRequest> queuedRequest(AgentTurn turn)
    {
        String[] parts = turn.idempotencyKey().split(":", -1);
        if (parts.length != 3 || !parts[2].equals(turn.id().toString())) {
            return Optional.empty();
        }
        QueuedInputId queueId;
        try {
            queueId = QueuedInputId.valueOf(parts[1]);
        }
        catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
        if (!parts[1].equals(queueId.toString())) {
            return Optional.empty();
        }
        return queues.find(queueId).filter(value -> value.taskId().equals(turn.taskId()) && value.turnId().equals(Optional.of(turn.id()))
                        && (value.state() == QueuedAgentInput.State.STARTING || value.state() == QueuedAgentInput.State.STARTED))
                .flatMap(value -> value.messageEventId().flatMap(outbox::find).filter(entry -> entry.taskId().equals(turn.taskId()) && entry.turnId().isPresent()
                                && entry.payload() instanceof AgentEventOutboxPayload.UserMessageBlob blob
                                && blob.deliveryKind() == DeliveryKind.QUEUED && blob.textBlob().equals(value.textBlob()))
                        .flatMap(entry -> input(entry, false)));
    }

    private Optional<CurrentRequest> input(AgentEventOutboxEntry entry, boolean steer)
    {
        if (!entry.source().equals(AgentEventSource.root()) || !(entry.payload() instanceof AgentEventOutboxPayload.UserMessageBlob blob)
                || (blob.deliveryKind() == DeliveryKind.STEER) != steer) {
            return Optional.empty();
        }
        BlobRef reference = blob.textBlob();
        if (reference.size() > 1024 * 1024) {
            return Optional.empty();
        }
        try {
            // TaskLogStore validates ownership, the exact file size and its own hard read limit.
            ByteBuffer bytes = logs.readBlob(entry.taskId(), reference);
            String source = StandardCharsets.UTF_8.newDecoder().decode(bytes).toString();
            String displayed = text(source, 16 * 1024);
            return Optional.of(new CurrentRequest(steer ? "steer" : "turn", displayed, !displayed.equals(source)));
        }
        catch (AgentStorageException | CharacterCodingException unavailable) {
            return Optional.empty();
        }
    }

    private Optional<Result> result(AgentTurn turn, long expiresAt)
    {
        return turn.developmentResult().map(report -> {
            String source = report.message().orElse(report.readyForDelivery() ? "The latest turn is ready for delivery." : "The latest turn needs more work.");
            String displayed = text(source, 16 * 1024);
            return new Result(Optional.of(turn.id().toString()), displayed, Optional.of(report.readyForDelivery()),
                    turn.endedAt().orElse(turn.createdAt()).toEpochMilli(), expiresAt, !displayed.equals(source), Optional.empty(), Optional.empty(), Optional.empty(),
                    Optional.empty(), 0, Optional.empty(), Optional.empty(), ImmutableList.of());
        });
    }

    /** A review's latest verdict, in its own combined words; the findings it stands by come with the evidence. */
    private Optional<Result> verdict(AgentTask task, long expiresAt)
    {
        return reviews.findReviewByTask(task.id().toString()).flatMap(AgentReview::latestCompletedRunId).flatMap(reviews::findRun)
                .filter(run -> run.endedAt().isPresent()).map(run -> {
                    String source = run.summary().map(ReviewSummary::combinedResult).filter(text -> !text.isBlank()).orElse("The review reached its verdict.");
                    String displayed = text(source, 16 * 1024);
                    return new Result(Optional.ofNullable(run.turnIds().isEmpty() ? null : run.turnIds().getLast()), displayed, Optional.empty(),
                            run.endedAt().orElseThrow().toEpochMilli(), expiresAt, !displayed.equals(source), Optional.empty(), Optional.empty(), Optional.empty(),
                            Optional.empty(), 0, Optional.empty(), Optional.empty(), ImmutableList.of());
                });
    }

    private static Result withEvidence(Result result, CompanionResultEvidence.Evidence evidence, int turns)
    {
        return new Result(result.turnId(), result.text(), result.readyForDelivery(), result.updatedAt(), result.expiresAt(), result.truncated(),
                evidence.checks(), evidence.lines(), evidence.commits(), evidence.pullRequest(), turns, evidence.findings(), result.summary(), result.suggestions());
    }

    /**
     * What Continue offers on the phone: the question the turn ended on and its answers, or else the Assistant's read of the finish, in
     * one sentence, and the next steps it suggests. Both stay empty while the Assistant is still reading the result.
     */
    private Result withNext(Result result, TaskId id)
    {
        Optional<DevelopmentQuestion> asked = result.turnId().map(TurnId::valueOf).flatMap(turns::find).flatMap(AgentTurn::developmentResult)
                .filter(DevelopmentResultReport::asks).flatMap(DevelopmentResultReport::question);
        Optional<AssistantReport> read = asked.isPresent() ? Optional.empty() : notices.taskAlerts(ImmutableList.of(id)).stream()
                .filter(notice -> notice.kind() == AppNotice.Kind.TURN_FINISHED || notice.kind() == AppNotice.Kind.QUESTION)
                .flatMap(notice -> notice.report().stream()).findFirst();
        Optional<String> summary = asked.map(DevelopmentQuestion::text).or(() -> read.flatMap(AssistantReport::assessment).map(CompanionTaskReader::firstSentence))
                .map(text -> ContextText.excerpt(text, 512)).filter(text -> !text.isBlank());
        // The phone takes at most three distinct answers of at most 256 bytes each, and refuses the whole read otherwise.
        List<String> suggestions = asked.map(DevelopmentQuestion::options).or(() -> read.map(AssistantReport::options)).orElse(ImmutableList.of()).stream()
                .filter(option -> !option.isBlank() && option.getBytes(StandardCharsets.UTF_8).length <= 256).distinct().limit(3).collect(toImmutableList());
        return new Result(result.turnId(), result.text(), result.readyForDelivery(), result.updatedAt(), result.expiresAt(), result.truncated(), result.checks(),
                result.lines(), result.commits(), result.pullRequest(), result.turns(), result.findings(), summary, suggestions);
    }

    private static String firstSentence(String text)
    {
        String flat = text.strip().replaceAll("\\s+", " ");
        Matcher end = SENTENCE_END.matcher(flat);
        return end.find() ? flat.substring(0, end.end()) : flat;
    }

    private Optional<Decision> decision(AgentApproval approval)
    {
        try {
            ProviderApprovalRequest card = approval.request().providerRequest();
            if (mapper.writeValueAsBytes(card).length > 64 * 1024 || card.requestedPermissions().size() > 32
                    || card.scope().filter(scope -> scope.hosts().size() > 32).isPresent()) {
                return Optional.empty();
            }
            List<Question> questions = card.requestedPermissions().contains(ProviderApprovalRequest.QUESTION_TOOL) ? questions(mapper, card.detail()) : ImmutableList.of();
            List<String> choices = card.availableDecisions().stream().filter(value -> value != ProviderApprovalRequest.Decision.ALLOW_FOR_TASK)
                    .map(value -> value == ProviderApprovalRequest.Decision.ALLOW_ONCE ? "allowOnce" : "deny").collect(toImmutableList());
            Optional<Scope> scope = card.scope().map(value -> new Scope(value.operation().key(), value.hosts(), value.repository()));
            return Optional.of(new Decision(approval.request().id().toString(), approval.request().taskId().toString(), approval.request().turnId().toString(),
                    questions.isEmpty() ? "approval" : "question", card.title(), card.detail(), card.requestedPermissions(), scope, card.sandboxed(), card.command(),
                    choices, approval.request().expiresAt().toEpochMilli(), questions));
        }
        catch (IOException | IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }

    /** The card's questions as the phone shows and answers them; each id is the one the executor checks an answer against. */
    static List<Question> questions(ObjectMapper mapper, String detail)
            throws IOException
    {
        JsonNode source = mapper.readTree(detail).path("questions");
        checkArgument(source.isArray() && !source.isEmpty() && source.size() <= 16, "Question card is not displayable");
        List<Question> result = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (JsonNode value : source) {
            String question = requiredText(value, "question");
            String id = UUID.nameUUIDFromBytes(question.getBytes(StandardCharsets.UTF_8)).toString();
            checkArgument(ids.add(id), "Duplicate question");
            JsonNode options = value.path("options");
            checkArgument(options.isArray() && options.size() <= 32, "Question options are not displayable");
            List<Option> offered = new ArrayList<>();
            for (JsonNode option : options) {
                offered.add(new Option(requiredText(option, "label"), optionalText(option, "description")));
            }
            checkArgument(!value.has("multiSelect") || value.get("multiSelect").isBoolean(), "Question selection type is invalid");
            result.add(new Question(id, question, optionalText(value, "header"), value.path("multiSelect").asBoolean(false), true, offered));
        }
        return result;
    }

    private static String requiredText(JsonNode value, String field)
    {
        String text = optionalText(value, field);
        checkArgument(!text.isBlank(), "Question text is missing");
        return text;
    }

    private static String optionalText(JsonNode value, String field)
    {
        checkArgument(!value.has(field) || value.get(field).isTextual(), "Question text has an invalid type");
        return value.path(field).asText("");
    }
}
