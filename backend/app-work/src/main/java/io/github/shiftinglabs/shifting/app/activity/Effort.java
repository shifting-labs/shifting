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

import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.PrReviewState;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Objects;

/**
 * How much work a finished change took, from its own history, so harder work shows as harder work: its size, review rounds after the
 * first, days open and failed checks fixed. A one-line fix merged the same day is 1; an area's first merged change adds two more where
 * the area is known.
 */
final class Effort
{
    static final int MAXIMUM_ROUNDS = 3;
    static final int MAXIMUM_REPAIRS = 2;

    private Effort() {}

    /** 1 under 50 changed lines, 2 under 300, 3 under 1,000, otherwise 4: the size a pick shows, S to XL. */
    static int size(int changedLines)
    {
        return AgendaItem.Size.of(changedLines).ordinal() + 1;
    }

    /** 0 within two days of opening, 1 within seven, 2 within 30, otherwise 3. */
    static int days(Duration open)
    {
        long days = open.toDays();
        if (days < 2) {
            return 0;
        }
        if (days < 7) {
            return 1;
        }
        return days < 30 ? 2 : 3;
    }

    /** Review rounds after the first, at most three: each commit that people other than the author reviewed is one round. */
    static int rounds(Collection<PrReviewState> reviews, String author)
    {
        long reviewed = reviews.stream().filter(review -> !review.bot() && review.login() != null && !review.login().equalsIgnoreCase(author))
                .map(PrReviewState::commitId).filter(Objects::nonNull).distinct().count();
        return (int) Math.min(MAXIMUM_ROUNDS, Math.max(0, reviewed - 1));
    }

    /** The commits one reviewer reviewed, at most three. */
    static int reviewedBy(Collection<PrReviewState> reviews, String login)
    {
        long reviewed = reviews.stream().filter(review -> login.equalsIgnoreCase(review.login())).map(PrReviewState::commitId).filter(Objects::nonNull).distinct()
                .count();
        return (int) Math.min(MAXIMUM_ROUNDS, reviewed);
    }

    /** The failed checks fixed before the merge, of those {@code fixes} the app saw. */
    static int repairs(Collection<Instant> fixes, Instant merged)
    {
        return (int) fixes.stream().filter(at -> at.isBefore(merged)).count();
    }

    /** A merged change of the user's own; failed checks fixed before the merge add at most two. */
    static int change(int changedLines, int rounds, Duration open, int repairs)
    {
        return size(changedLines) + rounds + days(open) + Math.min(MAXIMUM_REPAIRS, repairs);
    }

    /** A review of a change that merged: half the change's size, rounded up, and the rounds the reviewer reviewed. */
    static int review(int changedLines, int reviewed)
    {
        return (size(changedLines) + 1) / 2 + reviewed;
    }
}
