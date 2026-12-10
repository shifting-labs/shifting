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
package io.github.shiftinglabs.shifting.app.workitem;

import io.github.shiftinglabs.shifting.core.domain.CloseRule;

import static java.util.Objects.requireNonNull;

/**
 * Where a work item's close rule stands.
 *
 * @param source what the rule closes: a ticket's key or an issue's number
 * @param detail what it waits on, what was done, or why closing failed, in words
 * @param dismissed the user chose Not now, so no card asks again until the rule changes
 */
public record WorkItemClosing(CloseRule rule, String source, Stage stage, String detail, boolean dismissed)
{
    public WorkItemClosing
    {
        requireNonNull(rule, "rule is null");
        requireNonNull(source, "source is null");
        requireNonNull(stage, "stage is null");
        requireNonNull(detail, "detail is null");
    }

    public enum Stage { WAITING, READY, CLOSED, FAILED }
}
