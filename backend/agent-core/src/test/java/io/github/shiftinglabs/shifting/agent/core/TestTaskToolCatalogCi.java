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
import io.github.shiftinglabs.codej.Tool;
import io.github.shiftinglabs.shifting.agent.spi.AgentApprovalHandler;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionScope;
import io.github.shiftinglabs.shifting.agent.spi.BridgeResolver;
import io.github.shiftinglabs.shifting.agent.spi.CiDescriptionProposal;
import io.github.shiftinglabs.shifting.agent.spi.PullRequestCiBridge;
import io.github.shiftinglabs.shifting.agent.spi.SessionAccess;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestTaskToolCatalogCi
{
    private static final AgentApprovalHandler NO_APPROVALS = (request, timeout) -> {
        throw new AssertionError("Nothing here asks for approval");
    };
    private static final AgentPermissionScope ATTENDED = scope(AgentPermissionPolicy.AUTO, SessionAccess.FULL, false);
    private static final AgentPermissionScope CI_REPAIR = scope(AgentPermissionPolicy.CI_AUTOFIX, SessionAccess.FULL, false);

    @Test
    void attendedTasksReadFreshTaskBoundCi()
            throws Exception
    {
        List<Optional<Long>> reads = new ArrayList<>();
        AtomicReference<Optional<PullRequestCiBridge>> current = new AtomicReference<>(Optional.of(bridge(jobId -> {
            reads.add(jobId);
            return jobId.isPresent() ? "failed log" : "No pull request associated yet";
        })));
        TaskToolCatalog catalog = AgentTaskFixtures.toolCatalog().pullRequestChecks(taskId -> taskId.equals("task-1") ? current.get() : Optional.empty()).build();
        TaskToolCatalog.SessionTools offered = catalog.forSession("task-1", ATTENDED, NO_APPROVALS);

        assertThat(offered.tools()).extracting(Tool::name).containsExactly(PullRequestCiBridge.TOOL_NAME, PullRequestCiBridge.RAW_TOOL_NAME);
        assertThat(offered.tools()).allMatch(Tool::subagents);
        assertThat(offered.instructions()).isEqualTo(PullRequestCiBridge.INSTRUCTION);
        Tool ci = offered.tools().getFirst();
        assertThat(ci.call("{}")).isEqualTo("No pull request associated yet");
        assertThat(ci.call("{\"jobId\":7}")).isEqualTo("failed log");
        assertThat(reads).containsExactly(Optional.empty(), Optional.of(7L));
        current.set(Optional.of(bridge(jobId -> "Current head changed")));
        assertThat(ci.call("{}")).isEqualTo("Current head changed");
        current.set(Optional.empty());
        assertThatThrownBy(() -> ci.call("{}")).hasMessage("Unable to read pull-request CI: Pull-request CI is unavailable for this task");
        assertThat(catalog.forSession("task-2", ATTENDED, NO_APPROVALS)).isEqualTo(new TaskToolCatalog.SessionTools(ImmutableList.of(), ""));
    }

    @Test
    void rawLogReadsTakeAReturnedLogIdAndOffset()
            throws Exception
    {
        List<String> reads = new ArrayList<>();
        String logId = "a".repeat(64);
        TaskToolCatalog catalog = AgentTaskFixtures.toolCatalog().pullRequestChecks(taskId -> Optional.of(new PullRequestCiBridge(jobId -> "error excerpt", (id, offset) -> {
            reads.add(id + ":" + offset);
            return "complete raw page";
        }, PullRequestCiBridge.INSTRUCTION, Optional.empty(), Optional.empty()))).build();
        Tool raw = tool(catalog.forSession("ci-task", CI_REPAIR, NO_APPROVALS), PullRequestCiBridge.RAW_TOOL_NAME);

        assertThat(raw.call("{\"logId\":\"" + logId + "\"}")).isEqualTo("complete raw page");
        assertThat(raw.call("{\"logId\":\"" + logId + "\",\"offset\":32768}")).isEqualTo("complete raw page");
        for (String arguments : ImmutableList.of("{}", "{\"logId\":\"../outside\"}", "{\"logId\":\"" + logId + "\",\"offset\":-1}",
                "{\"logId\":\"" + logId + "\",\"offset\":1.5}", "{\"logId\":\"" + logId + "\",\"taskId\":\"other\"}")) {
            assertThatThrownBy(() -> raw.call(arguments)).as(arguments).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(reads).containsExactly(logId + ":0", logId + ":32768");
    }

    @Test
    void rejectsScopeOverridesAndInvalidJobIdsBeforeReading()
    {
        TaskToolCatalog catalog = AgentTaskFixtures.toolCatalog().pullRequestChecks(taskId -> Optional.of(bridge(jobId -> {
            throw new AssertionError("Invalid tool arguments reached the CI reader");
        }))).build();
        Tool ci = tool(catalog.forSession("task-1", ATTENDED, NO_APPROVALS), PullRequestCiBridge.TOOL_NAME);
        for (String arguments : ImmutableList.of(
                "null", "[]", "false", "{\"jobId\":null}", "{\"jobId\":0}", "{\"jobId\":-1}", "{\"jobId\":1.5}",
                "{\"jobId\":\"7\"}", "{\"jobId\":9223372036854775808}", "{\"repo\":\"other/repo\"}",
                "{\"number\":7}", "{\"url\":\"https://github.com/other/repo\"}", "{\"path\":\"/tmp/log\"}", "{\"jobId\":7,\"taskId\":\"other\"}")) {
            assertThatThrownBy(() -> ci.call(arguments)).as(arguments).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void restrictedReviewAndUnattendedSessionsNeverResolveTheCiReader()
    {
        BridgeResolver<PullRequestCiBridge> reader = taskId -> {
            throw new AssertionError("This session must not resolve pull-request CI");
        };
        TaskToolCatalog catalog = AgentTaskFixtures.toolCatalog().pullRequestChecks(reader).build();
        for (AgentPermissionScope scope : ImmutableList.of(scope(AgentPermissionPolicy.CHERRY_PICK, SessionAccess.FULL, false),
                scope(AgentPermissionPolicy.AUTO, SessionAccess.FULL, true), scope(AgentPermissionPolicy.AUTO, SessionAccess.TEXT_ONLY, false),
                scope(AgentPermissionPolicy.AUTO, SessionAccess.READ_ONLY, false), scope(AgentPermissionPolicy.AUTO, SessionAccess.REVIEW_READ_ONLY, false))) {
            assertThat(catalog.forSession("task-1", scope, NO_APPROVALS)).as(scope.toString()).isEqualTo(new TaskToolCatalog.SessionTools(ImmutableList.of(), ""));
        }
    }

    @Test
    void largeCiEvidenceFailsWhole()
    {
        TaskToolCatalog catalog = AgentTaskFixtures.toolCatalog().pullRequestChecks(taskId -> Optional.of(bridge(jobId -> {
            throw new IllegalStateException("known-secret " + "x".repeat(PullRequestCiBridge.MAXIMUM_OUTPUT_LENGTH));
        }))).build();
        Tool ci = tool(catalog.forSession("task-1", ATTENDED, NO_APPROVALS), PullRequestCiBridge.TOOL_NAME);

        assertThatThrownBy(() -> ci.call("{}")).hasMessage("CI evidence exceeded the tool-response limit; no partial log was returned.");
        TaskToolCatalog large = AgentTaskFixtures.toolCatalog().pullRequestChecks(taskId -> Optional.of(bridge(jobId -> "y".repeat(PullRequestCiBridge.MAXIMUM_OUTPUT_LENGTH + 1))))
                .build();
        assertThatThrownBy(() -> tool(large.forSession("task-1", ATTENDED, NO_APPROVALS), PullRequestCiBridge.TOOL_NAME).call("{}"))
                .hasMessage("CI evidence exceeded the tool-response limit; no partial log was returned.");
    }

    @Test
    void onlyCiRepairCanProposeAnExactDescription()
            throws Exception
    {
        List<CiDescriptionProposal> proposals = new ArrayList<>();
        TaskToolCatalog catalog = AgentTaskFixtures.toolCatalog().pullRequestChecks(taskId -> Optional.of(new PullRequestCiBridge(jobId -> "checks", (logId, offset) -> "raw",
                PullRequestCiBridge.INSTRUCTION, Optional.of(proposal -> {
                    proposals.add(proposal);
                    return "Saved";
                }), Optional.empty()))).build();

        assertThat(catalog.forSession("task-1", ATTENDED, NO_APPROVALS).tools()).extracting(Tool::name).doesNotContain(CiDescriptionProposal.TOOL_NAME);
        Tool propose = tool(catalog.forSession("task-1", CI_REPAIR, NO_APPROVALS), CiDescriptionProposal.TOOL_NAME);
        assertThat(propose.description()).contains("descriptionTruncated", "expectedBody", "complete corrected body", "preserve release notes",
                "Never include local execution details", "even if already present", "test-plan section", "no\nshell/API write access", "Do not rerun the old event");
        assertThat(propose.call("{\"jobId\":7,\"expectedBody\":\"Fixes #1.\",\"body\":\"- Fixes #1.\"}")).isEqualTo("Saved");
        assertThatThrownBy(() -> propose.call("{\"jobId\":7,\"expectedBody\":\"Fixes #1.\",\"body\":\"- Fixes #1.\",\"repo\":\"other/repo\"}"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(proposals).containsExactly(new CiDescriptionProposal(7, "Fixes #1.", "- Fixes #1."));
    }

    @Test
    void onlyCiRepairCanRequestABoundedRerun()
            throws Exception
    {
        List<Long> requests = new ArrayList<>();
        TaskToolCatalog catalog = AgentTaskFixtures.toolCatalog().pullRequestChecks(taskId -> Optional.of(new PullRequestCiBridge(jobId -> "checks", (logId, offset) -> "raw",
                PullRequestCiBridge.INSTRUCTION, Optional.empty(), Optional.of((jobId, reason) -> {
                    requests.add(jobId);
                    return "Assessment saved";
                })))).build();

        assertThat(catalog.forSession("task-1", ATTENDED, NO_APPROVALS).tools()).extracting(Tool::name).doesNotContain(PullRequestCiBridge.RERUN_TOOL_NAME);
        Tool rerun = tool(catalog.forSession("task-1", CI_REPAIR, NO_APPROVALS), PullRequestCiBridge.RERUN_TOOL_NAME);
        assertThat(rerun.description()).contains("current failed jobId", "does not establish flakiness", "Repair deterministic failures",
                "without\ndirectly rerunning anything", "After a failed rerun");
        assertThat(rerun.call("{\"jobId\":7,\"reason\":\"Runner lost connection before tests started\"}")).isEqualTo("Assessment saved");
        assertThatThrownBy(() -> rerun.call("{\"jobId\":7,\"reason\":\" \"}")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rerun.call("{\"jobId\":7,\"reason\":\"Network failure\",\"repo\":\"other/repo\"}")).isInstanceOf(IllegalArgumentException.class);
        assertThat(requests).containsExactly(7L);
    }

    @Test
    void ciRepairReadsItsBoundedMemory()
            throws Exception
    {
        List<String> reads = new ArrayList<>();
        TaskToolCatalog catalog = AgentTaskFixtures.toolCatalog().ciMemory((taskId, query) -> {
            reads.add(taskId + ":" + query.orElse("-"));
            return "history";
        }).build();

        assertThat(catalog.forSession("task-1", ATTENDED, NO_APPROVALS)).isEqualTo(new TaskToolCatalog.SessionTools(ImmutableList.of(), ""));
        Tool memory = tool(catalog.forSession("task-1", CI_REPAIR, NO_APPROVALS), "read_ci_memory");
        assertThat(memory.call("{}")).isEqualTo("history");
        assertThat(memory.call("{\"query\":\"  flaky  \"}")).isEqualTo("history");
        assertThat(memory.call("{\"query\":null}")).isEqualTo("history");
        assertThat(memory.call("{\"query\":\"" + "q".repeat(300) + "\"}")).isEqualTo("history");
        for (String invalid : ImmutableList.of("{\"query\":7}", "{\"other\":\"x\"}", "{\"query\":\"x\",\"other\":\"y\"}")) {
            assertThatThrownBy(() -> memory.call(invalid)).as(invalid).isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid read_ci_memory arguments");
        }
        assertThat(reads).containsExactly("task-1:-", "task-1:flaky", "task-1:-", "task-1:" + "q".repeat(200));
    }

    private static Tool tool(TaskToolCatalog.SessionTools offered, String name)
    {
        return offered.tools().stream().filter(tool -> tool.name().equals(name)).findFirst().orElseThrow();
    }

    private static PullRequestCiBridge bridge(Function<Optional<Long>, String> read)
    {
        return new PullRequestCiBridge(read, (logId, offset) -> "raw", PullRequestCiBridge.INSTRUCTION, Optional.empty(), Optional.empty());
    }

    private static AgentPermissionScope scope(AgentPermissionPolicy policy, SessionAccess access, boolean review)
    {
        return new AgentPermissionScope(policy, access, review, false);
    }
}
