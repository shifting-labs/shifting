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
package io.github.shiftinglabs.shifting.agent.core;

/** Hears that a task's event log grew, after the events are persisted and handed to subscribers. */
@FunctionalInterface
public interface AgentEventListener
{
    /** Called on the writing thread, so it must return quickly; a failure is logged and ignored. */
    void appended(TaskId taskId);
}
