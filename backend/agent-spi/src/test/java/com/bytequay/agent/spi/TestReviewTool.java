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
package com.bytequay.agent.spi;

import com.bytequay.agent.Tool;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestReviewTool
{
    @Test
    void readOnlySessionsCarryContextReadsAndRootOnlyArtifactWrites()
    {
        Tool context = tool("agenda_context", true);
        Tool save = tool("artifact_save", false);
        Tool offer = tool("artifact_offer", false);
        assertThatCode(() -> ReviewTool.checkSessionTools(SessionAccess.READ_ONLY, ImmutableList.of(context, offer, save))).doesNotThrowAnyException();
        assertThatThrownBy(() -> ReviewTool.checkSessionTools(SessionAccess.READ_ONLY, ImmutableList.of(tool("artifact_offer", true))))
                .isInstanceOf(IllegalArgumentException.class);
        // A child could otherwise overwrite the page the root agent is writing.
        assertThatThrownBy(() -> ReviewTool.checkSessionTools(SessionAccess.READ_ONLY, ImmutableList.of(tool("artifact_save", true))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ReviewTool.checkSessionTools(SessionAccess.READ_ONLY, ImmutableList.of(tool("assistant_act", false))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ReviewTool.checkSessionTools(SessionAccess.TOOLS_ONLY, ImmutableList.of(save)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void taskSessionsTakeTheirCatalogToolsAndTextOnlySessionsTakeNone()
    {
        Tool catalog = Tool.withSchema("read_issue_context", "Read the issue", "{}", arguments -> "issue");
        assertThatCode(() -> ReviewTool.checkSessionTools(SessionAccess.FULL, ImmutableList.of(catalog))).doesNotThrowAnyException();
        assertThatCode(() -> ReviewTool.checkSessionTools(SessionAccess.REVIEW_READ_ONLY, ImmutableList.of(catalog))).doesNotThrowAnyException();
        assertThatThrownBy(() -> ReviewTool.checkSessionTools(SessionAccess.TEXT_ONLY, ImmutableList.of(catalog))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ReviewTool.checkSessionTools(SessionAccess.READ_ONLY, ImmutableList.of(catalog))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void toolsKeepTheirSchemaAndRejectUnknownNames()
            throws Exception
    {
        Tool tool = ReviewTool.of("review_echo", "Echoes", ImmutableMap.of("type", "object", "properties", ImmutableMap.of()), arguments -> "echo " + arguments);

        assertThat(tool.inputSchema()).isEqualTo("{\"type\":\"object\",\"properties\":{}}");
        assertThat(tool.call("{}")).isEqualTo("echo {}");
        assertThatThrownBy(() -> ReviewTool.of("shell", "Runs anything", ImmutableMap.of(), arguments -> "")).isInstanceOf(IllegalArgumentException.class);
    }

    private static Tool tool(String name, boolean subagents)
    {
        Tool tool = ReviewTool.of(name, "A tool", ImmutableMap.of("type", "object"), arguments -> "{}");
        return subagents ? tool.forSubagents() : tool;
    }
}
