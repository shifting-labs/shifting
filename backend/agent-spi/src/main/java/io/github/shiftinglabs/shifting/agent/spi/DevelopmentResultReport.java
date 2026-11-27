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
package io.github.shiftinglabs.shifting.agent.spi;

import com.google.common.collect.ImmutableList;

import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static java.util.Objects.requireNonNull;

/**
 * A root agent's explicit assessment of its current development turn.
 *
 * @param reviewReplies its answers to the review comments an Auto-Review fix turn asked it to fix
 * @param question the decision a not-ready turn waits on, which cards show instead of the message
 */
public record DevelopmentResultReport(boolean readyForDelivery, Optional<String> message, Optional<DevelopmentLearningSummary> learningSummary,
        List<ReviewThreadReply> reviewReplies, Optional<DevelopmentQuestion> question)
{
    public static final int MAXIMUM_MESSAGE_LENGTH = 4_000;
    public static final int MAXIMUM_REVIEW_REPLIES = 10;

    public DevelopmentResultReport(boolean readyForDelivery, Optional<String> message)
    {
        this(readyForDelivery, message, Optional.empty());
    }

    public DevelopmentResultReport(boolean readyForDelivery, Optional<String> message, Optional<DevelopmentLearningSummary> learningSummary)
    {
        this(readyForDelivery, message, learningSummary, ImmutableList.of());
    }

    public DevelopmentResultReport(boolean readyForDelivery, Optional<String> message, Optional<DevelopmentLearningSummary> learningSummary,
            List<ReviewThreadReply> reviewReplies)
    {
        this(readyForDelivery, message, learningSummary, reviewReplies, Optional.empty());
    }

    public DevelopmentResultReport
    {
        checkOptionalText(message, "message");
        message.ifPresent(value -> checkArgument(value.length() <= MAXIMUM_MESSAGE_LENGTH, "message is too long"));
        requireNonNull(learningSummary, "learningSummary is null");
        reviewReplies = ImmutableList.copyOf(reviewReplies);
        checkArgument(reviewReplies.size() <= MAXIMUM_REVIEW_REPLIES, "too many review replies");
        requireNonNull(question, "question is null");
        checkArgument(!readyForDelivery || question.isEmpty(), "a ready report has no open question");
    }

    /**
     * Whether the turn waits on the user's answer: its question, or whether ByteQuay should push or close, which names that task tool.
     * Holding delivery asks nothing by itself, as when there is nothing to deliver, so no card or queued message waits on it.
     */
    public boolean asks()
    {
        return !readyForDelivery && (question.isPresent() || message.filter(text -> text.contains(TaskPublicationBridge.PUSH_TOOL_NAME)
                || text.contains(TaskPublicationBridge.CLOSE_TOOL_NAME)).isPresent());
    }
}
