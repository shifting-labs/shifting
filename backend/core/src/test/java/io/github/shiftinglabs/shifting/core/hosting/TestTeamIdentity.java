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
package io.github.shiftinglabs.shifting.core.hosting;

import com.google.common.collect.ImmutableMap;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class TestTeamIdentity
{
    private static final TeamIdentity IDENTITY = new TeamIdentity(1, "viewer", ImmutableMap.of(1L, "viewer", 2L, "ada", 3L, "grace"));

    @Test
    void connectsAMemberAndTheViewerOnlyThroughAMentionOrAReviewOfTheOthersPullRequest()
    {
        assertThat(IDENTITY.directInteractions(2, "Thanks @viewer", Optional.empty())).containsExactly(2L);
        assertThat(IDENTITY.directInteractions(2, "Looks good", Optional.of(1L))).containsExactly(2L);
        assertThat(IDENTITY.directInteractions(2, "Looks good", Optional.of(3L))).isEmpty();
        assertThat(IDENTITY.directInteractions(1, "cc @ada and @grace", Optional.empty())).containsExactly(2L, 3L);
        assertThat(IDENTITY.directInteractions(1, "Looks good", Optional.of(3L))).containsExactly(3L);
        assertThat(IDENTITY.directInteractions(1, "@viewer", Optional.of(1L))).isEmpty();
        assertThat(IDENTITY.directInteractions(4, "@viewer @ada", Optional.of(1L))).isEmpty();
    }
}
