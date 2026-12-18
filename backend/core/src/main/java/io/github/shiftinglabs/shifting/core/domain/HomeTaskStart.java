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

import java.time.Instant;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * A task the user's own words in Home started, with no issue, ticket or Slack thread behind it.
 *
 * @param prompt the words, on one line
 */
public record HomeTaskStart(String taskId, String prompt, Instant at)
{
    public static final int PROMPT = 200;

    public HomeTaskStart
    {
        checkText(taskId, "taskId", 64);
        checkArgument(!checkText(prompt, "prompt", PROMPT).contains("\n"), "a prompt is one line");
        requireNonNull(at, "at is null");
    }
}
