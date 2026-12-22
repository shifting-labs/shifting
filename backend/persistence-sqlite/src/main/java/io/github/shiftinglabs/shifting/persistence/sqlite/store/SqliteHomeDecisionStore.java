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

import io.github.shiftinglabs.shifting.core.domain.HomeDecision;
import io.github.shiftinglabs.shifting.core.store.HomeDecisionStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.HomeDecisionEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.HomeDecisionJpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

@Repository
public class SqliteHomeDecisionStore
        implements HomeDecisionStore
{
    private final HomeDecisionJpaRepository decisions;

    public SqliteHomeDecisionStore(HomeDecisionJpaRepository decisions)
    {
        this.decisions = requireNonNull(decisions, "decisions is null");
    }

    @Override
    @Transactional
    public void save(HomeDecision decision)
    {
        decisions.save(HomeDecisionEntity.of(decision));
    }

    @Override
    public List<HomeDecision> listAfter(Instant since)
    {
        return decisions.findByDecidedAtAfterOrderByDecidedAtDesc(since).stream().map(HomeDecisionEntity::toDomain).collect(toImmutableList());
    }

    @Override
    @Transactional
    public void delete(String id)
    {
        decisions.deleteById(id);
    }

    @Override
    @Transactional
    public void deleteBefore(Instant before)
    {
        decisions.deleteByDecidedAtBefore(before);
    }
}
