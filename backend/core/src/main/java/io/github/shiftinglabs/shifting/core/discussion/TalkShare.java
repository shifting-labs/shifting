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
package io.github.shiftinglabs.shifting.core.discussion;

import com.google.common.collect.ImmutableList;

import java.time.Instant;
import java.util.List;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * What one agent was given, with one question, of the talk the user had with the other agent. It is saved before that question is sent
 * and never changes: it is what the agent reads, and what the user can open later.
 *
 * @param id the question's own identity, so a question sent again carries the same copy
 * @param talk the comment or the card conversation the messages are from; an agent gets nothing from another one
 * @param taskId the task of the agent that was asked, a review's own task included; only that agent may read it
 * @param from the agent that gave the answers
 * @param exchanges oldest first
 */
public record TalkShare(String id, String talk, String taskId, TalkAgent from, List<TalkExchange> exchanges, Instant createdAt)
{
    public TalkShare
    {
        checkText(id, "id", 100);
        checkText(talk, "talk", 600);
        checkText(taskId, "taskId", 100);
        requireNonNull(from, "from is null");
        exchanges = ImmutableList.copyOf(exchanges);
        checkArgument(!exchanges.isEmpty(), "A copy holds at least one exchange");
        requireNonNull(createdAt, "createdAt is null");
    }

    /** Not a getter name, so it is never serialized into the payload. */
    public List<DiscussionMessage> messages()
    {
        return exchanges.stream().flatMap(TalkExchange::messages).collect(toImmutableList());
    }
}
