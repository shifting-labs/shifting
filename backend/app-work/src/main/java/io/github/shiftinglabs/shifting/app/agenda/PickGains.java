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
package io.github.shiftinglabs.shifting.app.agenda;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.activity.AreaProfiles;
import io.github.shiftinglabs.shifting.app.activity.Growth;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/** What reviewing someone else's pull request gives the user besides its place in the plan. */
@Component
class PickGains
{
    private final PullRequestStore pullRequests;
    private final PullRequestService catalog;
    private final PrDetailStore details;
    private final AreaProfiles profiles;
    private final AimProgress progress;
    private final Growth growth;
    private final Clock clock;

    PickGains(PullRequestStore pullRequests, PullRequestService catalog, PrDetailStore details, AreaProfiles profiles, AimProgress progress, Growth growth, Clock clock)
    {
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.catalog = requireNonNull(catalog, "catalog is null");
        this.details = requireNonNull(details, "details is null");
        this.profiles = requireNonNull(profiles, "profiles is null");
        this.progress = requireNonNull(progress, "progress is null");
        this.growth = requireNonNull(growth, "growth is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    List<PickGain> of(AgendaItem pick)
    {
        if (pick.target().kind() != AgendaTarget.Kind.PULL || pick.action() != AgendaItem.Action.REVIEW) {
            return ImmutableList.of();
        }
        return Stream.of(files(pick.target()), pick.target().id().map(Long::parseLong).flatMap(pullRequests::findById).flatMap(this::person))
                .flatMap(Optional::stream)
                .collect(toImmutableList());
    }

    private Optional<PickGain> files(AgendaTarget pull)
    {
        List<String> files = profiles.changedFiles(AimProgress.subject(pull)).stream().filter(file -> !AimParts.test(file)).collect(toImmutableList());
        if (files.isEmpty()) {
            return Optional.empty();
        }
        Set<String> own = progress.ownFiles(pull.repo().orElseThrow());
        long known = files.stream().filter(own::contains).count();
        return known == 0 ? Optional.empty() : Optional.of(new PickGain(PickGain.Kind.FILES, files.size() == 1 ? "You changed its file before"
                : known == files.size() ? "You changed all " + files.size() + " of its files before" : "You changed " + known + " of its " + files.size() + " files before"));
    }

    /** The author who waits for a first review, or whom the user has not reviewed in a long time. */
    private Optional<PickGain> person(PullRequest pull)
    {
        return details.find(pull.id()).filter(detail -> detail.reviewsComplete() && detail.timelineComplete() && !reviewed(detail, pull.author()))
                .map(detail -> Duration.between(ready(detail, pull), clock.instant()).toDays())
                .filter(days -> days > 0)
                .map(days -> pull.author() + " has waited " + days + (days == 1 ? " day" : " days") + " for a review")
                .or(() -> Optional.of("Your first review for " + pull.author() + " in " + Growth.RECENT.toDays() + " days").filter(ignored -> isNew(pull)))
                .map(text -> new PickGain(PickGain.Kind.PERSON, text));
    }

    private static boolean reviewed(StoredPrDetail detail, String author)
    {
        return detail.reviews().stream().anyMatch(review -> !review.bot() && !review.login().equalsIgnoreCase(author));
    }

    private static Instant ready(StoredPrDetail detail, PullRequest pull)
    {
        return detail.timeline().stream().filter(event -> event.event().equals("ready_for_review") && event.timestamp() != null).map(PrTimelineEvent::timestamp)
                .max(Comparator.naturalOrder()).orElse(pull.createdAt());
    }

    /** A review counts from the day it is made, though the gain it brings waits for the merge. */
    private boolean isNew(PullRequest pull)
    {
        Instant since = clock.instant().minus(Growth.RECENT);
        return !growth.reviewed(clock.instant()).containsKey(pull.author().toLowerCase(Locale.ROOT))
                && catalog.listAttentionCandidates().stream()
                        .noneMatch(other -> other.author().equalsIgnoreCase(pull.author()) && other.reviewedAt() != null && other.reviewedAt().isAfter(since));
    }
}
