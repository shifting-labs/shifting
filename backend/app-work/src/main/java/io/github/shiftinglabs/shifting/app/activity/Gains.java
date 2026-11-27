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
import com.google.common.collect.Lists;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.core.domain.Activity;
import io.github.shiftinglabs.shifting.core.domain.Gain;
import io.github.shiftinglabs.shifting.core.domain.PrReviewState;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.store.ActivityStore;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/**
 * What the user's finished work gave, read from the activity ledger and sized by the effort behind it. Only finished facts count: a
 * merged change, a review whose change merged, an answer an agent went on with, a kept lesson, a finished task, work item or issue.
 * Opening and reading never do.
 */
@Service
public class Gains
{
    private final ActivityStore activities;
    private final PullRequestStore pullRequests;
    private final PrDetailStore details;
    private final CredentialService credentials;
    private final Clock clock;

    public Gains(ActivityStore activities, PullRequestStore pullRequests, PrDetailStore details, CredentialService credentials, Clock clock)
    {
        this.activities = requireNonNull(activities, "activities is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.details = requireNonNull(details, "details is null");
        this.credentials = requireNonNull(credentials, "credentials is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** The gains of the window, the newest first. */
    public List<Gain> recent(Duration window)
    {
        Optional<String> viewer = credentials.cachedLogin();
        Set<String> reviewed = new HashSet<>();
        Set<String> answered = new HashSet<>();
        List<Gain> gains = new ArrayList<>();
        for (Activity activity : Lists.reverse(activities.since(clock.instant().minus(window)))) {
            Optional<Gain> gain = switch (activity.verb()) {
                case SHIPPED -> Optional.of(shipped(activity));
                // A pull request reviewed several times is one gain, from its latest review.
                case APPROVED, CHANGES_REQUESTED, REVIEWED -> reviewed.add(activity.subject()) ? review(activity, viewer) : Optional.empty();
                case MERGED -> merged(activity, viewer);
                // An agent the user let go on is unblocked, once per task, from the latest answer.
                case ANSWERED -> answered.add(activity.subject()) ? Optional.of(plain(activity, Gain.Kind.UNBLOCKED)) : Optional.empty();
                case LESSON_KEPT -> Optional.of(plain(activity, Gain.Kind.LEARNED));
                case TASK_DONE, WORK_DONE, CLOSED -> Optional.of(plain(activity, Gain.Kind.CLOSED));
                case READ, OPENED, EDITED, PROMPTED, PUSHED, COMMENTED, ASKED, PICK_FINISHED, PICK_OPENED -> Optional.empty();
            };
            gain.ifPresent(gains::add);
        }
        return gains.stream().sorted(Comparator.comparing(Gain::at).reversed()).collect(toImmutableList());
    }

    /**
     * A merged pull request's gain read from the stored row alone, for history older than the ledger: shipped for the user's own, unblocked
     * for one the user reviewed, nothing otherwise.
     */
    public Optional<Gain> merged(PullRequest pr)
    {
        Optional<String> viewer = credentials.cachedLogin();
        String subject = pr.repo() + "#" + pr.number();
        int changed = pr.additions() + pr.deletions();
        Duration open = Duration.between(pr.createdAt(), pr.mergedAt());
        Collection<PrReviewState> reviews = details.find(pr.id()).map(detail -> (Collection<PrReviewState>) detail.reviews()).orElse(ImmutableList.of());
        if (mine(pr, viewer)) {
            int rounds = Effort.rounds(reviews, pr.author());
            int repairs = Effort.repairs(pullRequests.findCheckRepairs(pr.id()), pr.mergedAt());
            return Optional.of(new Gain(Gain.Kind.SHIPPED, pr.mergedAt(), subject, pr.title(), Optional.of(pr.repo()), Effort.change(changed, rounds, open, repairs),
                    Optional.of(new Gain.Facts(changed, open.toDays(), rounds, repairs)), Optional.empty()));
        }
        int reviewed = viewer.map(login -> Effort.reviewedBy(reviews, login)).orElse(0);
        return reviewed == 0 ? Optional.empty() : Optional.of(new Gain(Gain.Kind.UNBLOCKED, pr.mergedAt(), subject, pr.title(), Optional.of(pr.repo()),
                Effort.review(changed, reviewed), Optional.of(new Gain.Facts(changed, open.toDays(), reviewed, 0)), Optional.ofNullable(pr.author())));
    }

    private Gain shipped(Activity activity)
    {
        return pullRequest(activity.subject()).map(pr -> {
            int changed = pr.additions() + pr.deletions();
            Instant merged = Optional.ofNullable(pr.mergedAt()).orElse(activity.at());
            Duration open = Duration.between(pr.createdAt(), merged);
            int rounds = details.find(pr.id()).map(detail -> Effort.rounds(detail.reviews(), pr.author())).orElse(0);
            int repairs = Effort.repairs(pullRequests.findCheckRepairs(pr.id()), merged);
            return new Gain(Gain.Kind.SHIPPED, activity.at(), activity.subject(), activity.title(), activity.repository(), Effort.change(changed, rounds, open, repairs),
                    Optional.of(new Gain.Facts(changed, open.toDays(), rounds, repairs)), Optional.empty());
        }).orElseGet(() -> plain(activity, Gain.Kind.SHIPPED));
    }

    /** A review counts once the change it reviewed merges, at the merge, since that is when it unblocked someone. */
    private Optional<Gain> review(Activity activity, Optional<String> viewer)
    {
        return pullRequest(activity.subject()).filter(pr -> pr.mergedAt() != null && !mine(pr, viewer)).map(pr -> {
            int changed = pr.additions() + pr.deletions();
            int rounds = viewer.flatMap(login -> details.find(pr.id()).map(detail -> Effort.reviewedBy(detail.reviews(), login))).filter(count -> count > 0).orElse(1);
            return new Gain(Gain.Kind.UNBLOCKED, pr.mergedAt(), activity.subject(), activity.title(), activity.repository(), Effort.review(changed, rounds),
                    Optional.of(new Gain.Facts(changed, Duration.between(pr.createdAt(), pr.mergedAt()).toDays(), rounds, 0)), Optional.ofNullable(pr.author()));
        });
    }

    /** Merging someone else's change unblocks them; merging the user's own is already the shipped gain. */
    private Optional<Gain> merged(Activity activity, Optional<String> viewer)
    {
        return pullRequest(activity.subject()).filter(pr -> mine(pr, viewer)).isPresent() ? Optional.empty() : Optional.of(plain(activity, Gain.Kind.UNBLOCKED));
    }

    private Optional<PullRequest> pullRequest(String subject)
    {
        return AreaProfiles.pullRequestId(pullRequests, subject).flatMap(pullRequests::findById);
    }

    private static boolean mine(PullRequest pr, Optional<String> viewer)
    {
        return viewer.filter(login -> login.equalsIgnoreCase(pr.author())).isPresent();
    }

    private static Gain plain(Activity activity, Gain.Kind kind)
    {
        return new Gain(kind, activity.at(), activity.subject(), activity.title(), activity.repository(), 1, Optional.empty(), Optional.empty());
    }
}
