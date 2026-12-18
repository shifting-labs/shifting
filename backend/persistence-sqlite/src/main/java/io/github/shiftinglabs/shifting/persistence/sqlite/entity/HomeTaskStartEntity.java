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

import io.github.shiftinglabs.shifting.core.domain.HomeTaskStart;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "home_task_start")
public class HomeTaskStartEntity
{
    @Id
    @Column(name = "task_id", length = 64)
    private String taskId;

    @Column(nullable = false, length = HomeTaskStart.PROMPT)
    private String prompt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected HomeTaskStartEntity() {}

    public HomeTaskStartEntity(HomeTaskStart start)
    {
        taskId = start.taskId();
        prompt = start.prompt();
        createdAt = start.at();
    }

    public HomeTaskStart toDomain()
    {
        return new HomeTaskStart(taskId, prompt, createdAt);
    }
}
