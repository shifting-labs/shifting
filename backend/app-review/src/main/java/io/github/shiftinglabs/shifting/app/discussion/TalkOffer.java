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
package io.github.shiftinglabs.shifting.app.discussion;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.discussion.DiscussionMessage;
import io.github.shiftinglabs.shifting.core.discussion.TalkAgent;

import java.util.List;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * What the next question to one agent would share of the talk with the other.
 *
 * @param to the agent asked
 * @param messages the newest whole exchanges that fit, oldest first
 * @param total how many messages are new to it, with those that do not fit
 * @param receiver the account the agent runs on, where the messages were written on another
 */
public record TalkOffer(TalkAgent to, List<DiscussionMessage> messages, int total, Optional<String> receiver)
{
    public TalkOffer
    {
        requireNonNull(to, "to is null");
        messages = ImmutableList.copyOf(messages);
        requireNonNull(receiver, "receiver is null");
    }
}
