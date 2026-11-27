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
import io.github.shiftinglabs.shifting.core.domain.PrReviewState;

import java.time.Instant;
import java.util.Optional;

public record GitHubReview(
        Long id,
        Optional<GitHubUser> user,
        String state,
        String body,
        @JsonProperty("submitted_at") Instant submittedAt,
        @JsonProperty("html_url") String htmlUrl,
        @JsonProperty("commit_id") String commitId)
{
    public PrReviewState toReviewState()
    {
        return new PrReviewState(
                id,
                user.map(GitHubUser::login).orElse(null),
                user.map(GitHubUser::avatarUrl).orElse(null),
                user.filter(GitHubUser::bot).isPresent(),
                state,
                submittedAt,
                body,
                htmlUrl,
                commitId);
    }
}
