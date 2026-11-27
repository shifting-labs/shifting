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

import io.github.shiftinglabs.shifting.core.domain.DelegatedPick;
import io.github.shiftinglabs.shifting.core.store.DelegatedPickStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.DelegatedPickEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.DelegatedPickJpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

@Repository
public class SqliteDelegatedPickStore
        implements DelegatedPickStore
{
    private final DelegatedPickJpaRepository picks;

    public SqliteDelegatedPickStore(DelegatedPickJpaRepository picks)
    {
        this.picks = requireNonNull(picks, "picks is null");
    }

    @Override
    @Transactional
    public void save(DelegatedPick pick)
    {
        picks.save(DelegatedPickEntity.of(pick));
    }

    @Override
    public Optional<DelegatedPick> find(String approvalId)
    {
        return picks.findById(approvalId).map(DelegatedPickEntity::toDomain);
    }

    @Override
    public List<DelegatedPick> listAfter(Instant since)
    {
        return picks.findByPickedAtAfterOrderByPickedAt(since).stream().map(DelegatedPickEntity::toDomain).collect(toImmutableList());
    }
}
