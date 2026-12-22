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
package io.github.shiftinglabs.shifting.app.notices;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class TestPullFacts
{
    private static final Instant ASKED = Instant.parse("2026-11-10T15:00:00Z");
    private static final String OPEN = "open|2026-11-10T14:00:00Z|clean|passing|alex||";

    @Test
    void onlyWhatCanSettleAQuestionMovesIt()
    {
        assertThat(moved(OPEN, OPEN)).isFalse();
        assertThat(moved(OPEN, "open|2026-11-10T14:00:00Z|clean|passing|alex,sam||")).isTrue();
        assertThat(moved(OPEN, "open|2026-11-10T14:00:00Z|conflict|passing|alex||")).isTrue();
        assertThat(moved(OPEN, "open|2026-11-10T14:00:00Z|clean|failing|alex||")).isTrue();
        assertThat(moved(OPEN, "open|2026-11-10T14:00:00Z|clean|passing|alex||2026-11-10T15:10:00Z")).isTrue();
        assertThat(moved(OPEN, "merged")).isTrue();
        // A new commit moves it, and the asking turn's own commit, synced late, does not.
        assertThat(moved(OPEN, "open|2026-11-10T15:10:00Z|clean|passing|alex||")).isTrue();
        assertThat(moved(OPEN, "open|2026-11-10T14:59:00Z|clean|passing|alex||")).isFalse();
        // Checks that run again, a merge GitHub is still working out, and the good answer to either say nothing.
        assertThat(moved(OPEN, "open|2026-11-10T14:00:00Z|||alex||")).isFalse();
        assertThat(moved("open|2026-11-10T14:00:00Z|||alex||", OPEN)).isFalse();
        assertThat(moved("open|2026-11-10T14:00:00Z|||alex||", "open|2026-11-10T14:00:00Z|clean|failing|alex||")).isTrue();
    }

    @Test
    void aPullRequestFirstSeenAfterTheQuestionMovesItAndOneThatIsGoneDoesNot()
    {
        assertThat(PullFacts.moved(Optional.empty(), Optional.of(OPEN), ASKED)).isTrue();
        assertThat(PullFacts.moved(Optional.of(OPEN), Optional.empty(), ASKED)).isFalse();
        assertThat(PullFacts.moved(Optional.empty(), Optional.empty(), ASKED)).isFalse();
    }

    private static boolean moved(String before, String now)
    {
        return PullFacts.moved(Optional.of(before), Optional.of(now), ASKED);
    }
}
