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

import io.github.shiftinglabs.codej.Usage;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewTokens;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import static io.github.shiftinglabs.shifting.app.utils.Locks.withLock;
import static java.util.Objects.requireNonNull;

/**
 * Adds what a review's second reader or checker session used to its run. A run's writes check its version, so this one takes the
 * review's lock and reads the run afresh, as the review's own writes do.
 */
@Component
public class ReviewHelperTokens
{
    private static final Logger log = LoggerFactory.getLogger(ReviewHelperTokens.class);

    private final AgentReviewStore store;
    private final ReviewLocks locks;

    public ReviewHelperTokens(AgentReviewStore store, ReviewLocks locks)
    {
        this.store = requireNonNull(store, "store is null");
        this.locks = requireNonNull(locks, "locks is null");
    }

    public void add(String reviewId, String runId, Usage used)
    {
        ReviewTokens tokens = new ReviewTokens(used.inputTokens(), used.cachedInputTokens(), used.outputTokens());
        if (tokens.equals(ReviewTokens.NONE)) {
            return;
        }
        try {
            withLock(locks.lock(reviewId), () -> {
                store.findRun(runId).ifPresent(run -> store.updateRun(run.withHelperTokensAdded(tokens)));
            });
        }
        catch (RuntimeException failure) {
            // A count lost here only understates the review's cost; what the session found must still reach the run.
            log.warn("Review {} could not keep its helper session's tokens: {}", reviewId, failure.toString());
        }
    }
}
