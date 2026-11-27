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
package io.github.shiftinglabs.shifting.persistence.sqlite.entity;

import com.fasterxml.jackson.core.type.TypeReference;
import io.github.shiftinglabs.shifting.core.review.ReviewDraft;
import io.github.shiftinglabs.shifting.core.review.ReviewDraftItem;
import io.github.shiftinglabs.shifting.core.review.ReviewPublication;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.persistence.sqlite.entity.JsonGuard.REVIEW;

/** The user's local pending review for one pull request; keyed by the hosting repository identity and number so it outlives the cached row. */
@Entity
@Table(name = "pr_review_draft")
public class PrReviewDraftEntity
        extends AssignedIdEntity<String>
{
    private static final TypeReference<List<ReviewDraftItem>> ITEMS = new TypeReference<>() {};
    private static final TypeReference<List<String>> IDS = new TypeReference<>() {};

    @Id
    @Getter(onMethod_ = @Override)
    private String id;

    @Column(nullable = false)
    private String repo;

    @Column(nullable = false)
    private int number;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String body;

    @Column(nullable = false)
    private String event;

    @Column(name = "review_publication_json", columnDefinition = "TEXT")
    private String reviewPublicationJson;

    @Column(name = "items_json", nullable = false, columnDefinition = "TEXT")
    private String itemsJson;

    @Column(name = "summary_finding_ids_json", nullable = false, columnDefinition = "TEXT DEFAULT '[]'")
    private String summaryFindingIdsJson;

    @Column(name = "posted_summary_finding_ids_json", nullable = false, columnDefinition = "TEXT DEFAULT '[]'")
    private String postedSummaryFindingIdsJson;

    @Column(name = "offered_finding_ids_json", nullable = false, columnDefinition = "TEXT DEFAULT '[]'")
    private String offeredFindingIdsJson;

    @Column(name = "last_submission_json", columnDefinition = "TEXT")
    private String lastSubmissionJson;

    @Version
    @Getter
    private long version;

    @Column(nullable = false)
    private Instant updatedAt;

    public PrReviewDraftEntity() {}

    public static PrReviewDraftEntity fromDomain(ReviewDraft draft)
    {
        PrReviewDraftEntity entity = new PrReviewDraftEntity();
        entity.id = draft.id();
        entity.version = draft.version();
        entity.updateFrom(draft);
        return entity;
    }

    public void updateFrom(ReviewDraft draft)
    {
        repo = draft.repo();
        number = draft.number();
        body = draft.body();
        event = draft.event();
        reviewPublicationJson = draft.reviewPublication().map(publication -> REVIEW.write(publication, "review publication")).orElse(null);
        itemsJson = REVIEW.write(draft.items(), "review draft items");
        summaryFindingIdsJson = REVIEW.write(draft.summaryFindingIds(), "review summary findings");
        postedSummaryFindingIdsJson = REVIEW.write(draft.postedSummaryFindingIds(), "posted review summary findings");
        offeredFindingIdsJson = REVIEW.write(draft.offeredFindingIds(), "offered review findings");
        lastSubmissionJson = draft.lastSubmission().map(submission -> REVIEW.write(submission, "review submission")).orElse(null);
        updatedAt = draft.updatedAt();
    }

    public ReviewDraft toDomain()
    {
        return new ReviewDraft(
                id,
                repo,
                number,
                body,
                event,
                Optional.ofNullable(reviewPublicationJson).map(json -> REVIEW.read(json, ReviewPublication.class, "review publication")),
                REVIEW.read(itemsJson, ITEMS, "review draft items"),
                REVIEW.read(summaryFindingIdsJson, IDS, "review summary findings"),
                REVIEW.read(postedSummaryFindingIdsJson, IDS, "posted review summary findings"),
                REVIEW.read(offeredFindingIdsJson, IDS, "offered review findings"),
                Optional.ofNullable(lastSubmissionJson).map(json -> REVIEW.read(json, ReviewDraft.Submission.class, "review submission")),
                version,
                updatedAt);
    }
}
