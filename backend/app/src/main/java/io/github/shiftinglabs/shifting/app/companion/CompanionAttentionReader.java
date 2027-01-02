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
package io.github.shiftinglabs.shifting.app.companion;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.AgentAttention;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentAttentionStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentApprovalHandler;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest;
import io.github.shiftinglabs.shifting.app.companion.CompanionAttentionContract.Approval;
import io.github.shiftinglabs.shifting.app.companion.CompanionAttentionContract.Entry;
import io.github.shiftinglabs.shifting.app.companion.CompanionAttentionContract.Index;
import io.github.shiftinglabs.shifting.app.companion.CompanionAttentionContract.Question;
import io.github.shiftinglabs.shifting.app.companion.CompanionTaskContract.Scope;
import io.github.shiftinglabs.shifting.app.home.PullDecisions;
import io.github.shiftinglabs.shifting.app.notices.AppNotice;
import io.github.shiftinglabs.shifting.app.notices.AppNoticeService;
import io.github.shiftinglabs.shifting.app.notices.HomeNotices;
import io.github.shiftinglabs.shifting.app.utils.HiddenMarks;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Comparator.comparing;
import static java.util.Comparator.comparingInt;
import static java.util.Comparator.reverseOrder;
import static java.util.Objects.requireNonNull;

/** The inbox carries references; opening one uses the separately authorized task-detail projection. */
@Service
public class CompanionAttentionReader
{
    static final int MAX_ENTRIES = 200;
    // A notification shows the command right over Allow once. It may show no more than fits on a small iPhone, or the end of it is out of sight.
    private static final int NOTIFICATION_ROWS = 16;
    private static final int NOTIFICATION_COLUMNS = 36;
    static final int MAX_BYTES = 64 * 1024;
    private static final Duration RETENTION = Duration.ofDays(7);

    private final AgentAttentionStore source;
    private final AgentApprovalStore approvals;
    private final WorkspaceStore workspaces;
    private final AppNoticeService notices;
    private final HomeNotices homeNotices;
    private final CompanionHomeTaskCards taskCards;
    private final PullDecisions pullDecisions;
    private final ObjectMapper mapper;
    private final Clock clock;

