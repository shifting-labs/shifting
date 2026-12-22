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

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.core.domain.FetchedPullRequest;
import io.github.shiftinglabs.shifting.core.domain.PrActivitySummary;
import io.github.shiftinglabs.shifting.core.domain.PrViewState;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.hosting.HostingPullRequest;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;

@Entity
@Table(
        name = "pull_requests",
        indexes = {
                @Index(name = "idx_pull_requests_repo_number", columnList = "repo, number"),
                @Index(name = "idx_pull_requests_hosting_head_number", columnList = "hosting_repository_id, head_ref, number")},
        uniqueConstraints = @UniqueConstraint(columnNames = {"hosting_repository_id", "number"}))
@Getter
@Setter
public class PullRequestEntity
{
    private static final Duration RERUN_SETTLE = Duration.ofMinutes(1);

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "hosting_repository_id", nullable = false)
    private HostingRepositoryEntity hostingRepository;

    @Column(nullable = false)
    private String repo;

    @Column(nullable = false)
    private int number;

    @Column(nullable = false)
    private String title;

    private String author;

    private String htmlUrl;

    private Instant updatedAt;

    @Column(name = "created_at")
    private Instant createdAt;

    @Column(nullable = false)
    private String origin;

    @Column(nullable = false)
    @JdbcTypeCode(SqlTypes.JSON)
    private List<String> labels;

    @Column(name = "label_colors")
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, String> labelColors;

    @Column(nullable = false)
    private boolean draft;

    /** When this Mac first stored the row. Set once: restamping it on every list pass rewrote each listed row and moved the attention list's version. */
    @Column(nullable = false, updatable = false)
    private Instant syncedAt;

    /** When this Mac first stored the host's current updatedAt; minus updatedAt, how late that change arrived. */
    @Column(name = "update_seen_at")
    private Instant updateSeenAt;

    @Column(name = "dashboard_visible", nullable = false)
    private boolean dashboardVisible;

    @ElementCollection
    @CollectionTable(name = "pr_dashboard_accounts", joinColumns = @JoinColumn(name = "pr_id"), indexes = @Index(columnList = "account_id"))
    @Column(name = "account_id", nullable = false)
    private Set<Long> dashboardAccounts = new HashSet<>();

    /** Set by the sync job from the accompanying detail fetch. NULL when not yet enriched. */
    @Enumerated(EnumType.STRING)
    @Column(name = "ci_status")
    private PullRequestDetail.CiStatus ciStatus;

    /** When this app saw the checks come to {@code ciStatus}, or saw a push whose checks came to it again; NULL until either happens. */
    @Column(name = "ci_status_since")
    private Instant ciStatusSince;

    /** When failed checks were fixed while open, which no provider keeps: each pass after a failure the app saw, whatever ran pending between. */
    @Column(name = "check_repairs_at", columnDefinition = "TEXT")
    @JdbcTypeCode(SqlTypes.JSON)
    private List<Instant> checkRepairs;

    /** The last finished checks failed, so the next pass is a repair. */
    @Column(name = "checks_failed", nullable = false, columnDefinition = "boolean default false")
    private boolean checksFailed;

    @Column(name = "comment_count", nullable = false)
    private int commentCount;

    @Column(nullable = false)
    private int additions;

    @Column(nullable = false)
    private int deletions;

    // Detail-enrichment fields. Nullable until a row has been synced.

    /** PR state: "open", "closed", "merged" (the latter is closed+merged_at). */
    @Column(name = "state")
    private String state;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Column(name = "merged_at")
    private Instant mergedAt;

    /** The provider's mergeable flag — null while the provider is still computing it. */
    @Column(name = "mergeable")
    private Boolean mergeable;

    /** GitHub's mergeable_state ("clean", "dirty", "blocked", "behind"…). */
    @Column(name = "mergeable_state")
    private String mergeableState;

    /** Timestamp of the latest commit on the PR head — derived from the most
     *  recent "committed" timeline event we already persist. */
    @Column(name = "head_pushed_at")
    private Instant headPushedAt;

    /** PR head branch name (GitHub's head.ref on the list response). */
    @Column(name = "head_ref")
    private String headRef;

    private Instant monitoredAt;

    private Instant activityAt;

    private Instant discussionActivityAt;

    @JdbcTypeCode(SqlTypes.JSON)
    private PrActivitySummary cardActivity;

    private Instant attentionActivityAt;

    private Instant reviewRequestedAt;

    private String reviewDecision;

    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, String> activityFingerprints;

    @JdbcTypeCode(SqlTypes.JSON)
    private List<String> requestedReviewers;

    public PullRequestEntity() {}

    public HostingPullRequest hostingIdentity()
    {
        return new HostingPullRequest(id, hostingRepository.getId(), number);
    }

    /** The row for a pull request the provider reported. */
    public static PullRequestEntity from(FetchedPullRequest pr, Instant syncedAt)
    {
        PullRequestEntity entity = new PullRequestEntity();
        entity.setSyncedAt(syncedAt);
        entity.updateSummary(pr, syncedAt);
        return entity;
    }

    public void updateSummary(FetchedPullRequest pr, Instant observedAt)
    {
        this.setRepo(pr.repo());
        this.setNumber(pr.number());
        this.setTitle(pr.title());
        this.setAuthor(pr.author());
        this.setHtmlUrl(pr.htmlUrl());
        this.setCreatedAt(pr.createdAt());
        this.setUpdatedAt(pr.updatedAt());
        this.observeOrigin(pr.origin(), pr.headRef() != null, pr.requestedReviewers());
        this.setLabels(pr.labels());
        this.setLabelColors(pr.labelColors());
        this.setDraft(pr.draft());
        // state/closedAt/mergedAt come straight from the provider response; the
        // enrichment a fetch cannot report is carried over by preserveEnrichment.
        this.setState(pr.mergedAt() != null ? "merged" : pr.state());
        this.setClosedAt(pr.closedAt());
        this.setMergedAt(pr.mergedAt());
        this.setMergeable(pr.mergeable());
        this.setMergeableState(pr.mergeableState());
        this.setHeadRef(pr.headRef());
        this.observeRequestedReviewers(pr.requestedReviewers());
        this.setActivityAt(pr.updatedAt());
        if (pr.origin() == PullRequest.Origin.REVIEW_REQUESTED) {
            this.setReviewRequestedAt(observedAt);
        }
    }

    /**
     * Takes the viewer's relationship a read reports, except that a read which does not name the viewer keeps a known review request it
     * cannot see: search lists no reviewers, and a requested team names none of the members it asks.
     */
    public void observeOrigin(PullRequest.Origin observed, boolean listsReviewers, List<String> requestedReviewers)
    {
        boolean unseen = observed == PullRequest.Origin.OTHER && (!listsReviewers || PullRequest.requestsTeam(requestedReviewers));
        if (!unseen || !PullRequest.Origin.REVIEW_REQUESTED.name().equals(getOrigin())) {
            setOrigin(observed.name());
        }
    }

    /**
     * Takes the reviewers a read reports; a card summary reads a requested team as owner/*, so the team names an earlier read stored stand in.
     * Sorted, people before teams, because the detail and summary reads list the same reviewers in different orders, and each would rewrite the row.
     */
    public void observeRequestedReviewers(List<String> observed)
    {
        List<String> teams = Optional.ofNullable(getRequestedReviewers()).orElse(ImmutableList.of()).stream()
                .filter(reviewer -> reviewer.contains("/") && !reviewer.endsWith("/*"))
                .collect(toImmutableList());
        setRequestedReviewers(observed.stream()
                .flatMap(reviewer -> reviewer.endsWith("/*") && !teams.isEmpty() ? teams.stream() : Stream.of(reviewer))
                .distinct()
                .sorted(Comparator.comparing((String reviewer) -> reviewer.contains("/")).thenComparing(Comparator.naturalOrder()))
                .collect(toImmutableList()));
    }

    /** Reads report a label's color in either case; one stored case keeps a read of the other from rewriting the row. */
    public void setLabelColors(Map<String, String> labelColors)
    {
        this.labelColors = labelColors == null ? null : labelColors.entrySet().stream()
                .collect(toImmutableMap(Map.Entry::getKey, entry -> entry.getValue().toLowerCase(Locale.ROOT)));
    }

    /** This row as the domain pull request, carrying the given view state. */
    public PullRequest toDomain(PrViewState state)
    {
        // GitHub's REST API reports merged PRs as state="closed" with
        // merged_at set; synthesize "merged" here so every renderer
        // (status pills on rows and titles) sees
        // one canonical value instead of having to special-case the
        // closed-but-merged combination.
        String synthesizedState = getMergedAt() != null && "closed".equals(getState()) ? "merged" : getState();
        return new PullRequest(
                getId(), getRepo(), getNumber(), getTitle(), getAuthor(), getHtmlUrl(), getCreatedAt(), getUpdatedAt(), PullRequest.Origin.valueOf(getOrigin()), getLabels(),
                Optional.ofNullable(getLabelColors()).orElse(ImmutableMap.of()), isDraft(), Optional.ofNullable(state).map(PrViewState::viewedAt).orElse(null),
                Optional.ofNullable(state).map(PrViewState::reviewedAt).orElse(null), Optional.ofNullable(state).map(PrViewState::handledAction).orElse(null),
                Optional.ofNullable(getRequestedReviewers()).orElse(ImmutableList.of()), getCiStatus(), getAdditions(), getDeletions(), getCommentCount(), synthesizedState,
                getClosedAt(), getMergedAt(), getMergeable(), getMergeableState(), getHeadPushedAt(), getHeadRef(), getMonitoredAt(), getActivityAt(), getReviewRequestedAt(),
                getReviewDecision());
    }

    /**
     * Records what the checks of the head pushed at {@code pushedAt} show. The same result keeps its time, so one failure stays one failure,
     * but a push whose checks this app never saw run counts as a new result.
     */
    public void observeChecks(PullRequestDetail.CiStatus status, Instant pushedAt, Instant at)
    {
        if (status != ciStatus || pushed(pushedAt)) {
            ciStatusSince = at;
        }
        if (status == PullRequestDetail.CiStatus.FAILING) {
            checksFailed = true;
        }
        else if (status == PullRequestDetail.CiStatus.PASSING && checksFailed) {
            checksFailed = false;
            checkRepairs = ImmutableList.<Instant>builder().addAll(Optional.ofNullable(checkRepairs).orElse(ImmutableList.of())).add(at).build();
        }
        ciStatus = status;
    }

    /**
     * Whether a failure read at {@code at} may be the one these checks were run again for: the host can report it for a while after it took
     * the rerun. The next read tells it from a new one.
     */
    public boolean mayBeOldFailure(PullRequestDetail.CiStatus status, Instant pushedAt, Instant at)
    {
        return checksFailed && status == PullRequestDetail.CiStatus.FAILING && ciStatus == PullRequestDetail.CiStatus.PENDING && !pushed(pushedAt)
                && ciStatusSince != null && at.isBefore(ciStatusSince.plus(RERUN_SETTLE));
    }

    /** A detail read can store the new head before its checks are read, which leaves only the push's own time to tell it by. */
    private boolean pushed(Instant pushedAt)
    {
        return !Objects.equals(pushedAt, headPushedAt) || ciStatusSince != null && pushedAt != null && pushedAt.isAfter(ciStatusSince);
    }

    /**
     * Carries over what a fetched pull request cannot report. No list or search
     * response includes the counts or CI status, so a sync
     * page would otherwise overwrite them with the entity defaults.
     */
    public void preserveEnrichmentFrom(PullRequestEntity previous)
    {
        setMonitoredAt(previous.getMonitoredAt());
        setActivityAt(previous.getActivityAt());
        setDiscussionActivityAt(previous.getDiscussionActivityAt());
        setCardActivity(previous.getCardActivity());
        setAttentionActivityAt(previous.getAttentionActivityAt());
        setActivityFingerprints(previous.getActivityFingerprints());
        setReviewDecision(previous.getReviewDecision());
        if (getReviewRequestedAt() == null || PullRequest.Origin.REVIEW_REQUESTED.name().equals(previous.getOrigin())) {
            setReviewRequestedAt(previous.getReviewRequestedAt());
        }
        if (getRequestedReviewers().isEmpty()) {
            setRequestedReviewers(previous.getRequestedReviewers());
        }
        setCiStatus(previous.getCiStatus());
        setAdditions(previous.getAdditions());
        setDeletions(previous.getDeletions());
        setCommentCount(previous.getCommentCount());
        setHeadPushedAt(previous.getHeadPushedAt());
        Boolean observedMergeable = getMergeable();
        String observedMergeableState = getMergeableState();
        setMergeable(previous.getMergeable());
        setMergeableState(previous.getMergeableState());
        observeMergeability(observedMergeable, observedMergeableState);
        if (getHeadRef() == null) {
            setHeadRef(previous.getHeadRef());
        }
    }

    /**
     * Keeps the last known mergeability while GitHub reports none: search omits it, and GitHub answers null and "unknown" until it
     * has computed it again, which it redoes after every push to the base branch.
     */
    public void observeMergeability(Boolean observedMergeable, String observedMergeableState)
    {
        if (observedMergeable != null) {
            setMergeable(observedMergeable);
        }
        if (observedMergeableState != null && !"unknown".equals(observedMergeableState)) {
            setMergeableState(observedMergeableState);
        }
    }
}
