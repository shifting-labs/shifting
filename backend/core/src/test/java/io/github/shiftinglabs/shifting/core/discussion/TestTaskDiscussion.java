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
package io.github.shiftinglabs.shifting.core.discussion;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class TestTaskDiscussion
{
    @Test
    void runsOnAnyNamedAccount()
    {
        for (String prefix : ImmutableList.of("claude-account-", "codex-account-", "antigravity-account-", "deepseek-key-")) {
            String lane = prefix + UUID.randomUUID();
            assertThat(discussion(lane).providerLane()).isEqualTo(lane);
        }
    }

    private static TaskDiscussion discussion(String lane)
    {
        Instant now = Instant.parse("2026-09-21T00:00:00Z");
        return new TaskDiscussion("d1", "task-1", new DiscussionAnchor("turn-1", "quote", 1, "a".repeat(64)), Optional.empty(), Optional.of("history"), lane,
                Optional.empty(), Optional.empty(), ImmutableList.of(), false, now, now, 0, Optional.empty(), Optional.empty());
    }
}