    public CompanionAttentionReader(AgentAttentionStore source, AgentApprovalStore approvals, WorkspaceStore workspaces, AppNoticeService notices, HomeNotices homeNotices,
            CompanionHomeTaskCards taskCards, PullDecisions pullDecisions, ObjectMapper mapper, Clock clock)
    {
        this.source = requireNonNull(source, "source is null");
        this.approvals = requireNonNull(approvals, "approvals is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.notices = requireNonNull(notices, "notices is null");
        this.homeNotices = requireNonNull(homeNotices, "homeNotices is null");
        this.taskCards = requireNonNull(taskCards, "taskCards is null");
        this.pullDecisions = requireNonNull(pullDecisions, "pullDecisions is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public Index current()
    {
        Instant now = clock.instant();
        Set<String> scope = workspaces.findAll().stream().map(Workspace::id).collect(toImmutableSet());
        List<AgentAttention> decisions = source.decisions(scope, now.minus(AgentApprovalHandler.WAIT), now.minus(RETENTION).minus(AgentApprovalHandler.WAIT), MAX_ENTRIES + 1);
        List<AgentAttention> results = source.results(scope, now.minus(RETENTION), MAX_ENTRIES + 1);
        // A result reaches the phone as it reaches the Mac: delivered work, or a finish the Assistant found needs the user. Others stay quiet.
        // ponytail: reads these tasks' notices on every snapshot; key the set by WriteVersion if snapshots are read often.
        Map<String, AppNotice> reaching = results.isEmpty() ? ImmutableMap.of()
                : pullDecisions.quiet(notices.taskAlerts(results.stream().map(AgentAttention::taskId).distinct().toList())).stream()
                        .filter(AppNoticeService::reaches).collect(toImmutableMap(AppNotice::taskId, notice -> notice, (first, second) -> first));
        Map<String, Instant> cleared = homeNotices.clearedAt(reaching.values());
        Map<String, ProviderApprovalRequest> cards = decisions.isEmpty() ? ImmutableMap.of() : approvals.listPending().stream()
                .collect(toImmutableMap(approval -> approval.request().id().toString(), approval -> approval.request().providerRequest()));
        List<Entry> ordered = Stream.concat(decisions.stream(), results.stream().filter(row -> reaching.containsKey(row.taskId().toString())))
                .filter(row -> scope.contains(row.workspaceId()) && CompanionReadBounds.identity(row.workspaceId()))
                .map(row -> entry(row, now, Optional.ofNullable(cards.get(row.id())), verdict(row, now, reaching), cleared(row, reaching, cleared)))
                .filter(row -> row.expiresAt() > now.toEpochMilli())
                .sorted(comparingInt((Entry row) -> row.status().equals("pending") ? 0 : 1)
                        .thenComparing(comparing(Entry::occurredAt, reverseOrder())).thenComparing(Entry::kind).thenComparing(Entry::id)).toList();
        List<Entry> selected = new ArrayList<>();
        boolean truncated = decisions.size() == MAX_ENTRIES + 1 || results.size() == MAX_ENTRIES + 1;
        // An entry adds its own bytes and, after the first, a comma; encoding the whole list again for each entry made a snapshot quadratic in them.
        int size = encodedSize(ImmutableList.of());
        for (Entry row : ordered) {
            if (selected.size() >= MAX_ENTRIES) {
                truncated = true;
                continue;
            }
            int added = encodedSize(row) + (selected.isEmpty() ? 0 : 1);
            if (size + added > MAX_BYTES) {
                truncated = true;
                continue;
            }
            selected.add(row);
            size += added;
        }
        return new Index(selected, truncated);
    }

    private int encodedSize(Object value)
    {
        try {
            return mapper.writeValueAsBytes(value).length;
        }
        catch (JsonProcessingException impossible) {
            throw new IllegalStateException("Could not encode companion attention metadata", impossible);
        }
    }

    /** A lone question the phone can show whole; other cards wait for the task read, which the phone answers only one question from anyway. */
    private static Optional<Question> question(String detail)
    {
        try {
            List<CompanionTaskContract.Question> questions = CompanionTaskReader.questions(detail);
            if (questions.size() != 1) {
                return Optional.empty();
            }
            CompanionTaskContract.Question only = questions.getFirst();
            List<String> labels = only.options().stream().map(CompanionTaskContract.Option::label).toList();
            boolean fits = only.text().getBytes(StandardCharsets.UTF_8).length <= 2048 && labels.size() <= 16 && new HashSet<>(labels).size() == labels.size()
                    && labels.stream().allMatch(label -> label.getBytes(StandardCharsets.UTF_8).length <= 256);
            return fits ? Optional.of(new Question(only.id(), only.text(), labels)) : Optional.empty();
        }
        catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }

    /** Whether a phone that knows this approval only from here, as its notification does, shows all it would allow. */
    static boolean shows(ProviderApprovalRequest card)
    {
        return approval(card).flatMap(Approval::command).isPresent();
    }

    private static int rows(String command)
    {
        return command.lines().mapToInt(line -> Math.max(1, (line.length() + NOTIFICATION_COLUMNS - 1) / NOTIFICATION_COLUMNS)).sum();
    }

    /** An approval's command and where it runs; one too long to carry is left out, and what asks for no command says so by having none. */
    private static Optional<Approval> approval(ProviderApprovalRequest card)
    {
        Optional<String> command = card.command().map(HiddenMarks::drawn);
        Optional<Scope> scope = CompanionTaskReader.scope(card);
        Optional<String> repository = scope.flatMap(Scope::repository);
        List<String> hosts = scope.map(Scope::hosts).orElse(ImmutableList.of());
        boolean fits = command.stream().allMatch(line -> !line.isBlank() && CompanionReadBounds.complete(line, 2048) && rows(line) <= NOTIFICATION_ROWS)
                && repository.stream().allMatch(value -> CompanionReadBounds.complete(value, 256))
                && hosts.size() <= 32 && hosts.stream().allMatch(host -> CompanionReadBounds.complete(host, 256));
        return fits ? Optional.of(new Approval(command, repository, hosts)) : Optional.empty();
    }

    /**
     * The sentence the row's Home card shows, for the phone's unlocked notification: a pending decision's or a reaching result's. It is a
     * convenience, so a row whose card cannot be read goes without it.
     */
    // ponytail: a stored digest per reaching result on every snapshot; cache by notice id if snapshots read slowly.
    private Optional<String> verdict(AgentAttention row, Instant now, Map<String, AppNotice> reaching)
    {
        try {
            if (row.kind() == AgentAttention.Kind.RESULT) {
                return Optional.ofNullable(reaching.get(row.taskId().toString())).map(taskCards::resultVerdict).filter(verdict -> !verdict.isBlank());
            }
            return row.outcome().isEmpty() && row.occurredAt().plus(AgentApprovalHandler.WAIT).isAfter(now) ? taskCards.decisionVerdict(row.id()) : Optional.empty();
        }
        catch (RuntimeException unreadable) {
            return Optional.empty();
        }
    }

    /** When Home cleared a result's task, on the Mac or a phone; a result that came after the clear was not seen by it. */
    private static Optional<Instant> cleared(AgentAttention row, Map<String, AppNotice> reaching, Map<String, Instant> cleared)
    {
        return Optional.ofNullable(reaching.get(row.taskId().toString())).filter(notice -> row.kind() == AgentAttention.Kind.RESULT).map(notice -> cleared.get(notice.id()))
                .filter(at -> !row.occurredAt().isAfter(at));
    }

    private static Entry entry(AgentAttention row, Instant now, Optional<ProviderApprovalRequest> source, Optional<String> verdict, Optional<Instant> cleared)
    {
        String title = CompanionReadBounds.text(row.title(), 256);
        if (row.kind() == AgentAttention.Kind.RESULT) {
            // A daily lease avoids rewriting an unchanged active-result index on every heartbeat.
            Instant expires = row.terminalAt().map(value -> value.plus(RETENTION)).orElseGet(() -> now.truncatedTo(ChronoUnit.DAYS).plus(30, ChronoUnit.DAYS));
            long revision = row.turnId().isPresent() ? 0 : row.terminalAt().orElseThrow().toEpochMilli();
            return new Entry(row.id(), "result", row.workspaceId(), row.taskId().toString(), row.turnId().map(Object::toString), Optional.empty(),
                    title, row.occurredAt().toEpochMilli(), revision, "available", expires.toEpochMilli(), Optional.empty(), Optional.empty(), Optional.empty(),
                    Optional.empty(), verdict, cleared.map(Instant::toEpochMilli));
        }
        Instant deadline = row.occurredAt().plus(AgentApprovalHandler.WAIT);
        String status = row.outcome().map(value -> switch (value) {
            case ALLOWED -> "resolved";
            case DENIED -> "denied";
            case CANCELLED -> "cancelled";
            case EXPIRED -> "expired";
        }).orElseGet(() -> deadline.isAfter(now) ? "pending" : "expired");
        long revision = row.resolvedAt().map(Instant::toEpochMilli).orElseGet(() -> status.equals("pending") ? 0 : deadline.toEpochMilli());
        long expires = row.resolvedAt().orElse(deadline).plus(RETENTION).toEpochMilli();
        boolean pending = status.equals("pending");
        Optional<ProviderApprovalRequest> card = source.filter(ignored -> pending);
        boolean asks = card.filter(value -> value.requestedPermissions().contains(ProviderApprovalRequest.QUESTION_TOOL)).isPresent();
        Optional<Question> question = card.filter(ignored -> asks).flatMap(value -> question(value.detail()));
        return new Entry(row.id(), "decision", row.workspaceId(), row.taskId().toString(), row.turnId().map(Object::toString), Optional.of(row.id()),
                title, row.occurredAt().toEpochMilli(), revision, status, expires, Optional.of(deadline.toEpochMilli()),
                Optional.of(asks ? "question" : "approval").filter(ignored -> pending), question,
                // A question is its own sentence, and whole here; the Home card cuts a long one.
                card.filter(ignored -> !asks).flatMap(CompanionAttentionReader::approval), verdict.filter(ignored -> pending && question.isEmpty()), Optional.empty());
    }
}
