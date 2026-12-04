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
package io.github.shiftinglabs.shifting.app.repository.github;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.Optional;

public record GitHubReviewComment(
        Long id,
        @JsonProperty("node_id") Optional<String> nodeId,
        Optional<GitHubUser> user,
        String body,
        @JsonProperty("created_at") Optional<Instant> createdAt,
        @JsonProperty("html_url") String htmlUrl,
        @JsonProperty("pull_request_review_id") Long reviewId,
        @JsonProperty("in_reply_to_id") Optional<Long> inReplyToId,
        Optional<String> path,
        @JsonProperty("diff_hunk") String diffHunk,
        Optional<Integer> line,
        @JsonProperty("original_line") Optional<Integer> originalLine,
        @JsonProperty("start_line") Optional<Integer> startLine,
        @JsonProperty("original_start_line") Optional<Integer> originalStartLine,
        Optional<String> side,
        @JsonProperty("start_side") Optional<String> startSide,
        Optional<GitHubReactions> reactions) {}
