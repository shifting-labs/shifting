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

import com.google.common.collect.ImmutableSet;

import java.util.Set;

import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;

/** A step an issue can be at on its hosting server, such as "In review"; its category is the server's key for that kind of step. */
public record IssueStatus(String name, String category)
{
    /** What an issue has where its server tracks only open and closed. */
    public static final IssueStatus OPEN = new IssueStatus("Open", "open");
    public static final IssueStatus DONE = new IssueStatus("Done", "completed");
    public static final IssueStatus NOT_PLANNED = new IssueStatus("Not planned", "not_planned");
    public static final IssueStatus DUPLICATE = new IssueStatus("Duplicate", "duplicate");

    private static final Set<String> CLOSED = ImmutableSet.of("completed", "not_planned", "duplicate");

    public IssueStatus
    {
        checkText(name, "name");
        checkText(category, "category");
    }

    /** Whether an issue at this status is closed. */
    public boolean closes()
    {
        return CLOSED.contains(category);
    }
}
