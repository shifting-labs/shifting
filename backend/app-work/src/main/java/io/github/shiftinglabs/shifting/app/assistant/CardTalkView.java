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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.discussion.TalkOffer;
import io.github.shiftinglabs.shifting.core.discussion.DiscussionMessage;
import io.github.shiftinglabs.shifting.core.discussion.TalkAgent;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * What a card's conversation shows of the messages sent straight to its agents.
 *
 * @param answers by their receipts
 * @param shares what messages shared of the talk with the other agent
 * @param offers what the next message to each agent would share, where the card has both
 * @param startsReview the next message to the reviewer would start a new review, which is given none of the talk
 */
public record CardTalkView(List<Answer> answers, List<Share> shares, List<TalkOffer> offers, boolean startsReview)
{
    public CardTalkView
    {
        answers = ImmutableList.copyOf(answers);
        shares = ImmutableList.copyOf(shares);
        offers = ImmutableList.copyOf(offers);
    }

    /**
     * What became of one message.
     *
     * @param ended whether nothing more comes of it
     * @param text the agent's final answer, unless it gave none or the log no longer holds it
     */
    public record Answer(String receiptId, TalkAgent agent, boolean ended, Optional<String> text, Optional<Instant> at) {}

    public record Share(String itemId, TalkAgent from, List<DiscussionMessage> messages) {}
}
