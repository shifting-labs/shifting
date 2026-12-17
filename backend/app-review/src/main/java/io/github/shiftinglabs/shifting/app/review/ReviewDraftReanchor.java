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

import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.core.domain.DiffCommit;
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import io.github.shiftinglabs.shifting.core.domain.PrRawDetail;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewDraftItem;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

/** A rebase can drop the reviewed commit while preserving every line the comments refer to. */
final class ReviewDraftReanchor
{
    private ReviewDraftReanchor() {}

    static Optional<String> replacementHead(PullRequestRead route, PullRequestService pullRequests, AgentReviewStore reviews, List<ReviewDraftItem> missing)
    {
        if (missing.isEmpty() || missing.getFirst().commitId().isEmpty()) {
            return Optional.empty();
        }
        String original = missing.getFirst().commitId().orElseThrow();
        if (missing.stream().anyMatch(item -> item.findingId().isEmpty() || item.replyToCommentId().isPresent() || item.commitId().filter(original::equals).isEmpty())) {
            return Optional.empty();
        }
        try {
            Optional<PrRawDetail> detail = pullRequests.findStoredDetail(route).map(StoredPrDetail::raw);
            Optional<String> head = detail.map(PrRawDetail::headSha).filter(sha -> !sha.isBlank() && !sha.equals(original));
            if (head.isEmpty()) {
                return Optional.empty();
            }
            PrRawDetail raw = detail.orElseThrow();
            List<DiffCommit> commits = pullRequests.getPullRequestDiffCommits(route);
            // A truncated history cannot establish that the old commit is gone.
            if (commits.isEmpty() || raw.commits().orElse(-1) != commits.size() || !commits.getLast().sha().equals(head.orElseThrow())
                    || commits.stream().anyMatch(commit -> commit.sha().isBlank() || commit.sha().equals(original))
                    || commits.stream().map(DiffCommit::sha).distinct().count() != commits.size()) {
                return Optional.empty();
            }
            List<DiffFile> files = pullRequests.getValidatedPullRequestDiffFiles(route, head.orElseThrow());
            if (files.size() != raw.changedFiles()) {
                return Optional.empty();
            }
            ReviewDiffAnchors diff = ReviewDiffAnchors.of(files);
            return missing.stream().allMatch(item -> unchanged(item, reviews, diff)) ? head : Optional.empty();
        }
        catch (ResponseStatusException | NumberFormatException unavailable) {
            return Optional.empty();
        }
    }

    private static boolean unchanged(ReviewDraftItem item, AgentReviewStore reviews, ReviewDiffAnchors diff)
    {
        return item.findingId().flatMap(reviews::findFinding)
                .filter(finding -> finding.revision() == item.findingRevision().orElse(-1) && item.commitId().filter(finding.validatedHeadSha()::equals).isPresent())
                .flatMap(ReviewFinding::anchor)
                .filter(anchor -> anchor.path().equals(item.path()) && anchor.side().equals(item.side())
                        && anchor.startLine() == item.startLine().orElse(item.line()) && anchor.endLine() == item.line()
                        && anchor.excerpt().size() == anchor.endLine() - anchor.startLine() + 1 && !diff.rows(anchor, 0).isEmpty())
                .isPresent();
    }
}
