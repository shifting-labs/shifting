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
package io.github.shiftinglabs.shifting.agent.spi;

import io.github.shiftinglabs.codej.Tool;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestDiscussionContextBridge
{
    @Test
    void itsToolReadsOneSectionFromAnOffset()
            throws Exception
    {
        Tool tool = new DiscussionContextBridge(query -> query.section() + "@" + query.offset()).tool();
        assertThat(tool.name()).isEqualTo(DiscussionContextBridge.TOOL_NAME);
        assertThat(tool.subagents()).isFalse();
        assertThat(tool.call("{\"section\":\"history\"}")).isEqualTo("history@0");
        assertThat(tool.call("{\"section\":\"source\",\"offset\":120}")).isEqualTo("source@120");

        assertThatThrownBy(() -> tool.call("{}")).hasMessage("section is required");
        assertThatThrownBy(() -> tool.call("{\"section\":\"secrets\"}")).hasMessage("Unknown discussion section");
        assertThatThrownBy(() -> tool.call("{\"section\":\"source\",\"offset\":-1}")).hasMessage("offset must be non-negative");
        assertThatThrownBy(() -> tool.call("{\"section\":\"source\",\"offset\":1.5}")).hasMessage("offset must be an integer");
        assertThatThrownBy(() -> tool.call("{\"section\":\"source\",\"page\":2}")).hasMessage("Unexpected arguments");
    }
}
