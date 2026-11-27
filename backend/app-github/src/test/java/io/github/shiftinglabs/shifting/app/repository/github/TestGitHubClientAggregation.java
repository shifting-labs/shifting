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

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static io.github.shiftinglabs.shifting.core.domain.PullRequest.Origin.AUTHORED;
import static org.assertj.core.api.Assertions.assertThat;

class TestGitHubClientAggregation
{
    // ── extractRepo ────────────────────────────────────────────────────────────

    @Test
    void testExtractRepoNullReturnsEmpty()
    {
        assertThat(GitHubPullRequestReadClient.extractRepo(null)).isEmpty();
    }

    @Test
    void testExtractRepoValidApiUrl()
    {
        assertThat(GitHubPullRequestReadClient.extractRepo("https://api.github.com/repos/owner/my-repo"))
                .isEqualTo("owner/my-repo");
    }

    @Test
    void testExtractRepoNoReposSegmentReturnsOriginal()
    {
        assertThat(GitHubPullRequestReadClient.extractRepo("https://example.com/something"))
                .isEqualTo("https://example.com/something");
    }

    // ── GitHub error messages ─────────────────────────────────────────────────

    @Test
    void testExtractGitHubErrorMessageNullReturnsEmpty()
    {
        assertThat(GitHubApiSupport.extractGitHubErrorMessage(null)).isEmpty();
        assertThat(GitHubApiSupport.extractGitHubErrorMessage("{\"message\":\" \",\"errors\":[\"detail\"]}")).isEmpty();
    }

    @Test
    void testExtractGitHubErrorMessageUsesTopLevelMessage()
    {
        assertThat(GitHubApiSupport.extractGitHubErrorMessage("{\"message\":\"Validation Failed\"}"))
                .contains("Validation Failed");
    }

    @Test
    void testExtractGitHubErrorMessageIncludesFirstDetailedError()
    {
        assertThat(GitHubApiSupport.extractGitHubErrorMessage("{\"message\":\"Validation Failed\",\"errors\":[{\"message\":\"Can not approve your own pull request\"}]}"))
                .contains("Validation Failed: Can not approve your own pull request");
    }

    @Test
    void testExtractGitHubErrorMessageIncludesFirstTextualError()
    {
        assertThat(GitHubApiSupport.extractGitHubErrorMessage("{\"message\":\"Unprocessable Entity\",\"errors\":[\"Path could not be resolved\"]}"))
                .contains("Unprocessable Entity: Path could not be resolved");
    }

    @Test
    void testExtractGitHubErrorMessageInvalidJsonReturnsEmpty()
    {
        assertThat(GitHubApiSupport.extractGitHubErrorMessage("not-json"))
                .isEmpty();
        assertThat(GitHubApiSupport.extractGitHubErrorMessage("{\"message\":\"Not Found\",\"errors\":{\"message\":\"ignored\"}}")).contains("Not Found");
    }

    // ── search items → PullRequest: merged vs plainly closed ───────────────────

    private static GitHubSearchResponse.Item searchItem(Instant mergedAt)
    {
        return new GitHubSearchResponse.Item(
                1L, 57, "title", "https://github.com/owner/repo/pull/57",
                Instant.parse("2026-08-03T00:00:00Z"), Instant.parse("2026-08-03T03:37:02Z"),
                Instant.parse("2026-08-03T03:37:02Z"), "closed",
                "https://api.github.com/repos/owner/repo", null, null, false,
                mergedAt == null ? null : new GitHubSearchResponse.PullRequestLink(mergedAt), null, null, null, null);
    }

    @Test
    void testSearchItemCarriesMergedAt()
    {
        // Search reports a merged PR as state=closed. Dropping merged_at made
        // every downstream renderer call it "Closed" instead of "Merged".
        assertThat(GitHubPullRequestReadClient.toPullRequest(searchItem(Instant.parse("2026-08-03T03:37:02Z")), AUTHORED).mergedAt())
                .isEqualTo(Instant.parse("2026-08-03T03:37:02Z"));
    }

    @Test
    void testSearchItemWithoutMergeLeavesMergedAtNull()
    {
        assertThat(GitHubPullRequestReadClient.toPullRequest(searchItem(null), AUTHORED).mergedAt()).isNull();
    }
}
