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
package io.github.shiftinglabs.shifting.app.service.pr;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.github.shiftinglabs.shifting.core.domain.EventRead;
import io.github.shiftinglabs.shifting.core.domain.PrActivitySummary;
import io.github.shiftinglabs.shifting.core.domain.PrCommitLine;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * A pull request as Needs attention draws it, with the cached facts its card details: nothing here reads the provider. Its attention
 * activity is the latest that ends an acknowledgment. A hosted request names the watched workspace or the account it opens through.
 */
public record AttentionPullRequest(
        @JsonUnwrapped PullRequest pullRequest,
        String headSha,
        String authorAvatarUrl,
        PrActivitySummary latestActivity,
        Instant attentionActivityAt,
        List<PrCommitLine> commitsSinceReview,
        List<String> failingChecks,
        boolean mentioned,
        // What the mention's newest activity says, once read: an alert waits for it, and none is sent when it asks nothing.
        EventRead mentionRead,
        // The inbox last reported it because the viewer commented on it.
        boolean commented,
        // The viewer's own open issue that merging this closes, when someone else opened the pull request.
        Optional<Integer> fixesIssue,
        String workspaceId,
        Long accountId) {}
