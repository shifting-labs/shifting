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

import com.bytequay.agent.core.AgentAttention;
import com.bytequay.agent.core.store.AgentApprovalStore;
import com.bytequay.agent.core.store.AgentAttentionStore;
import com.bytequay.agent.spi.AgentApprovalHandler;
import com.bytequay.agent.spi.ProviderApprovalRequest;
import com.bytequay.app.companion.CompanionAttentionContract.Entry;
import com.bytequay.app.companion.CompanionAttentionContract.Index;
import com.bytequay.core.domain.Workspace;
import com.bytequay.core.store.WorkspaceStore;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableSet;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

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
    static final int MAX_BYTES = 64 * 1024;
    private static final Duration RETENTION = Duration.ofDays(7);

    private final AgentAttentionStore source;
    private final AgentApprovalStore approvals;
    private final WorkspaceStore workspaces;
    private final ObjectMapper mapper;
    private final Clock clock;

    public CompanionAttentionReader(AgentAttentionStore source, AgentApprovalStore approvals, WorkspaceStore workspaces, ObjectMapper mapper, Clock clock)
    {
        this.source = requireNonNull(source, "source is null");
        this.approvals = requireNonNull(approvals, "approvals is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public Index current()
    {
        Instant now = clock.instant();
        Set<String> scope = workspaces.findAll().stream().map(Workspace::id).collect(toImmutableSet());
        List<AgentAttention> decisions = source.decisions(scope, now.minus(AgentApprovalHandler.WAIT), now.minus(RETENTION).minus(AgentApprovalHandler.WAIT), MAX_ENTRIES + 1);
        List<AgentAttention> results = source.results(scope, now.minus(RETENTION), MAX_ENTRIES + 1);
        Set<String> questions = decisions.isEmpty() ? ImmutableSet.of() : approvals.listPending().stream()
                .filter(approval -> approval.request().providerRequest().requestedPermissions().contains(ProviderApprovalRequest.QUESTION_TOOL))
                .map(approval -> approval.request().id().toString()).collect(toImmutableSet());
        List<Entry> ordered = Stream.concat(decisions.stream(), results.stream())
                .filter(row -> scope.contains(row.workspaceId()) && CompanionSnapshotService.identity(row.workspaceId()))
                .map(row -> entry(row, now, questions)).filter(row -> row.expiresAt() > now.toEpochMilli())
                .sorted(comparingInt((Entry row) -> row.status().equals("pending") ? 0 : 1)
                        .thenComparing(comparing(Entry::occurredAt, reverseOrder())).thenComparing(Entry::kind).thenComparing(Entry::id)).toList();
        List<Entry> selected = new ArrayList<>();
        boolean truncated = decisions.size() == MAX_ENTRIES + 1 || results.size() == MAX_ENTRIES + 1;
        for (Entry row : ordered) {
            if (selected.size() >= MAX_ENTRIES) {
                truncated = true;
                continue;
            }
            selected.add(row);
            try {
                if (mapper.writeValueAsBytes(selected).length > MAX_BYTES) {
                    selected.removeLast();
                    truncated = true;
                }
            }
            catch (JsonProcessingException impossible) {
                throw new IllegalStateException("Could not encode companion attention metadata", impossible);
            }
        }
        return new Index(selected, truncated);
    }

    private static Entry entry(AgentAttention row, Instant now, Set<String> questions)
    {
        String title = CompanionSnapshotService.bounded(row.title(), 256);
        if (row.kind() == AgentAttention.Kind.RESULT) {
            // A daily lease avoids rewriting an unchanged active-result index on every heartbeat.
            Instant expires = row.terminalAt().map(value -> value.plus(RETENTION)).orElseGet(() -> now.truncatedTo(ChronoUnit.DAYS).plus(30, ChronoUnit.DAYS));
            long revision = row.turnId().isPresent() ? 0 : row.terminalAt().orElseThrow().toEpochMilli();
            return new Entry(row.id(), "result", row.workspaceId(), row.taskId().toString(), row.turnId().map(Object::toString), Optional.empty(),
                    title, row.occurredAt().toEpochMilli(), revision, "available", expires.toEpochMilli(), Optional.empty(), Optional.empty());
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
        return new Entry(row.id(), "decision", row.workspaceId(), row.taskId().toString(), row.turnId().map(Object::toString), Optional.of(row.id()),
                title, row.occurredAt().toEpochMilli(), revision, status, expires, Optional.of(deadline.toEpochMilli()),
                Optional.of(questions.contains(row.id()) ? "question" : "approval").filter(ignored -> status.equals("pending")));
    }
}
