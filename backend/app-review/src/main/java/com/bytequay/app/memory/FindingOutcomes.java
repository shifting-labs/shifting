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
package com.bytequay.app.memory;

import com.bytequay.core.review.AgentReview;
import com.bytequay.core.review.AgentReviewStore;
import com.bytequay.core.review.ReviewFinding;
import com.bytequay.core.store.AppSettingsStore;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import java.util.TreeSet;
import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/**
 * What agent reviews learn from how the user handled their findings in a workspace's repository: for each severity, how many of the last
 * 90 days' findings the user used, posted or had fixed by a task, out of those they decided, which adds the ones they resolved without
 * either and the ones left open when the review closed. A severity the user mostly uses says keep doing, one they mostly leave says change,
 * and only with five decided findings to go on. Counted from the reviews on each read; only the notes the user hid are stored.
 */
@Component
public class FindingOutcomes
{
    static final Duration WINDOW = Duration.ofDays(90);
    static final int EVIDENCE = 5;
    private static final int KEEP_PERCENT = 75;
    private static final int CHANGE_PERCENT = 25;
    static final String UNRATED = "unrated";
    private static final List<String> SEVERITIES = ImmutableList.<String>builder().addAll(ReviewFinding.SEVERITIES).add(UNRATED).build();
    private static final String HIDDEN = "workspace.outcomes.hidden.";
    private static final Pattern KEY = Pattern.compile("findings:(critical|high|medium|low|unrated):(KEEP|CHANGE)");
    private static final TypeReference<List<String>> KEYS = new TypeReference<>() {};
    private static final Logger log = LoggerFactory.getLogger(FindingOutcomes.class);

    private final AgentReviewStore reviews;
    private final AppSettingsStore settings;
    private final ObjectMapper mapper;
    private final Clock clock;

    public FindingOutcomes(AgentReviewStore reviews, AppSettingsStore settings, ObjectMapper mapper, Clock clock)
    {
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.settings = requireNonNull(settings, "settings is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** Whether the user mostly uses a severity's findings, or mostly leaves them. */
    public enum Kind
    {
        KEEP,
        CHANGE
    }

    /**
     * One severity's findings the user used, out of those they decided.
     *
     * @param key what hiding names: the severity and the kind, so a note that turns the other way shows again
     * @param hidden whether the user said the note is wrong, so reviews no longer get it
     */
    public record Note(String key, Kind kind, String severity, int used, int decided, boolean hidden)
    {
        public Note
        {
            checkArgument(KEY.matcher(key).matches(), "Unknown outcome note: %s", key);
            requireNonNull(kind, "kind is null");
            requireNonNull(severity, "severity is null");
            checkArgument(used >= 0 && used <= decided, "used must be within decided");
        }

        /** The note as a review's Memory block carries it. */
        public String line()
        {
            return (kind == Kind.KEEP ? "Keep doing · " : "Change · ") + severity + " findings: the user used " + used + " of " + decided + ".";
        }
    }

    /** Every severity with a clear lean in the last 90 days, most severe first, with the ones the user hid. */
    public List<Note> notes(String workspaceId)
    {
        Instant since = clock.instant().minus(WINDOW);
        Map<String, int[]> counts = new HashMap<>();
        for (AgentReview review : reviews.listReviews(workspaceId)) {
            // ponytail: a review untouched in the window holds no finding from it; page the reviews if a workspace keeps thousands.
            if (review.replay().isPresent() || review.updatedAt().isBefore(since)) {
                continue;
            }
            boolean closed = review.state() == AgentReview.State.CLOSED;
            for (ReviewFinding finding : reviews.listFindings(review.id())) {
                if (!finding.createdAt().isBefore(since)) {
                    used(finding, closed).ifPresent(used -> {
                        int[] count = counts.computeIfAbsent(severity(finding), ignored -> new int[2]);
                        count[0] += used ? 1 : 0;
                        count[1]++;
                    });
                }
            }
        }
        Set<String> hidden = hidden(workspaceId);
        ImmutableList.Builder<Note> notes = ImmutableList.builder();
        for (String severity : SEVERITIES) {
            int[] count = counts.get(severity);
            if (count == null || count[1] < EVIDENCE) {
                continue;
            }
            int used = count[0];
            int decided = count[1];
            lean(used, decided).ifPresent(kind -> {
                String key = "findings:" + severity + ":" + kind;
                notes.add(new Note(key, kind, severity, used, decided, hidden.contains(key)));
            });
        }
        return notes.build();
    }

    private static Optional<Kind> lean(int used, int decided)
    {
        if (used * 100 >= KEEP_PERCENT * decided) {
            return Optional.of(Kind.KEEP);
        }
        return used * 100 <= CHANGE_PERCENT * decided ? Optional.of(Kind.CHANGE) : Optional.empty();
    }

    /** The notes a review gets: every one the user did not hide. */
    public List<Note> visible(String workspaceId)
    {
        return notes(workspaceId).stream().filter(note -> !note.hidden()).collect(toImmutableList());
    }

    /** Hides a note the user says is wrong, or shows it again. */
    public synchronized void hide(String workspaceId, String key, boolean hide)
    {
        checkArgument(KEY.matcher(key).matches(), "Unknown outcome note: %s", key);
        Set<String> keys = new TreeSet<>(hidden(workspaceId));
        if (hide ? keys.add(key) : keys.remove(key)) {
            try {
                settings.put(HIDDEN + workspaceId, mapper.writeValueAsString(keys));
            }
            catch (JsonProcessingException failure) {
                throw new IllegalStateException("The hidden outcome notes could not be saved", failure);
            }
        }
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

    private static String severity(ReviewFinding finding)
    {
        return finding.severity().map(value -> value.strip().toLowerCase(Locale.ROOT)).filter(ReviewFinding.SEVERITIES::contains).orElse(UNRATED);
    }

    private Set<String> hidden(String workspaceId)
    {
        return settings.get(HIDDEN + workspaceId).map(json -> {
            try {
                return ImmutableSet.copyOf(mapper.readValue(json, KEYS));
            }
            catch (JsonProcessingException failure) {
                log.warn("The hidden outcome notes of workspace {} could not be read; every note shows", workspaceId, failure);
                return ImmutableSet.<String>of();
            }
        }).orElse(ImmutableSet.of());
    }
}
