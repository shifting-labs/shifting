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

import java.util.List;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;

/** A question the user asked an agent and its finished answer, which are only ever shared together. */
public record TalkExchange(DiscussionMessage question, DiscussionMessage answer)
{
    public TalkExchange
    {
        checkArgument(question.author() == DiscussionMessage.Author.USER && question.error().isEmpty(), "An exchange starts with a question that was answered");
        checkArgument(answer.author() == DiscussionMessage.Author.AGENT, "An exchange ends with the agent's answer");
    }

    /** The answered questions of one thread, in order. One that failed or still waits has no answer after it. */
    public static List<TalkExchange> of(List<DiscussionMessage> messages)
    {
        ImmutableList.Builder<TalkExchange> exchanges = ImmutableList.builder();
        for (int index = 1; index < messages.size(); index++) {
            DiscussionMessage question = messages.get(index - 1);
            DiscussionMessage answer = messages.get(index);
            if (question.author() == DiscussionMessage.Author.USER && question.error().isEmpty() && answer.author() == DiscussionMessage.Author.AGENT) {
                exchanges.add(new TalkExchange(question, answer));
            }
        }
        return exchanges.build();
    }

    /** Not a getter name, so it is never serialized into a payload. */
    public Stream<DiscussionMessage> messages()
    {
        return Stream.of(question, answer);
    }
}
