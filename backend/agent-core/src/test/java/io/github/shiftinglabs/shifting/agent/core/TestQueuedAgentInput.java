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
package io.github.shiftinglabs.shifting.agent.core;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;

import static io.github.shiftinglabs.shifting.agent.core.QueuedAgentInput.PREVIEW_LENGTH;
import static org.assertj.core.api.Assertions.assertThat;

class TestQueuedAgentInput
{
    @Test
    void previewCountsCodePointsAndNeverSplitsAPair()
    {
        String emoji = Character.toString(0x1F600);
        assertThat(QueuedAgentInput.preview(emoji.repeat(PREVIEW_LENGTH))).isEqualTo(emoji.repeat(PREVIEW_LENGTH));
        assertThat(QueuedAgentInput.preview("a" + emoji.repeat(PREVIEW_LENGTH))).isEqualTo("a" + emoji.repeat(PREVIEW_LENGTH - 2) + "…");
        assertThat(QueuedAgentInput.preview("  one\n\ttwo  ")).isEqualTo("one two");
    }

    @Test
    void previewsOnlyTheUsersWordsAfterWhatTheirAgentReadsFirst()
    {
        for (String link : ImmutableList.of("Private local review comment c1.", "Private learning discussion c1.", "Private review finding f1.", "Private shared talk s1,s2.")) {
            assertThat(QueuedAgentInput.preview(link + "\nRead it first.\nRules.\n\nUser comment:\nnarrow the lock\n\nUser comment:\nand this"))
                    .isEqualTo("narrow the lock User comment: and this");
        }
        String typed = "Private notes.\n\nUser comment:\nkeep this";
        assertThat(QueuedAgentInput.preview(typed)).isEqualTo("Private notes. User comment: keep this");
    }
}
