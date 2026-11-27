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

import io.github.shiftinglabs.shifting.core.domain.TaskPullRequestLink;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;

import java.time.Instant;

@Entity
@Table(name = "task_pull_request_link")
public class TaskPullRequestLinkEntity
        extends AssignedIdEntity<String>
{
    @Id
    @Getter(onMethod_ = @Override)
    private String id;

    @Column(name = "task_id", nullable = false)
    private String taskId;

    @Column(nullable = false)
    private String repo;

    @Column(nullable = false)
    private int number;

    @Column(name = "linked_at", nullable = false)
    private Instant linkedAt;

    public TaskPullRequestLinkEntity() {}

    public static String key(String taskId, String repo, int number)
    {
        return taskId + ":" + repo + "#" + number;
    }

    public static TaskPullRequestLinkEntity fromDomain(TaskPullRequestLink link)
    {
        TaskPullRequestLinkEntity entity = new TaskPullRequestLinkEntity();
        entity.id = key(link.taskId(), link.repo(), link.number());
        entity.taskId = link.taskId();
        entity.repo = link.repo();
        entity.number = link.number();
        entity.linkedAt = link.linkedAt();
        return entity;
    }

    public TaskPullRequestLink toDomain()
    {
        return new TaskPullRequestLink(taskId, repo, number, linkedAt);
    }
}
