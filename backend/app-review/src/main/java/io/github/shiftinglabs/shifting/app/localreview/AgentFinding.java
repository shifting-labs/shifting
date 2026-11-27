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
package io.github.shiftinglabs.shifting.app.localreview;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.review.ReviewMessage;

import java.util.List;

import static java.util.Objects.requireNonNull;

/** One review finding with the review that owns it and the finding's private discussion, oldest message first. */
public record AgentFinding(AgentReview review, ReviewFinding finding, List<ReviewMessage> messages)
{
    public AgentFinding
    {
        requireNonNull(review, "review is null");
        requireNonNull(finding, "finding is null");
        messages = ImmutableList.copyOf(messages);
    }
}
