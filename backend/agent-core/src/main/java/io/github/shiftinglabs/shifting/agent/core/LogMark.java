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

import java.util.Optional;

/**
 * What a task log's index marks, so a reader finds each turn's words and final message without walking the whole log: each turn's
 * start and end, the user's messages and the final answers, all on the task's own thread; a subagent's events are its own.
 */
public enum LogMark
{
    TURN_STARTED,
    /** A turn completed, failed or was stopped, or was interrupted. */
    TURN_ENDED,
    USER,
    ANSWER;

    public static Optional<LogMark> of(AgentEventEnvelope event)
    {
        if (event.source().parentProviderThreadId().isPresent()) {
            return Optional.empty();
        }
        return switch (event.payload()) {
            case AgentEventPayload.UserMessage ignored -> Optional.of(USER);
            case AgentEventPayload.AssistantMessage ignored -> event.rootAnswer().map(answer -> ANSWER);
            case AgentEventPayload.Lifecycle lifecycle when event.turnId().isPresent() -> switch (lifecycle.phase()) {
                case TURN_STARTED -> Optional.of(TURN_STARTED);
                case TURN_COMPLETED, INTERRUPTED -> Optional.of(TURN_ENDED);
                default -> Optional.empty();
            };
            default -> Optional.empty();
        };
    }
}
