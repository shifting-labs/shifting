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

import io.github.shiftinglabs.shifting.core.domain.SlackHandoff;
import io.github.shiftinglabs.shifting.core.store.SlackHandoffStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.SlackHandoffEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.SlackHandoffJpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

// ponytail: rows are never pruned; one per hand-off the user asks for, so they stay few.
@Repository
public class SqliteSlackHandoffStore
        implements SlackHandoffStore
{
    private final SlackHandoffJpaRepository handoffs;

    public SqliteSlackHandoffStore(SlackHandoffJpaRepository handoffs)
    {
        this.handoffs = requireNonNull(handoffs, "handoffs is null");
    }

    @Override
    public Optional<SlackHandoff> find(String card)
    {
        return handoffs.findById(card).map(SlackHandoffEntity::toDomain);
    }

    @Override
    public List<SlackHandoff> all()
    {
        return handoffs.findAll().stream().map(SlackHandoffEntity::toDomain).collect(toImmutableList());
    }

    @Override
    @Transactional
    public void save(SlackHandoff handoff)
    {
        handoffs.save(SlackHandoffEntity.of(handoff));
    }
}
