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
package io.github.shiftinglabs.shifting.agent.core.store;

import io.github.shiftinglabs.shifting.agent.core.AgentEventOutboxEntry;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;

import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface AgentEventOutboxStore
{
    void insert(AgentEventOutboxEntry entry);

    Optional<AgentEventOutboxEntry> find(EventId eventId);

    /** First admitted user input, including appended entries, without reading task history. */
    Optional<AgentEventOutboxEntry> firstUserMessage(TaskId taskId);

    /** First admitted input for this exact turn; a queued retry may instead reference its queue row's earlier event. */
    Optional<AgentEventOutboxEntry> firstUserMessage(TaskId taskId, TurnId turnId);

    List<AgentEventOutboxEntry> listPending(int limit);

    List<AgentEventOutboxEntry> listPendingExcluding(Set<TaskId> excludedTasks, int limit);

    List<AgentEventOutboxEntry> listPending(TaskId taskId, int limit);

    boolean hasPending(TaskId taskId);

    void markAppended(EventId eventId, long sequence);
}
