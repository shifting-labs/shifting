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
}
