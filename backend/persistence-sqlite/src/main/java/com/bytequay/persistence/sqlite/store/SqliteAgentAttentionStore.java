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
package com.bytequay.persistence.sqlite.store;

import com.bytequay.agent.core.AgentAttention;
import com.bytequay.agent.core.TaskId;
import com.bytequay.agent.core.TurnId;
import com.bytequay.agent.core.store.AgentAttentionStore;
import com.bytequay.persistence.sqlite.repository.AgentAttentionHead;
import com.bytequay.persistence.sqlite.repository.AgentAttentionJpaRepository;
import com.google.common.collect.ImmutableList;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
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
        return repository.results(workspaceIds, retainedSince, PageRequest.of(0, limit)).stream()
                .map(row -> head(row, AgentAttention.Kind.RESULT)).collect(toImmutableList());
    }

    private static AgentAttention head(AgentAttentionHead row, AgentAttention.Kind kind)
    {
        return new AgentAttention(row.getId(), kind, row.getWorkspaceId(), TaskId.valueOf(row.getTaskId()),
                Optional.ofNullable(row.getTurnId()).map(TurnId::valueOf), row.getTitle(), row.getOccurredAt(),
                Optional.ofNullable(row.getTerminalAt()), Optional.ofNullable(row.getResolvedAt()), Optional.ofNullable(row.getOutcome()));
    }
}
