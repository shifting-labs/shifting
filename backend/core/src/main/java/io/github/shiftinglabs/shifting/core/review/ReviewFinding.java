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
package io.github.shiftinglabs.shifting.core.review;

import com.google.common.collect.ImmutableList;
import lombok.AccessLevel;
import lombok.Builder;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/**
 * One finding with its stable identity, its frozen location, and the local decisions made
 * about it. Agent revisions move {@code revision}; a user resolution is a state no agent can undo.
 *
 * @param walkthrough the private explanation the user reads before posting: an example input traced through the code
 *        step by step to the result that differs from the expected one, then the fix; it is never posted
 * @param anchor the diff lines the finding is about, or empty for a finding about the whole pull
 *        request, such as a commit message or the description, which has no lines
 * @param validatedHeadSha the head at which the agent last supported this claim with evidence;
 *        mapping its anchor to a later head does not advance that verification
 * @param outdated whether the finding needs reassessment or a new anchor for a later review
 * @param resolvedByTaskId the development task whose agent resolved the finding after fixing it;
 *        empty when the user resolved it and while it is not resolved
 * @param threadVerdict what the latest review that judged it said of the thread this finding was posted as: whether the
 *        author acted on it; empty until a later review judges that thread
 */
@Builder(builderClassName = "Draft", builderMethodName = "", toBuilder = true, access = AccessLevel.PRIVATE)
public record ReviewFinding(
        String id,
        String reviewId,
        String runId,
        int ordinal,
        String title,
        String body,
        Optional<String> walkthrough,
        Optional<String> severity,
        Optional<ReviewAnchor> anchor,
        List<ReviewEvidence> evidence,
        int revision,
        State state,
        Optional<String> stateReason,
        String validatedHeadSha,
        boolean outdated,
        long version,
        Instant createdAt,
        Instant updatedAt,
        List<MemoryCitation> memories,
        Origin origin,
        Optional<String> resolvedByTaskId,
        Optional<ReviewThreadVerdict.Verdict> threadVerdict)
{
    /** Why a finding is resolved once its text was posted as the user's own review comment. */
    public static final String POSTED = "Accepted and posted to the remote";
    /** Why a finding made from a point the review set aside is resolved: the user dropped it, which learning reads as a comment not wanted. */
    public static final String DROPPED = "Dropped from the points set aside";
    /** Most severe first: the only severities the review tools save, in any letter case. */
    public static final List<String> SEVERITIES = ImmutableList.of("critical", "high", "medium", "low");

    public ReviewFinding
    {
        requireNonNull(id, "id is null");
        requireNonNull(reviewId, "reviewId is null");
        requireNonNull(runId, "runId is null");
        checkArgument(ordinal > 0, "ordinal is not positive");
        requireNonNull(title, "title is null");
        requireNonNull(body, "body is null");
        requireNonNull(walkthrough, "walkthrough is null");
        requireNonNull(severity, "severity is null");
        requireNonNull(anchor, "anchor is null");
        evidence = ImmutableList.copyOf(evidence);
        checkArgument(revision > 0, "revision is not positive");
        requireNonNull(state, "state is null");
        requireNonNull(stateReason, "stateReason is null");
        requireNonNull(validatedHeadSha, "validatedHeadSha is null");
        checkArgument(version >= 0, "version is negative");
        requireNonNull(createdAt, "createdAt is null");
        requireNonNull(updatedAt, "updatedAt is null");
        memories = ImmutableList.copyOf(memories);
        requireNonNull(origin, "origin is null");
        requireNonNull(resolvedByTaskId, "resolvedByTaskId is null");
        checkArgument(resolvedByTaskId.isEmpty() || state == State.RESOLVED, "Only a resolved finding names the development task that resolved it");
        requireNonNull(threadVerdict, "threadVerdict is null");
    }

    /** A finding no later review has judged a thread of. */
    public ReviewFinding(String id, String reviewId, String runId, int ordinal, String title, String body, Optional<String> walkthrough, Optional<String> severity,
            Optional<ReviewAnchor> anchor, List<ReviewEvidence> evidence, int revision, State state, Optional<String> stateReason, String validatedHeadSha, boolean outdated,
            long version, Instant createdAt, Instant updatedAt, List<MemoryCitation> memories, Origin origin, Optional<String> resolvedByTaskId)
    {
        this(id, reviewId, runId, ordinal, title, body, walkthrough, severity, anchor, evidence, revision, state, stateReason, validatedHeadSha, outdated, version, createdAt,
                updatedAt, memories, origin, resolvedByTaskId, Optional.empty());
    }

    /** The label shown on cards, derived from the review-local ordinal. */
    public String label()
    {
        return "F-" + ordinal;
    }

    /** The severity's place in {@link #SEVERITIES}; a finding without one ranks after them all. */
    public int severityRank()
    {
        return severity.map(value -> SEVERITIES.indexOf(value.toLowerCase(Locale.ROOT))).filter(index -> index >= 0).orElse(SEVERITIES.size());
    }

    /** The memories the reviewer cited when it saved this revision. */
    public ReviewFinding withMemories(List<MemoryCitation> cited)
    {
        return toBuilder().memories(cited).build();
    }

    public ReviewFinding withVersion(long updatedVersion)
    {
        return toBuilder().version(updatedVersion).build();
    }

    /** An evidence-backed agent revision at the current reviewed scope clears pending reassessment. */
    public ReviewFinding revised(
            String updatedTitle,
            String updatedBody,
            Optional<String> updatedWalkthrough,
            Optional<String> updatedSeverity,
            Optional<ReviewAnchor> updatedAnchor,
            List<ReviewEvidence> updatedEvidence,
            String verifiedHeadSha,
            Instant now)
    {
        return toBuilder()
                .title(updatedTitle)
                .body(updatedBody)
                .walkthrough(updatedWalkthrough)
                .severity(updatedSeverity)
                .anchor(updatedAnchor)
                .evidence(updatedEvidence)
                .revision(revision + 1)
                .validatedHeadSha(verifiedHeadSha)
                .outdated(false)
                .updatedAt(now)
                .build();
    }

    /** A state the user or the reviewer sets, so the finding names no development task afterwards. */
    public ReviewFinding withState(State updatedState, Optional<String> reason, Instant now)
    {
        return toBuilder().state(updatedState).stateReason(reason).updatedAt(now).resolvedByTaskId(Optional.empty()).build();
    }

    /** Resolved by the agent of the development task that fixed it; the task's own reply on the finding says what changed. */
    public ReviewFinding resolvedByDeveloper(String developerTaskId, Instant now)
    {
        return toBuilder().state(State.RESOLVED).stateReason(Optional.empty()).updatedAt(now).resolvedByTaskId(Optional.of(developerTaskId)).build();
    }

    /** A new source scope requires another conclusion even when the location maps exactly. */
    public ReviewFinding pendingReassessment(Instant now)
    {
        return toBuilder().outdated(true).updatedAt(now).build();
    }

    /**
     * Moves the finding to a head that carries the identical change: the same conclusion at the same revision, located
     * where its lines sit in that head's diff. Nothing was reassessed, so nothing else about the finding changes.
     */
    public ReviewFinding carried(Optional<ReviewAnchor> carriedAnchor, String headSha, Instant now)
    {
        return toBuilder().anchor(carriedAnchor).validatedHeadSha(headSha).outdated(false).updatedAt(now).build();
    }

    /** What a later review concluded about the thread this finding was posted as. It says nothing new about the finding, so its revision and times stay. */
    public ReviewFinding withThreadVerdict(ReviewThreadVerdict.Verdict verdict)
    {
        return toBuilder().threadVerdict(Optional.of(verdict)).build();
    }

    public enum Origin
    {
        AUTOMATIC,
        DISCUSSION
    }

    public enum State
    {
        OPEN,
        /** Resolved locally by the user, confirmed publication, or a development agent's fix; cannot be newly promoted, but existing user drafts remain sendable. */
        RESOLVED,
        /** Withdrawn by the agent with an explanation; cannot be newly promoted. */
        WITHDRAWN
    }

    /**
     * A repository memory the finding cites, as the reviewer received it, so the card shows the rule even after it changes.
     *
     * @param line the memory's text and source, as delivered
     */
    public record MemoryCitation(String id, String line)
    {
        public MemoryCitation
        {
            requireNonNull(id, "id is null");
            requireNonNull(line, "line is null");
        }
    }
}
