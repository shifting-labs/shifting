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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.codej.Tool;
import io.github.shiftinglabs.shifting.agent.spi.AgentApprovalHandler;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionScope;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultBridge;
import io.github.shiftinglabs.shifting.agent.spi.SessionAccess;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestTaskToolCatalogDevelopment
{
    private static final AgentApprovalHandler NO_APPROVALS = (request, timeout) -> {
        throw new AssertionError("Nothing here asks for approval");
    };
    private static final AgentPermissionScope FULL = new AgentPermissionScope(AgentPermissionPolicy.AUTO, SessionAccess.FULL, false, false);

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void aDevelopmentTurnGetsItsToolsAndTheBridgesInstruction()
    {
        DevelopmentResultBridge bridge = new DevelopmentResultBridge("turn-1", DevelopmentResultBridge.INSTRUCTION, false, false, Optional.empty());
        TaskToolCatalog catalog = TaskToolCatalog.builder().developments(taskId -> taskId.equals("task-1") ? Optional.of(bridge) : Optional.empty()).build();
        TaskToolCatalog.SessionTools offered = catalog.forSession("task-1", FULL, NO_APPROVALS);

        assertThat(offered.tools()).extracting(Tool::name).containsExactly(DevelopmentResultBridge.TOOL_NAME, DevelopmentResultBridge.PUBLISH_TOOL_NAME);
        // The receipt counts only from the root's own call, so a subagent may call these as before.
        assertThat(offered.tools()).allMatch(Tool::subagents);
        assertThat(offered.instructions()).isEqualTo(bridge.instruction())
                .contains("readyForDelivery=false", "automation settings control delivery", "explicit user restriction").doesNotContain("stopAfter");
        assertThat(catalog.forSession("task-2", FULL, NO_APPROVALS)).isEqualTo(new TaskToolCatalog.SessionTools(ImmutableList.of(), ""));
        // A review reports nothing for delivery, and a one-shot helper gets no task tools.
        assertThat(catalog.forSession("task-1", new AgentPermissionScope(AgentPermissionPolicy.AUTO, SessionAccess.FULL, true, false), NO_APPROVALS))
                .isEqualTo(new TaskToolCatalog.SessionTools(ImmutableList.of(), ""));
        assertThat(catalog.forSession("task-1", new AgentPermissionScope(AgentPermissionPolicy.AUTO, SessionAccess.TEXT_ONLY, false, false), NO_APPROVALS))
                .isEqualTo(new TaskToolCatalog.SessionTools(ImmutableList.of(), ""));
    }

    @Test
    void theReportReturnsAReceiptForItsTurnAndRefusesExpiredOrInvalidClaims()
            throws Exception
    {
        AtomicReference<Optional<DevelopmentResultBridge>> active = new AtomicReference<>(Optional.of(
                new DevelopmentResultBridge("turn-1", DevelopmentResultBridge.INSTRUCTION, false, false, Optional.empty())));
        Tool report = tools(TaskToolCatalog.builder().developments(taskId -> active.get()).build()).get(DevelopmentResultBridge.TOOL_NAME);

        JsonNode schema = json.readTree(report.inputSchema());
        assertThat(schema.path("properties").size()).isEqualTo(3);
        assertThat(schema.path("properties").has("stopAfter")).isFalse();
        String receipt = report.call("{\"readyForDelivery\":true,\"message\":\"done\"}");
        assertThat(DevelopmentResultTool.readReceipt(receipt, "turn-1")).hasValueSatisfying(value -> {
            assertThat(value.readyForDelivery()).isTrue();
            assertThat(value.message()).contains("done");
        });
        for (String input : ImmutableList.of(
                "{}", "{\"readyForDelivery\":\"true\"}", "{\"readyForDelivery\":true,\"threadId\":\"root\"}",
                "{\"readyForDelivery\":true,\"stopAfter\":\"draft\"}", "{\"readyForDelivery\":true,\"message\":null}",
                "{\"readyForDelivery\":true,\"message\":\"" + "a".repeat(4001) + "\"}")) {
            assertThatThrownBy(() -> report.call(input)).as(input).isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid report_development_result arguments");
        }
        active.set(Optional.of(new DevelopmentResultBridge("turn-2", DevelopmentResultBridge.INSTRUCTION, false, false, Optional.empty())));
        assertThatThrownBy(() -> report.call("{\"readyForDelivery\":true}")).hasMessage("Development reporting is unavailable for this turn");
    }

    @Test
    void learningReportsAreOfferedOnlyToSummaryRefinement()
            throws Exception
    {
        for (boolean allowed : ImmutableList.of(false, true)) {
            DevelopmentResultBridge bridge = new DevelopmentResultBridge("turn-1", DevelopmentResultBridge.INSTRUCTION, allowed, false, Optional.empty());
            Tool report = tools(TaskToolCatalog.builder().developments(taskId -> Optional.of(bridge)).build()).get(DevelopmentResultBridge.TOOL_NAME);
            JsonNode properties = json.readTree(report.inputSchema()).path("properties");

            assertThat(properties.has("learningSummary")).isEqualTo(allowed);
            String input = "{\"readyForDelivery\":true,\"learningSummary\":{\"purpose\":\"Purpose\",\"commits\":[]}}";
            if (allowed) {
                assertThat(properties.path("learningSummary").path("properties").toString()).contains("purpose", "commits")
                        .doesNotContain("combinedResult", "evidence", "limitations");
                assertThat(report.call(input)).contains("Purpose").doesNotContain("combinedResult", "evidence", "limitations");
            }
            else {
                assertThatThrownBy(() -> report.call(input)).isInstanceOf(IllegalArgumentException.class);
            }
        }
    }

    @Test
    void namingUsesTheToolOfTheTurnItStartedIn()
            throws Exception
    {
        AtomicReference<String> proposed = new AtomicReference<>();
        AtomicReference<String> activeTurn = new AtomicReference<>("turn-1");
        TaskToolCatalog catalog = TaskToolCatalog.builder()
                .developments(taskId -> Optional.of(new DevelopmentResultBridge(activeTurn.get(), DevelopmentResultBridge.NAMING_INSTRUCTION, false, false,
                        Optional.of((title, branch) -> {
                            proposed.set(title + " " + branch.orElse("unchanged"));
                            return "Renamed the task: " + title + ". " + branch.map(value -> "Proposed branch: user/bytequay/" + value + ".").orElse("Kept the current branch.");
                        }))))
                .build();
        TaskToolCatalog.SessionTools offered = catalog.forSession("task-1", FULL, NO_APPROVALS);
        Tool rename = offered.tools().stream().filter(tool -> tool.name().equals(DevelopmentResultBridge.RENAME_TASK_TOOL_NAME)).findFirst().orElseThrow();

        assertThat(rename.call("{\"title\":\"Convert storage time millis\",\"branch\":\"convert-storage-time-millis-to-micro\"}"))
                .isEqualTo("Renamed the task: Convert storage time millis. Proposed branch: user/bytequay/convert-storage-time-millis-to-micro.");
        assertThat(proposed.get()).isEqualTo("Convert storage time millis convert-storage-time-millis-to-micro");
        assertThat(rename.call("{\"title\":\"Keep the user's branch\"}")).isEqualTo("Renamed the task: Keep the user's branch. Kept the current branch.");
        assertThat(proposed.get()).isEqualTo("Keep the user's branch unchanged");
        for (String invalid : ImmutableList.of("{}", "{\"branch\":\"fix-bug\"}", "{\"title\":\" \"}", "{\"title\":\"%s\"}".formatted("x".repeat(37)),
                "{\"title\":\"Fix\",\"branch\":\"user/bytequay/fix-bug\"}", "{\"title\":\"Fix\",\"branch\":\"../main\"}",
                "{\"title\":\"Fix\",\"taskId\":\"other\"}", "{\"title\":\"Fix\",\"branch\":\"fix-bug\",\"taskId\":\"other\"}")) {
            assertThatThrownBy(() -> rename.call(invalid)).as(invalid).isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid rename_task arguments");
        }
        assertThat(offered.instructions()).contains("provider process is verified stopped", "candidate is not the active branch", "actual diff", "instead of git branch -m")
                .doesNotContain("Use the returned full branch name");
        activeTurn.set("turn-2");
        proposed.set(null);
        assertThatThrownBy(() -> rename.call("{\"title\":\"Fix another bug\",\"branch\":\"fix-another-bug\"}")).hasMessage("Task naming is unavailable for this turn");
        assertThat(proposed.get()).isNull();
    }

    @Test
    void theDraftPullRequestIsPublishedByByteQuayAndARefusalIsReadable()
            throws Exception
    {
        List<String> published = new ArrayList<>();
        TaskToolCatalog catalog = TaskToolCatalog.builder()
                .developments(taskId -> Optional.of(new DevelopmentResultBridge("turn-1", DevelopmentResultBridge.INSTRUCTION, false, false, Optional.empty())))
                .draftPullRequests((taskId, title, body) -> {
                    if (title.equals("Closed window")) {
                        throw new IllegalStateException("ByteQuay is not requesting a draft pull request for this task right now");
                    }
                    published.add(taskId + "|" + title + "|" + body);
                    return "Pushed abc; created draft pull request https://github.com/owner/repo/pull/7";
                })
                .build();
        Tool publish = tools(catalog).get(DevelopmentResultBridge.PUBLISH_TOOL_NAME);

        assertThat(publish.call("{\"title\":\"Add a thing\",\"body\":\"Why it changed\"}")).contains("created draft pull request");
        assertThat(published).containsExactly("task-1|Add a thing|Why it changed");
        // A refusal reaches the agent as readable text.
        assertThatThrownBy(() -> publish.call("{\"title\":\"Closed window\",\"body\":\"Why it changed\"}"))
                .hasMessage("Publication was refused: ByteQuay is not requesting a draft pull request for this task right now");
        for (String input : ImmutableList.of(
                "{}", "{\"title\":\"Only a title\"}", "{\"body\":\"Only a body\"}",
                "{\"title\":\"  \",\"body\":\"blank title\"}", "{\"title\":42,\"body\":\"wrong type\"}",
                "{\"title\":\"Add a thing\",\"body\":\"x\",\"draft\":false}",
                "{\"title\":\"" + "a".repeat(257) + "\",\"body\":\"too long\"}")) {
            assertThatThrownBy(() -> publish.call(input)).as(input).isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid create_draft_pull_request arguments");
        }
        assertThat(published).hasSize(1);
    }

    private static Map<String, Tool> tools(TaskToolCatalog catalog)
    {
        return catalog.forSession("task-1", FULL, NO_APPROVALS).tools().stream().collect(toImmutableMap(Tool::name, tool -> tool));
    }
}
