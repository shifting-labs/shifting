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
package com.bytequay.agent.core;

import com.bytequay.agent.Tool;
import com.bytequay.agent.spi.AgentPermissionPolicy;
import com.bytequay.agent.spi.AgentPermissionScope;
import com.bytequay.agent.spi.IssueContextBridge;
import com.bytequay.agent.spi.ReviewBridge;
import com.bytequay.agent.spi.SessionAccess;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestTaskToolCatalog
{
    private static final AgentPermissionScope FULL = new AgentPermissionScope(AgentPermissionPolicy.AUTO, SessionAccess.FULL, false, true);

    private final AtomicInteger reads = new AtomicInteger();
    private final AtomicReference<Optional<IssueContextBridge>> current = new AtomicReference<>(Optional.of(new IssueContextBridge(() -> {
        reads.incrementAndGet();
        return "Accepted source";
    }, IssueContextBridge.INSTRUCTION)));
    private final TaskToolCatalog catalog = new TaskToolCatalog(
            taskId -> taskId.equals("review") ? Optional.of(new ReviewBridge(ImmutableList.of(), "Review privately")) : Optional.empty(),
            taskId -> taskId.equals("task-1") ? current.get() : Optional.empty());

    @Test
    void findsReviewsAndIssueBoundTasks()
    {
        assertThat(catalog.review("review")).isTrue();
        assertThat(catalog.review("task-1")).isFalse();
        assertThat(catalog.issueBound("task-1")).isTrue();
        assertThat(catalog.issueBound("task-2")).isFalse();
    }

    @Test
    void anIssueBoundTaskGetsItsContextToolAndInstruction()
            throws Exception
    {
        TaskToolCatalog.SessionTools offered = catalog.forSession("task-1", FULL);

        // The bridge's own instruction, with its privacy rules.
        assertThat(offered.instructions()).isEqualTo(current.get().orElseThrow().instruction()).contains(IssueContextBridge.INSTRUCTION);
        Tool issue = offered.tools().getFirst();
        assertThat(offered.tools()).hasSize(1);
        assertThat(issue.name()).isEqualTo(IssueContextBridge.TOOL_NAME);
        // The root agent and the task's native subagents read the same task-bound context.
        assertThat(issue.subagents()).isTrue();
        JsonNode schema = new ObjectMapper().readTree(issue.inputSchema());
        assertThat(schema.path("properties").isEmpty()).isTrue();
        assertThat(schema.path("additionalProperties").booleanValue()).isFalse();
        assertThat(reads).hasValue(0);
        assertThat(issue.call("{}")).isEqualTo("Accepted source");
        assertThat(reads).hasValue(1);
    }

    @Test
    void theContextToolTakesNoArgumentsAndReadsTheBridgeOnEveryCall()
            throws Exception
    {
        Tool issue = catalog.forSession("task-1", FULL).tools().getFirst();
        for (String invalid : ImmutableList.of("[]", "{\"taskId\":\"task-2\"}", "{\"issueId\":42}", "{\"refresh\":true}", "not json")) {
            assertThatThrownBy(() -> issue.call(invalid)).isInstanceOf(IllegalArgumentException.class).hasMessage("read_issue_context accepts no arguments");
        }
        current.set(Optional.of(new IssueContextBridge(() -> "Updated local observations", IssueContextBridge.INSTRUCTION)));
        assertThat(issue.call("{}")).isEqualTo("Updated local observations");
        current.set(Optional.empty());
        assertThatThrownBy(() -> issue.call("{}")).isInstanceOf(IllegalStateException.class)
                .hasMessage("Unable to read local issue context: Issue context is no longer available for this task");
    }

    @Test
    void unboundAndRestrictedSessionsGetNothing()
    {
        assertThat(catalog.forSession("task-2", FULL)).isEqualTo(TaskToolCatalog.SessionTools.NONE);
        for (SessionAccess access : ImmutableList.of(SessionAccess.READ_ONLY, SessionAccess.REVIEW_READ_ONLY, SessionAccess.TEXT_ONLY, SessionAccess.TOOLS_ONLY)) {
            assertThat(catalog.forSession("task-1", new AgentPermissionScope(AgentPermissionPolicy.AUTO, access, false, false))).isEqualTo(TaskToolCatalog.SessionTools.NONE);
        }
    }
}
