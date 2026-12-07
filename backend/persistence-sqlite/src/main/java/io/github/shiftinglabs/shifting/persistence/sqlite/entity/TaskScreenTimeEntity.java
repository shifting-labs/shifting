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

import io.github.shiftinglabs.shifting.core.domain.TaskScreenTime;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.LocalDate;

@Entity
@Table(name = "task_screen_time", indexes = {
        @Index(name = "idx_task_screen_time_day", columnList = "local_day"),
        @Index(name = "idx_task_screen_time_task", columnList = "task_id")})
public class TaskScreenTimeEntity
{
    @Id
    private String id;

    @Column(name = "task_id", nullable = false)
    private String taskId;

    // An ISO date sorts and compares as text, like recent_touch.touch_day.
    @Column(name = "local_day", nullable = false)
    private String localDay;

    // Plain text rather than an enum column, so adding a surface needs no schema change.
    @Column(name = "surface", nullable = false)
    private String surface;

    @Column(name = "seconds", nullable = false)
    private long seconds;

    protected TaskScreenTimeEntity() {}

    public static TaskScreenTimeEntity of(TaskScreenTime time)
    {
        TaskScreenTimeEntity entity = new TaskScreenTimeEntity();
        entity.id = idOf(time);
        entity.taskId = time.taskId();
        entity.localDay = time.day().toString();
        entity.surface = time.surface().name();
        entity.seconds = time.seconds();
        return entity;
    }

    public static String idOf(TaskScreenTime time)
    {
        return time.taskId() + "|" + time.day() + "|" + time.surface().name();
    }

    public void add(long more)
    {
        seconds += more;
    }

    public TaskScreenTime toDomain()
    {
        return new TaskScreenTime(taskId, LocalDate.parse(localDay), TaskScreenTime.Surface.valueOf(surface), seconds);
    }
}
