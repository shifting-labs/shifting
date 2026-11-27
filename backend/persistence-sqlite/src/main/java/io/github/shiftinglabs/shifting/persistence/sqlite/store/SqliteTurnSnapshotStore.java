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

import io.github.shiftinglabs.shifting.core.domain.TurnSnapshot;
import io.github.shiftinglabs.shifting.core.store.TurnSnapshotStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.TurnSnapshotEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.TurnSnapshotJpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

import static java.util.Objects.requireNonNull;

@Repository
@Transactional(readOnly = true)
public class SqliteTurnSnapshotStore
        implements TurnSnapshotStore
{
    private final TurnSnapshotJpaRepository snapshots;

    public SqliteTurnSnapshotStore(TurnSnapshotJpaRepository snapshots)
    {
        this.snapshots = requireNonNull(snapshots, "snapshots is null");
    }

    @Override
    public Optional<TurnSnapshot> find(String turnId)
    {
        return snapshots.findById(turnId).map(TurnSnapshotEntity::toDomain);
    }

    @Override
    @Transactional
    public void save(TurnSnapshot snapshot)
    {
        TurnSnapshotEntity entity = snapshots.findById(snapshot.turnId()).orElseGet(() -> new TurnSnapshotEntity(snapshot));
        entity.update(snapshot);
        snapshots.saveAndFlush(entity);
    }
}
