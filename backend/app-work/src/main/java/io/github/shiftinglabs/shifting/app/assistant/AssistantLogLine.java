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
package io.github.shiftinglabs.shifting.app.assistant;

import static java.util.Objects.requireNonNull;

/**
 * One line of what a reply does while it is being written.
 *
 * @param text a tool call's name and arguments, or the end of what the agent wrote
 */
public record AssistantLogLine(Kind kind, String text)
{
    public AssistantLogLine
    {
        requireNonNull(kind, "kind is null");
        requireNonNull(text, "text is null");
    }

    public enum Kind
    {
        /** A tool call that has not answered yet. */
        CALLING,
        CALLED,
        FAILED,
        /** A summary of the model's reasoning, which only some providers send. */
        THINKING,
        WRITING,
        /** Why the provider is slow, such as a retried request. */
        NOTICE
    }
}
