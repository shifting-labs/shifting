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

import io.github.shiftinglabs.shifting.core.domain.CommitDay;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.LocalDate;

@Entity
@Table(name = "commit_day", indexes = @Index(name = "idx_commit_day_day", columnList = "day"))
public class CommitDayEntity
{
    @Id
    private String id;

    // yyyy-MM-dd, which sorts as the dates do.
    @Column(name = "day", nullable = false)
    private String day;

    @Column(name = "repository", nullable = false)
    private String repository;

    @Column(name = "commits", nullable = false)
    private int commits;

    public CommitDayEntity() {}

    public static CommitDayEntity of(CommitDay commits)
    {
        CommitDayEntity entity = new CommitDayEntity();
        entity.id = commits.day() + ":" + commits.repository();
        entity.day = commits.day().toString();
        entity.repository = commits.repository();
        entity.commits = commits.commits();
        return entity;
    }

    public CommitDay toDomain()
    {
        return new CommitDay(LocalDate.parse(day), repository, commits);
    }
}
