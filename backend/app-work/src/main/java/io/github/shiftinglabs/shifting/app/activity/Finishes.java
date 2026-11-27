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
package io.github.shiftinglabs.shifting.app.activity;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.core.domain.Gain;
import io.github.shiftinglabs.shifting.core.domain.GainRecord;
import io.github.shiftinglabs.shifting.core.domain.PrReviewState;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.store.GainStore;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.util.Objects.requireNonNull;

/**
 * What a finished pick gave, read from the stored pull request when the pick finishes, since the gain log may take until the next day:
 * the effort, whom it unblocked, how much its area grew, and for a large change its story.
 */
@Service
public class Finishes
{
    /** A change with this much effort keeps its story. */
    public static final int STORY = 9;
    private static final int FIRST_MERGE = 2;

    private final PullRequestStore pullRequests;
    private final PrDetailStore details;
    private final GainStore gains;
    private final CredentialService credentials;

    public Finishes(PullRequestStore pullRequests, PrDetailStore details, GainStore gains, CredentialService credentials)
    {
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.details = requireNonNull(details, "details is null");
        this.gains = requireNonNull(gains, "gains is null");
        this.credentials = requireNonNull(credentials, "credentials is null");
    }

    /**
     * One finish.
     *
     * @param kind shipped for the user's own change, review for someone else's the user reviewed
     * @param repairs failed checks fixed before the user's change merged; none for a review
     * @param unblocked whose change it was, for a review
     * @param area how much the area grew, when the pick has one
     * @param story the change's life in order, from effort 9
     */
    public record Finish(String kind, int effort, int lines, int rounds, int repairs, long daysOpen, Optional<String> unblocked, Optional<Grown> area, List<Step> story)
    {
        public Finish
        {
            requireNonNull(kind, "kind is null");
            requireNonNull(unblocked, "unblocked is null");
            requireNonNull(area, "area is null");
            story = ImmutableList.copyOf(story);
        }
    }

    /**
     * An area's growth from one finish.
     *
     * @param before the area's effort over all time before it
     * @param added what this finish added, two more for the first merge there
     * @param level the area's level after it: new, contributor, regular or go_to
     * @param levelChanged whether this finish moved the area up a level
     */
    public record Grown(String key, int before, int added, String level, boolean levelChanged) {}

    /** One step of a change's story: opened, a review round with its number, or merged. */
    public record Step(String kind, Instant at, int round) {}

    /** A merged pull request's finish, when the user shipped it or reviewed it; nothing for one merged without them. */
    public Optional<Finish> of(String repository, int number, Optional<String> area)
    {
        return pullRequests.findIdByRepoAndNumber(repository, number).flatMap(pullRequests::findById)
                .filter(pr -> pr.mergedAt() != null)
                .flatMap(pr -> finish(pr, details.find(pr.id()).map(detail -> (Collection<PrReviewState>) detail.reviews()).orElse(ImmutableList.of()), area));
    }

    private Optional<Finish> finish(PullRequest pr, Collection<PrReviewState> reviews, Optional<String> area)
    {
        Optional<String> viewer = credentials.cachedLogin();
        boolean mine = pr.mine(viewer);
        int lines = pr.additions() + pr.deletions();
        Duration open = Duration.between(pr.createdAt(), pr.mergedAt());
        int rounds = Effort.rounds(reviews, pr.author());
        if (!mine) {
            int reviewed = viewer.map(login -> Effort.reviewedBy(reviews, login)).orElse(0);
            if (reviewed == 0) {
                return Optional.empty();
            }
            int effort = Effort.review(lines, reviewed);
            return Optional.of(new Finish("review", effort, lines, reviewed, 0, open.toDays(), Optional.ofNullable(pr.author()),
                    area.map(key -> growth(key, pr, Gain.Kind.UNBLOCKED, effort, false)), ImmutableList.of()));
        }
        String subject = pr.repo() + "#" + pr.number();
        boolean first = area.map(key -> gains.all().stream().noneMatch(record -> record.area().equals(key) && record.gain().kind() == Gain.Kind.SHIPPED
                && !record.gain().subject().equals(subject))).orElse(false);
        List<Instant> fixes = pullRequests.findCheckRepairs(pr.id()).stream().filter(at -> at.isBefore(pr.mergedAt())).collect(toImmutableList());
        int effort = Effort.change(lines, rounds, open, fixes.size());
        int total = effort + (first ? FIRST_MERGE : 0);
        return Optional.of(new Finish("shipped", total, lines, rounds, fixes.size(), open.toDays(), Optional.empty(),
                area.map(key -> growth(key, pr, Gain.Kind.SHIPPED, effort, first)),
                total >= STORY ? story(pr, reviews, fixes) : ImmutableList.of()));
    }

    /** The area's effort before this finish, from the kept gains without it, and what it added. */
    private Grown growth(String key, PullRequest pr, Gain.Kind kind, int effort, boolean first)
    {
        String own = kind.name() + ":" + pr.repo() + "#" + pr.number();
        List<GainRecord> earlier = gains.all().stream().filter(record -> record.area().equals(key) && !record.key().equals(own)).collect(toImmutableList());
        Optional<AreaGrowth> grown = Growth.grow(earlier, pr.mergedAt()).stream().findFirst();
        int before = grown.map(AreaGrowth::mastery).orElse(0);
        int askers = grown.map(AreaGrowth::askers).orElse(0);
        int added = effort + (first ? FIRST_MERGE : 0);
        AreaGrowth.Level was = Growth.level(before, askers);
        AreaGrowth.Level now = Growth.level(before + added, askers);
        return new Grown(key, before, added, now.name().toLowerCase(Locale.ROOT), now != was);
    }

    /** Opened, then each round people other than the author reviewed and each failed check fixed, in order, then merged. */
    static List<Step> story(PullRequest pr, Collection<PrReviewState> reviews, List<Instant> fixes)
    {
        // Each reviewed commit is one round, dated by its first review.
        Map<String, Instant> rounds = reviews.stream()
                .filter(review -> !review.bot() && review.login() != null && !review.login().equalsIgnoreCase(pr.author()))
                .filter(review -> review.commitId() != null && review.submittedAt() != null)
                .collect(toImmutableMap(PrReviewState::commitId, PrReviewState::submittedAt, (first, second) -> first.isBefore(second) ? first : second));
        List<Instant> times = rounds.values().stream().sorted().collect(toImmutableList());
        Stream<Step> between = Stream.concat(IntStream.range(0, times.size()).mapToObj(index -> new Step("round", times.get(index), index + 1)),
                fixes.stream().map(at -> new Step("fixed", at, 0)));
        return Stream.of(Stream.of(new Step("opened", pr.createdAt(), 0)), between.sorted(Comparator.comparing(Step::at)), Stream.of(new Step("merged", pr.mergedAt(), 0)))
                .flatMap(steps -> steps)
                .collect(toImmutableList());
    }
}
