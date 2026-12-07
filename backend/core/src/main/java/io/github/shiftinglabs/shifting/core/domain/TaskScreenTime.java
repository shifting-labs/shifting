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
package io.github.shiftinglabs.shifting.core.domain;

import java.time.LocalDate;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * Time a task was in front of the user on one of their local days: its page, editor or terminal was showing while
 * Shifting was the active app and they had used the mouse or keyboard within the last minute.
 */
public record TaskScreenTime(String taskId, LocalDate day, Surface surface, long seconds)
{
    public TaskScreenTime
    {
        checkText(taskId, "taskId", 200);
        requireNonNull(day, "day is null");
        requireNonNull(surface, "surface is null");
        checkArgument(seconds >= 0, "seconds is negative");
    }

    public enum Surface
    {
        PAGE,
        EDITOR,
        TERMINAL,
    }
}
