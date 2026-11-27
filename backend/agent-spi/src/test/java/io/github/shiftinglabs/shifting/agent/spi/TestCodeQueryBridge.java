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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.codej.Tool;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestCodeQueryBridge
{
    @Test
    void aTypedQueryReachesTheGraphAndAnyOtherCallFails()
            throws Exception
    {
        Tool tool = new CodeQueryBridge(query -> "symbols for " + query.query().orElseThrow(), "use the graph").tool();

        assertThat(tool.name()).isEqualTo(CodeQueryBridge.TOOL_NAME);
        assertThat(tool.subagents()).isTrue();
        assertThat(tool.call("{\"operation\":\"SYMBOLS\",\"path\":\"src/main.go\",\"limit\":20,\"query\":\"cleanup\"}")).isEqualTo("symbols for cleanup");
        for (String arguments : ImmutableList.of(
                "{}",
                "{\"query\":\"  \"}",
                "{\"query\":\"x\",\"path\":\"/\"}",
                "{\"query\":5}",
                "{\"operation\":\"executeCommand\",\"path\":\"src/main.go\",\"limit\":20}",
                "{\"operation\":\"DOCUMENT_SYMBOLS\",\"path\":\"../private.go\",\"limit\":20}",
                "{\"operation\":\"DOCUMENT_SYMBOLS\",\"path\":\".git/config\",\"limit\":20}",
                "{\"operation\":\"REFERENCES\",\"path\":\"src/main.go\",\"line\":1.5,\"column\":1,\"limit\":20}",
                "{\"operation\":\"DOCUMENT_SYMBOLS\",\"path\":\"src/main.go\",\"limit\":201}",
                "{\"operation\":\"DOCUMENT_SYMBOLS\",\"path\":\"src/main.go\",\"limit\":20,\"taskId\":\"other\"}")) {
            assertThatThrownBy(() -> tool.call(arguments)).as(arguments).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
