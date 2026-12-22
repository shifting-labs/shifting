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
package io.github.shiftinglabs.shifting.persistence.sqlite.entity;

import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail.CiStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class TestPullRequestEntity
{
    @Test
    void onlyAFailureRightAfterARerunMayBeTheOneBefore()
    {
        Instant pushed = Instant.parse("2026-12-01T09:00:00Z");
        Instant rerun = pushed.plusSeconds(600);
        PullRequestEntity row = new PullRequestEntity();
        row.setHeadPushedAt(pushed);
        row.observeChecks(CiStatus.PENDING, pushed, pushed.plusSeconds(5));
        assertThat(row.mayBeOldFailure(CiStatus.FAILING, pushed, pushed.plusSeconds(10))).isFalse();
        row.observeChecks(CiStatus.FAILING, pushed, pushed.plusSeconds(60));
        row.observeChecks(CiStatus.PENDING, pushed, rerun);

        assertThat(row.mayBeOldFailure(CiStatus.FAILING, pushed, rerun.plusSeconds(59))).isTrue();
        assertThat(row.mayBeOldFailure(CiStatus.PASSING, pushed, rerun.plusSeconds(59))).isFalse();
        assertThat(row.mayBeOldFailure(CiStatus.FAILING, pushed, rerun.plusSeconds(60))).isFalse();
        assertThat(row.mayBeOldFailure(CiStatus.FAILING, rerun.plusSeconds(10), rerun.plusSeconds(59))).isFalse();
    }
}
