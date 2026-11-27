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
package io.github.shiftinglabs.shifting.persistence.sqlite.entity;

import io.github.shiftinglabs.shifting.core.domain.LessonDraft;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "lesson_draft")
public class LessonDraftEntity
{
    // The ISO day: one draft a day.
    @Id
    @Column(name = "draft_day")
    private String day;

    @Column(name = "draft", nullable = false, columnDefinition = "TEXT")
    @JdbcTypeCode(SqlTypes.JSON)
    private LessonDraft draft;

    public LessonDraftEntity() {}

    public static LessonDraftEntity of(LessonDraft draft)
    {
        LessonDraftEntity entity = new LessonDraftEntity();
        entity.day = draft.day().toString();
        entity.draft = draft;
        return entity;
    }

    public LessonDraft toDomain()
    {
        return draft;
    }
}
