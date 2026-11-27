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

import io.github.shiftinglabs.shifting.core.domain.LessonDraft;
import io.github.shiftinglabs.shifting.core.store.LessonDraftStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.LessonDraftEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.LessonDraftJpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

@Repository
public class SqliteLessonDraftStore
        implements LessonDraftStore
{
    private final LessonDraftJpaRepository drafts;

    public SqliteLessonDraftStore(LessonDraftJpaRepository drafts)
    {
        this.drafts = requireNonNull(drafts, "drafts is null");
    }

    @Override
    @Transactional
    public void save(LessonDraft draft)
    {
        drafts.save(LessonDraftEntity.of(draft));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<LessonDraft> find(LocalDate day)
    {
        return drafts.findById(day.toString()).map(LessonDraftEntity::toDomain);
    }
}
