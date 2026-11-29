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
package io.github.shiftinglabs.shifting.app.memory;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.memory.OutcomeNotes.Kind;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/**
 * What agent reviews learn from how their findings fared in a workspace's repository over the last 90 days. Findings are counted by
 * group: a defect by its severity, and a finding without one as a suggestion, a nit or a question. Two things are counted for each:
 * how many the user used, posted or had fixed by a task, out of those they decided, which adds the ones they resolved without either
 * and the ones left open when the review closed; and how many posted ones the author acted on, out of those a later review judged.
 * A group mostly used or acted on says keep doing, one mostly left says change, and only with five findings to go on. The author's
 * answer outweighs the user's click, because it is what the comment was for. Counted from the reviews on each read.
 */
@Component
public class FindingOutcomes
{
    static final Duration WINDOW = Duration.ofDays(90);
    static final int EVIDENCE = 5;
    private static final int KEEP_PERCENT = 75;
    private static final int CHANGE_PERCENT = 25;
    static final String SUGGESTION = "suggestion";
    static final String NIT = "nit";
    static final String QUESTION = "question";
    private static final List<String> GROUPS = ImmutableList.<String>builder().addAll(ReviewFinding.SEVERITIES).add(SUGGESTION, NIT, QUESTION).build();

    private final AgentReviewStore reviews;
    private final OutcomeNotes notes;
    private final Clock clock;

    public FindingOutcomes(AgentReviewStore reviews, OutcomeNotes notes, Clock clock)
    {
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.notes = requireNonNull(notes, "notes is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /**
     * How one group's findings fared.
     *
     * @param key what hiding names: the group and the kind, so a note that turns the other way shows again
     * @param group a severity, or suggestion, nit or question
     * @param used the findings the user posted or had fixed, out of {@code decided}
     * @param acted the posted findings the author acted on, out of the {@code judged} ones a later review reached a conclusion on
     * @param hidden whether the user said the note is wrong, so reviews no longer get it
     */
    public record Note(String key, Kind kind, String group, int used, int decided, int acted, int judged, boolean hidden)
    {
        public Note
        {
            requireNonNull(key, "key is null");
            requireNonNull(kind, "kind is null");
            requireNonNull(group, "group is null");
            checkArgument(used >= 0 && used <= decided, "used must be within decided");
            checkArgument(acted >= 0 && acted <= judged, "acted must be within judged");
        }

        /** The note as a review's Memory block carries it. */
        public String line()
        {
            String subject = ReviewFinding.SEVERITIES.contains(group) ? group + " findings" : group + "s";
            String authors = judged == 0 ? "" : "; the author acted on " + acted + " of the " + judged + " a later review judged";
            return (kind == Kind.KEEP ? "Keep doing · " : "Change · ") + subject + ": the user used " + used + " of " + decided + authors + ".";
        }
    }

    /** Every group with a clear lean in the last 90 days, defects first and most severe first, with the ones the user hid. */
    public List<Note> notes(String workspaceId)
    {
        Instant since = clock.instant().minus(WINDOW);
        Map<String, Count> counts = new HashMap<>();
        for (AgentReview review : reviews.listReviews(workspaceId)) {
            // ponytail: a review untouched in the window holds no finding from it; page the reviews if a workspace keeps thousands.
            if (review.replay().isPresent() || review.updatedAt().isBefore(since)) {
                continue;
            }
            boolean closed = review.state() == AgentReview.State.CLOSED;
            for (ReviewFinding finding : reviews.listFindings(review.id())) {
                if (!finding.createdAt().isBefore(since)) {
                    Count count = counts.computeIfAbsent(group(finding), ignored -> new Count());
                    used(finding, closed).ifPresent(used -> {
                        count.used += used ? 1 : 0;
                        count.decided++;
                    });
                    acted(finding, closed).ifPresent(acted -> {
                        count.acted += acted ? 1 : 0;
                        count.judged++;
                    });
                }
            }
        }
        Set<String> hidden = notes.hidden(workspaceId);
        ImmutableList.Builder<Note> found = ImmutableList.builder();
        for (String group : GROUPS) {
            Count count = counts.getOrDefault(group, new Count());
            lean(count.acted, count.judged).or(() -> lean(count.used, count.decided)).ifPresent(kind -> {
                String key = "findings:" + group + ":" + kind;
                found.add(new Note(key, kind, group, count.used, count.decided, count.acted, count.judged, hidden.contains(key)));
            });
        }
        return found.build();
    }

    /** The notes a review gets: every one the user did not hide. */
    public List<Note> visible(String workspaceId)
    {
        return notes(workspaceId).stream().filter(note -> !note.hidden()).collect(toImmutableList());
    }

    private static Optional<Kind> lean(int part, int whole)
    {
        if (whole < EVIDENCE) {
            return Optional.empty();
        }
        if (part * 100 >= KEEP_PERCENT * whole) {
            return Optional.of(Kind.KEEP);
        }
        return part * 100 <= CHANGE_PERCENT * whole ? Optional.of(Kind.CHANGE) : Optional.empty();
    }

    /** Used, left, or neither: withdrawn by the agent, still open on an open review, or open on code that has changed since. */
    static Optional<Boolean> used(ReviewFinding finding, boolean closed)
    {
        return switch (finding.state()) {
            case WITHDRAWN -> Optional.empty();
            case RESOLVED -> Optional.of(finding.stateReason().filter(ReviewFinding.POSTED::equals).isPresent() || finding.resolvedByTaskId().isPresent());
            case OPEN -> closed && !finding.outdated() ? Optional.of(false) : Optional.empty();
        };
    }

    /**
     * Whether the author acted on a posted finding, as the latest review to judge its thread concluded. A thread nothing settles yet
     * says nothing while the review is open, since the author may still act; once the review closes, they did not.
     */
    static Optional<Boolean> acted(ReviewFinding finding, boolean closed)
    {
        return finding.threadVerdict().flatMap(verdict -> switch (verdict) {
            case ADDRESSED, PARTLY_ADDRESSED -> Optional.of(true);
            case NOT_ADDRESSED, AWAITING_REPLY -> closed ? Optional.of(false) : Optional.empty();
        });
    }

    /** A defect's severity; a finding saved without one is a nit or a question when its title says so, and a suggestion otherwise. */
    static String group(ReviewFinding finding)
    {
        String title = finding.title().strip();
        return finding.severity().map(value -> value.strip().toLowerCase(Locale.ROOT)).filter(ReviewFinding.SEVERITIES::contains)
                .orElseGet(() -> title.regionMatches(true, 0, "Nit:", 0, 4) ? NIT : title.regionMatches(true, 0, "Question:", 0, 9) ? QUESTION : SUGGESTION);
    }

    private static final class Count
    {
        private int used;
        private int decided;
        private int acted;
        private int judged;
    }
}
