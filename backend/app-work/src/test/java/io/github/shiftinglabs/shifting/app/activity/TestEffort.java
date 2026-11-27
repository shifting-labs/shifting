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
import io.github.shiftinglabs.shifting.core.domain.PrReviewState;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TestEffort
{
    @Test
    void harderWorkWeighsMore()
    {
        assertThat(Effort.change(1, 0, Duration.ofHours(3), 0)).isEqualTo(1);
        assertThat(Effort.change(640, 2, Duration.ofDays(11), 1)).isEqualTo(3 + 2 + 2 + 1);
        // Failed checks fixed count two at most.
        assertThat(Effort.change(5000, 3, Duration.ofDays(40), 5)).isEqualTo(4 + 3 + 3 + 2);
        assertThat(Effort.review(120, 2)).isEqualTo(1 + 2);
        assertThat(Effort.review(640, 1)).isEqualTo(2 + 1);
    }

    @Test
    void countsReviewRoundsByTheCommitsPeopleReviewed()
    {
        List<PrReviewState> reviews = ImmutableList.of(review("riley", "c1"), review("riley", "c2"), review("sam", "c2"), review("me", "c3"), review("riley", "c4"),
                review("riley", "c5"), review("riley", "c6"), new PrReviewState(9L, "ci-bot", "", true, "COMMENTED", Instant.EPOCH, "", "", "c7"));

        // Five commits reviewed by others make four rounds after the first, kept to three; the author and bots do not count.
        assertThat(Effort.rounds(reviews, "me")).isEqualTo(3);
        assertThat(Effort.rounds(reviews.subList(0, 3), "me")).isEqualTo(1);
        assertThat(Effort.reviewedBy(reviews, "Riley")).isEqualTo(3);
        assertThat(Effort.reviewedBy(reviews, "sam")).isEqualTo(1);
        assertThat(Effort.reviewedBy(reviews, "alex")).isZero();
    }

    private static PrReviewState review(String login, String commit)
    {
        return new PrReviewState(1L, login, "", false, "COMMENTED", Instant.EPOCH, "", "", commit);
    }
}
