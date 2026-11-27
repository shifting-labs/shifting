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
import io.github.shiftinglabs.shifting.agent.spi.GoogleWorkspaceBridge;
import io.github.shiftinglabs.shifting.agent.spi.IssueContextBridge;
import io.github.shiftinglabs.shifting.agent.spi.MemoryBridge;
import io.github.shiftinglabs.shifting.agent.spi.PullRequestContextBridge;
import io.github.shiftinglabs.shifting.agent.spi.RelatedWorkspaceBridge;
import io.github.shiftinglabs.shifting.agent.spi.ReviewBridge;
import io.github.shiftinglabs.shifting.agent.spi.SessionAccess;
import io.github.shiftinglabs.shifting.agent.spi.WorkItemBridge;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestTaskToolCatalog
{
    private static final AgentApprovalHandler NO_APPROVALS = (request, timeout) -> {
        throw new AssertionError("Nothing here asks for approval");
    };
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
        TaskToolCatalog.SessionTools offered = catalog.forSession("task-1", FULL, NO_APPROVALS);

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
        Tool issue = catalog.forSession("task-1", FULL, NO_APPROVALS).tools().getFirst();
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
        TaskToolCatalog.SessionTools offered = catalog.forSession("assigned", FULL, NO_APPROVALS);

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
        assertThat(catalog.forSession("assigned", new AgentPermissionScope(AgentPermissionPolicy.AUTO, SessionAccess.READ_ONLY, false, false), NO_APPROVALS))
                .isEqualTo(new TaskToolCatalog.SessionTools(ImmutableList.of(), ""));
    }

    @Test
    void workItemsPassTheCallThroughAndNameTheirFailures()
            throws Exception
    {
        AtomicReference<String> called = new AtomicReference<>();
        TaskToolCatalog work = TaskToolCatalog.builder().workItems(taskId -> Optional.of(new WorkItemBridge(raw -> {
            called.set(raw);
            if (raw.contains("BROKEN")) {
                throw new IllegalStateException("store is closed");
            }
            return "Retained context";
        }))).build();
        TaskToolCatalog.SessionTools offered = work.forSession("task-1", FULL, NO_APPROVALS);

        assertThat(offered.instructions()).isEqualTo(WorkItemBridge.INSTRUCTION);
        Tool items = offered.tools().getFirst();
        assertThat(items.name()).isEqualTo(WorkItemBridge.TOOL_NAME);
        assertThat(items.subagents()).isTrue();
        JsonNode schema = new ObjectMapper().readTree(items.inputSchema());
        assertThat(schema.at("/properties/action/enum").toString())
                .isEqualTo("[\"LIST\",\"READ\",\"CREATE\",\"MARK_EPIC\",\"ASSIGN_EPIC\",\"LINK_CONTEXT\",\"UNLINK_CONTEXT\"]");
        assertThat(schema.at("/properties/targetId/type").asText()).isEqualTo("string");
        for (String request : ImmutableList.of("{\"action\":\"READ\"}", "{\"action\":\"MARK_EPIC\",\"id\":\"local-item\"}",
                "{\"action\":\"ASSIGN_EPIC\",\"id\":\"child\",\"epicId\":\"LOCAL:local-item\"}",
                "{\"action\":\"LINK_CONTEXT\",\"id\":\"local-item\",\"targetId\":\"context-item\"}")) {
            assertThat(items.call(request)).isEqualTo("Retained context");
            assertThat(called.get()).isEqualTo(request);
        }
        assertThatThrownBy(() -> items.call("{\"action\":\"BROKEN\"}")).hasMessage("Work item call failed: store is closed");
        assertThat(work.forSession("task-1", new AgentPermissionScope(AgentPermissionPolicy.AUTO, SessionAccess.TEXT_ONLY, false, false), NO_APPROVALS))
                .isEqualTo(new TaskToolCatalog.SessionTools(ImmutableList.of(), ""));
    }

    @Test
    void googleWorkspaceStaysOutOfReviewsAndHidesItsFailures()
            throws Exception
    {
        TaskToolCatalog google = TaskToolCatalog.builder().googleWorkspace(taskId -> Optional.of(new GoogleWorkspaceBridge(raw -> {
            if (raw.contains("CALENDAR")) {
                throw new IllegalStateException("token expired for me@example.com");
            }
            return "Saved mail";
        }))).build();
        TaskToolCatalog.SessionTools offered = google.forSession("task-1", FULL, NO_APPROVALS);

        assertThat(offered.instructions()).isEqualTo(GoogleWorkspaceBridge.INSTRUCTION);
        Tool workspace = offered.tools().getFirst();
        assertThat(workspace.name()).isEqualTo(GoogleWorkspaceBridge.TOOL_NAME);
        assertThat(workspace.call("{\"action\":\"LIST\",\"source\":\"MAIL\"}")).isEqualTo("Saved mail");
        assertThatThrownBy(() -> workspace.call("{\"action\":\"LIST\",\"source\":\"CALENDAR\"}"))
                .hasMessage("Google data could not be read. Check access in Settings or list saved items again.");
        assertThat(google.forSession("task-1", new AgentPermissionScope(AgentPermissionPolicy.AUTO, SessionAccess.FULL, true, false), NO_APPROVALS))
                .isEqualTo(new TaskToolCatalog.SessionTools(ImmutableList.of(), ""));
    }

    @Test
    void relatedWorkStaysWithTheRootAndOutOfReviews()
            throws Exception
    {
        TaskToolCatalog related = TaskToolCatalog.builder().relatedWork(taskId -> Optional.of(new RelatedWorkspaceBridge(raw -> {
            if (raw.contains("START")) {
                throw new IllegalArgumentException();
            }
            return "linked " + raw;
        }))).build();
        TaskToolCatalog.SessionTools offered = related.forSession("task-1", FULL, NO_APPROVALS);

        assertThat(offered.instructions()).isEqualTo(RelatedWorkspaceBridge.INSTRUCTION);
        Tool work = offered.tools().getFirst();
        assertThat(work.name()).isEqualTo(RelatedWorkspaceBridge.TOOL_NAME);
        assertThat(work.subagents()).isFalse();
        assertThat(work.call("{\"action\":\"READ\"}")).isEqualTo("linked {\"action\":\"READ\"}");
        assertThatThrownBy(() -> work.call("{\"action\":\"START\"}")).hasMessage("Related work failed: Request rejected");
        assertThat(related.forSession("task-1", new AgentPermissionScope(AgentPermissionPolicy.AUTO, SessionAccess.FULL, true, false), NO_APPROVALS))
                .isEqualTo(new TaskToolCatalog.SessionTools(ImmutableList.of(), ""));
    }

    @Test
    void memoryReadsAreForEveryAgentAndSavesForTheRoot()
            throws Exception
    {
        List<String> calls = new ArrayList<>();
        TaskToolCatalog memory = TaskToolCatalog.builder().memories(taskId -> Optional.of(new MemoryBridge(arguments -> {
            calls.add(arguments);
            return "memory " + arguments;
        }))).build();
        TaskToolCatalog.SessionTools offered = memory.forSession("task-1", FULL, NO_APPROVALS);

        assertThat(offered.instructions()).isEqualTo(MemoryBridge.INSTRUCTION);
        Tool search = offered.tools().get(0);
        Tool save = offered.tools().get(1);
        assertThat(search.name()).isEqualTo(MemoryBridge.TOOL_NAME);
        assertThat(search.subagents()).isTrue();
        assertThat(save.name()).isEqualTo(MemoryBridge.SAVE_TOOL_NAME);
        assertThat(save.subagents()).isFalse();
        assertThat(new ObjectMapper().readTree(search.inputSchema()).at("/properties/action/enum").toString()).isEqualTo("[\"SEARCH\",\"READ\"]");
        assertThat(new ObjectMapper().readTree(save.inputSchema()).at("/properties/action/enum").toString()).isEqualTo("[\"REPORT\",\"REMEMBER\"]");
        assertThat(search.call("{\"action\":\"SEARCH\",\"query\":\"docs\"}")).isEqualTo("memory {\"action\":\"SEARCH\",\"query\":\"docs\"}");
        assertThat(save.call("{\"action\":\"REMEMBER\"}")).isEqualTo("memory {\"action\":\"REMEMBER\"}");
        // Each tool keeps to its own actions, whatever the provider let through its schema.
        assertThatThrownBy(() -> search.call("{\"action\":\"REMEMBER\"}")).hasMessage("repository_memory takes only SEARCH or READ");
        assertThatThrownBy(() -> save.call("{\"action\":\"READ\"}")).hasMessage("repository_memory_save takes only REPORT or REMEMBER");
        assertThat(calls).hasSize(2);
    }

    @Test
    void aReviewGetsItsOwnToolsFoundAgainOnEachCallAndKeepsWritesFromItsHelpers()
            throws Exception
    {
        AtomicReference<String> context = new AtomicReference<>("first diff");
        Tool read = Tool.withSchema("review_get_context", "Read the review", "{\"type\":\"object\"}", arguments -> context.get()).forSubagents();
        Tool finish = Tool.withSchema("review_finish", "Finish the review", "{\"type\":\"object\"}", arguments -> "finished");
        AtomicReference<Optional<ReviewBridge>> review = new AtomicReference<>(Optional.of(new ReviewBridge(ImmutableList.of(read, finish), "Review privately")));
        TaskToolCatalog reviews = TaskToolCatalog.builder()
                .reviews(taskId -> review.get())
                .workItems(taskId -> Optional.of(new WorkItemBridge(raw -> "items")))
                .build();
        AgentPermissionScope reviewing = new AgentPermissionScope(AgentPermissionPolicy.AUTO, SessionAccess.FULL, true, false).withReadOnlySubagents(true);
        TaskToolCatalog.SessionTools offered = reviews.forSession("review", reviewing, NO_APPROVALS);

        assertThat(offered.instructions()).startsWith("Review privately");
        assertThat(offered.tools()).extracting(Tool::name).containsExactly("review_get_context", "review_finish", WorkItemBridge.TOOL_NAME);
        assertThat(offered.tools()).extracting(Tool::subagents).containsExactly(true, false, false);
        assertThat(reviews.reviewChildContext("review")).isTrue();
        Tool offeredRead = offered.tools().getFirst();
        assertThat(offeredRead.call("{}")).isEqualTo("first diff");
        context.set("moved diff");
        assertThat(offeredRead.call("{}")).isEqualTo("moved diff");
        review.set(Optional.empty());
        assertThatThrownBy(() -> offeredRead.call("{}")).hasMessage("The review is no longer available");
        assertThat(reviews.reviewChildContext("review")).isFalse();

        // A reviewer in a borrowed checkout keeps its review tools, and only those.
        review.set(Optional.of(new ReviewBridge(ImmutableList.of(read, finish), "Review privately")));
        AgentPermissionScope borrowed = new AgentPermissionScope(AgentPermissionPolicy.AUTO, SessionAccess.REVIEW_READ_ONLY, true, false).withReadOnlySubagents(true);
        assertThat(reviews.forSession("review", borrowed, NO_APPROVALS).tools()).extracting(Tool::name).containsExactly("review_get_context", "review_finish");
        // Outside a review, a work item's links are for subagents too.
        assertThat(reviews.forSession("task-1", FULL, NO_APPROVALS).tools()).extracting(Tool::subagents).containsExactly(true);
    }

    @Test
    void unboundAndRestrictedSessionsGetNothing()
    {
        assertThat(catalog.forSession("task-2", FULL, NO_APPROVALS)).isEqualTo(new TaskToolCatalog.SessionTools(ImmutableList.of(), ""));
        for (SessionAccess access : ImmutableList.of(SessionAccess.READ_ONLY, SessionAccess.REVIEW_READ_ONLY, SessionAccess.TEXT_ONLY, SessionAccess.TOOLS_ONLY)) {
            assertThat(catalog.forSession("task-1", new AgentPermissionScope(AgentPermissionPolicy.AUTO, access, false, false), NO_APPROVALS))
                    .isEqualTo(new TaskToolCatalog.SessionTools(ImmutableList.of(), ""));
        }
    }
}
