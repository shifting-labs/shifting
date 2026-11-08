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
import com.bytequay.agent.spi.PullRequestContextBridge;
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
    private final AtomicReference<Optional<PullRequestContextBridge>> pullRequest = new AtomicReference<>(Optional.empty());
    private final TaskToolCatalog catalog = TaskToolCatalog.builder()
            .reviews(taskId -> taskId.equals("review") ? Optional.of(new ReviewBridge(ImmutableList.of(), "Review privately")) : Optional.empty())
            .issueContexts(taskId -> taskId.equals("task-1") ? current.get() : Optional.empty())
            .pullRequestContexts(taskId -> taskId.equals("assigned") ? pullRequest.get() : Optional.empty())
            .build();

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
    void anAssignedTaskReadsItsSavedPullRequestWithStrictArgumentsAndRevocation()
            throws Exception
    {
        pullRequest.set(Optional.of(new PullRequestContextBridge(query -> "saved " + query.section() + " from " + query.offset())));
        TaskToolCatalog.SessionTools offered = catalog.forSession("assigned", FULL);

        assertThat(offered.instructions()).isEqualTo(PullRequestContextBridge.INSTRUCTION);
        Tool context = offered.tools().getFirst();
        assertThat(offered.tools()).hasSize(1);
        assertThat(context.name()).isEqualTo(PullRequestContextBridge.TOOL_NAME);
        assertThat(context.subagents()).isTrue();
        assertThat(context.call("{\"section\":\"snapshot\"}")).isEqualTo("saved snapshot from 0");
        assertThat(context.call("{\"section\":\"discussion\",\"offset\":40}")).isEqualTo("saved discussion from 40");
        for (String invalid : ImmutableList.of("{}", "{\"section\":\"other\"}", "{\"section\":\"snapshot\",\"taskId\":\"other\"}",
                "{\"section\":\"snapshot\",\"offset\":-1}", "{\"section\":\"snapshot\",\"offset\":0.5}",
                "{\"section\":\"snapshot\",\"offset\":2147483648}", "{\"section\":\"snapshot\",\"repo\":\"other/repo\"}", "not json")) {
            assertThatThrownBy(() -> context.call(invalid)).isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid read_pull_request_context arguments");
        }
        pullRequest.set(Optional.empty());
        assertThatThrownBy(() -> context.call("{\"section\":\"snapshot\"}")).isInstanceOf(IllegalStateException.class).hasMessage("PR context is no longer available");
        assertThat(catalog.forSession("assigned", new AgentPermissionScope(AgentPermissionPolicy.AUTO, SessionAccess.READ_ONLY, false, false)))
                .isEqualTo(TaskToolCatalog.SessionTools.NONE);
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
