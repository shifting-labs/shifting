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
package io.github.shiftinglabs.shifting.app.review;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.ReviewMessage;
import io.github.shiftinglabs.shifting.core.review.ReviewRun;
import io.github.shiftinglabs.shifting.core.review.ReviewStep;

import java.util.Optional;

/**
 * The admitted assignment and arguments of one review-tool call, used under its review lock.
 *
 * @param checker whether the call comes from the checker beside the investigation rather than from the review task's own turn
 */
record ReviewToolCall(
        String tool,
        AgentReview review,
        ReviewRun run,
        Optional<ReviewStep> step,
        Optional<ReviewMessage> discussion,
        Optional<TurnId> turnId,
        ObjectNode arguments,
        boolean checker) {}
