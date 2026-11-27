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
package io.github.shiftinglabs.shifting.persistence.sqlite.store;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentAttention;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentAttentionStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.AgentAttentionHead;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.AgentAttentionJpaRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Comparator.comparing;
import static java.util.Comparator.reverseOrder;
import static java.util.Objects.requireNonNull;

@Repository
@Transactional(readOnly = true)
public class SqliteAgentAttentionStore
        implements AgentAttentionStore
{
    private final AgentAttentionJpaRepository repository;

    public SqliteAgentAttentionStore(AgentAttentionJpaRepository repository)
    {
        this.repository = requireNonNull(repository, "repository is null");
    }

    @Override
    public List<AgentAttention> decisions(Set<String> workspaceIds, Instant pendingSince, Instant retainedSince, int limit)
    {
        checkArgument(limit > 0 && limit <= 201, "Attention limit must be between 1 and 201");
        if (workspaceIds.isEmpty()) {
            return ImmutableList.of();
        }
        return repository.decisions(workspaceIds, pendingSince, retainedSince, PageRequest.of(0, limit)).stream()
                .map(row -> head(row, AgentAttention.Kind.DECISION)).collect(toImmutableList());
    }

    @Override
    public List<AgentAttention> results(Set<String> workspaceIds, Instant retainedSince, int limit)
    {
        checkArgument(limit > 0 && limit <= 201, "Attention limit must be between 1 and 201");
        if (workspaceIds.isEmpty()) {
            return ImmutableList.of();
        }
        List<AgentAttentionHead> developed = repository.results(workspaceIds, retainedSince, PageRequest.of(0, limit));
        Set<String> listed = developed.stream().map(AgentAttentionHead::getTaskId).collect(toImmutableSet());
        // A task is one result: a review that also reported development work keeps that row.
        return Stream.concat(developed.stream(), repository.reviewResults(workspaceIds, retainedSince, PageRequest.of(0, limit)).stream()
                        .filter(row -> !listed.contains(row.getTaskId())))
                .sorted(comparing(AgentAttentionHead::getOccurredAt, reverseOrder()).thenComparing(AgentAttentionHead::getTaskId))
                .limit(limit).map(row -> head(row, AgentAttention.Kind.RESULT)).collect(toImmutableList());
    }

    @Override
    public List<AgentAttention> answered(Set<String> workspaceIds, Instant since)
    {
        if (workspaceIds.isEmpty()) {
            return ImmutableList.of();
        }
        return repository.answered(workspaceIds, AgentEventPayload.ApprovalOutcome.ALLOWED, since).stream()
                .map(row -> head(row, AgentAttention.Kind.DECISION)).collect(toImmutableList());
    }

    private static AgentAttention head(AgentAttentionHead row, AgentAttention.Kind kind)
    {
        // Result queries select no approval columns, and asking a projection for a missing alias throws and catches an exception per row.
        boolean decision = kind == AgentAttention.Kind.DECISION;
        return new AgentAttention(row.getId(), kind, row.getWorkspaceId(), TaskId.valueOf(row.getTaskId()),
                Optional.ofNullable(row.getTurnId()).map(TurnId::valueOf), row.getTitle(), row.getOccurredAt(),
                Optional.ofNullable(row.getTerminalAt()), decision ? Optional.ofNullable(row.getResolvedAt()) : Optional.empty(),
                decision ? Optional.ofNullable(row.getOutcome()) : Optional.empty());
    }
}
