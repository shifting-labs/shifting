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
import io.github.shiftinglabs.shifting.agent.spi.ProviderAgentEventSource;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalDecision;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest;
import io.github.shiftinglabs.shifting.agent.spi.PullRequestLookupBridge;
import io.github.shiftinglabs.shifting.agent.spi.SessionAccess;
import io.github.shiftinglabs.shifting.agent.spi.TaskPublicationBridge;
import io.github.shiftinglabs.shifting.agent.spi.TaskPullRequestEditBridge;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest.Decision.ALLOW_ONCE;
import static io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest.Decision.DENY;
import static io.github.shiftinglabs.shifting.agent.spi.PullRequestLookupBridge.Action.COMMIT;
import static io.github.shiftinglabs.shifting.agent.spi.PullRequestLookupBridge.Action.ISSUE;
import static io.github.shiftinglabs.shifting.agent.spi.PullRequestLookupBridge.Action.READ;
import static io.github.shiftinglabs.shifting.agent.spi.PullRequestLookupBridge.Action.SEARCH;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestTaskToolCatalogPullRequests
{
    private static final AgentPermissionScope ATTENDED = new AgentPermissionScope(AgentPermissionPolicy.AUTO, SessionAccess.FULL, false, true);
    private static final String EDIT = "{\"expectedBody\":\"Before\",\"body\":\"After\"}";
    private static final String SHA = "a".repeat(40);

    private final List<PullRequestLookupBridge.Query> queries = new CopyOnWriteArrayList<>();
    private final List<TaskPullRequestEditBridge.Edit> edits = new CopyOnWriteArrayList<>();
    private final AtomicInteger writes = new AtomicInteger();
    private final AtomicReference<Optional<PullRequestLookupBridge>> lookup = new AtomicReference<>(Optional.of(new PullRequestLookupBridge(query -> {
        queries.add(query);
        return "Read current PR";
    })));
    private final List<String> changes = new CopyOnWriteArrayList<>();
    private final AtomicReference<Optional<String>> descriptionAuthorization = new AtomicReference<>(Optional.empty());
    private final AtomicReference<Optional<TaskPullRequestEditBridge>> edit = new AtomicReference<>(Optional.of(new TaskPullRequestEditBridge(request -> {
        edits.add(request);
        return new TaskPublicationBridge.Prepared("Update owner/repo#7\n" + request.body(), () -> {
            writes.incrementAndGet();
            return "Updated PR #7 description";
        }, descriptionAuthorization.get());
    }, (title, words) -> change("title " + title, words), (labels, words) -> change("labels " + labels, words), (draft, words) -> change("draft " + draft, words),
            (reviewers, words) -> change("reviewers " + reviewers, words), (body, words) -> change("comment " + body, words))));
    private final TaskToolCatalog catalog = AgentTaskFixtures.toolCatalog()
            .pullRequestLookups(taskId -> lookup.get())
            .pullRequestEdits(taskId -> edit.get())
            .build();

    @Test
    void allDevelopmentPoliciesGetReadOnlyLookupsAndOnlyAttendedTasksGetEdits()
    {
        for (AgentPermissionPolicy policy : AgentPermissionPolicy.values()) {
            TaskToolCatalog.SessionTools offered = catalog.forSession("task", new AgentPermissionScope(policy, SessionAccess.FULL, false, true), failing());
            Map<String, Tool> tools = offered.tools().stream().collect(toImmutableMap(Tool::name, tool -> tool));
            assertThat(tools.get(PullRequestLookupBridge.TOOL_NAME).subagents()).isTrue();
            assertThat(offered.instructions()).contains(PullRequestLookupBridge.INSTRUCTION);
            if (policy == AgentPermissionPolicy.AUTO) {
                assertThat(tools.get(TaskPullRequestEditBridge.TOOL_NAME).subagents()).isFalse();
                assertThat(offered.instructions()).contains(TaskPullRequestEditBridge.INSTRUCTION);
            }
            else {
                assertThat(tools).doesNotContainKey(TaskPullRequestEditBridge.TOOL_NAME);
            }
        }
    }

    @Test
    void reviewsAndRestrictedSessionsCannotResolveEitherCapability()
    {
        TaskToolCatalog unavailable = AgentTaskFixtures.toolCatalog()
                .pullRequestLookups(taskId -> {
                    throw new AssertionError("This session cannot look up PRs");
                })
                .pullRequestEdits(taskId -> {
                    throw new AssertionError("This session cannot edit PRs");
                }).build();
        for (SessionAccess access : SessionAccess.values()) {
            if (access.restricted()) {
                assertThat(unavailable.forSession("task", new AgentPermissionScope(AgentPermissionPolicy.AUTO, access, false), failing()))
                        .isEqualTo(new TaskToolCatalog.SessionTools(ImmutableList.of(), ""));
            }
        }
        assertThat(unavailable.forSession("task", new AgentPermissionScope(AgentPermissionPolicy.AUTO, SessionAccess.FULL, true), failing()))
                .isEqualTo(new TaskToolCatalog.SessionTools(ImmutableList.of(), ""));
    }

    @Test
    void parsesReadSearchAndCommitLookups()
            throws Exception
    {
        Tool tool = tools(failing()).get(PullRequestLookupBridge.TOOL_NAME);
        assertThat(tool.call("{\"action\":\"READ\",\"number\":7,\"offset\":12000}")).isEqualTo("Read current PR");
        tool.call("{\"action\":\"SEARCH\",\"repository\":\"group/project/repo\",\"text\":\"Fix ordering\",\"merged\":true,\"page\":2}");
        tool.call("{\"action\":\"COMMIT\",\"sha\":\"" + SHA + "\"}");
        tool.call("{\"action\":\"ISSUE\",\"repository\":\"upstream/project\",\"number\":3}");
        assertThat(queries).containsExactly(
                new PullRequestLookupBridge.Query(READ, Optional.empty(), Optional.of(7), Optional.empty(), Optional.empty(), false, 1, 12000),
                new PullRequestLookupBridge.Query(SEARCH, Optional.of("group/project/repo"), Optional.empty(), Optional.of("Fix ordering"), Optional.empty(), true, 2, 0),
                new PullRequestLookupBridge.Query(COMMIT, Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(SHA), false, 1, 0),
                new PullRequestLookupBridge.Query(ISSUE, Optional.of("upstream/project"), Optional.of(3), Optional.empty(), Optional.empty(), false, 1, 0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "[]", "{\"action\":\"OTHER\"}", "{\"action\":\"READ\"}", "{\"action\":\"READ\",\"number\":0}",
            "{\"action\":\"READ\",\"number\":7,\"merged\":false}", "{\"action\":\"READ\",\"number\":7,\"offset\":-1}",
            "{\"action\":\"READ\",\"number\":7.1}", "{\"action\":\"READ\",\"number\":7,\"offset\":2147483648}",
            "{\"action\":\"COMMIT\",\"sha\":\"abc\"}", "{\"action\":\"ISSUE\"}", "{\"action\":\"ISSUE\",\"number\":3,\"text\":\"demo\"}",
            "{\"action\":\"ISSUE\",\"repository\":\"https://github.com/owner/repo/issues/3\",\"number\":3}", "{\"action\":\"SEARCH\",\"merged\":\"true\"}",
            "{\"action\":\"SEARCH\",\"text\":false}", "{\"action\":\"SEARCH\",\"page\":0}",
            "{\"action\":\"SEARCH\",\"repository\":\"https://example.com/owner/repo\"}",
            "{\"action\":\"SEARCH\",\"repository\":\"../repo\"}", "{\"action\":\"SEARCH\",\"repository\":\"owner/../repo\"}",
            "{\"action\":\"SEARCH\",\"accountId\":\"another\"}"})
    void invalidLookupsReadNothing(String arguments)
    {
        assertThatThrownBy(() -> tools(failing()).get(PullRequestLookupBridge.TOOL_NAME).call(arguments)).isInstanceOf(IllegalArgumentException.class);
        assertThat(queries).isEmpty();
    }

    @Test
    void eachCallResolvesItsCurrentBridgeAndOversizedResultsAreNotCut()
            throws Exception
    {
        Map<String, Tool> tools = tools(failing());
        lookup.set(Optional.of(new PullRequestLookupBridge(query -> "x".repeat(PullRequestLookupBridge.MAXIMUM_OUTPUT_LENGTH + 1))));
        assertThatThrownBy(() -> tools.get(PullRequestLookupBridge.TOOL_NAME).call("{\"action\":\"SEARCH\"}"))
                .hasMessageContaining("no partial result was returned");
        lookup.set(Optional.empty());
        assertThatThrownBy(() -> tools.get(PullRequestLookupBridge.TOOL_NAME).call("{\"action\":\"SEARCH\"}"))
                .hasMessageContaining("PR lookup is no longer available");
        edit.set(Optional.empty());
        assertThatThrownBy(() -> tools.get(TaskPullRequestEditBridge.TOOL_NAME).call(EDIT)).hasMessageContaining("editing is no longer available");
        assertThat(edits).isEmpty();
        assertThat(writes).hasValue(0);
    }

    @Test
    void waitsForOneTimeApprovalShowingTheFullReplacement()
            throws Exception
    {
        CompletableFuture<ProviderApprovalRequest> asked = new CompletableFuture<>();
        CompletableFuture<ProviderApprovalDecision> decision = new CompletableFuture<>();
        Tool tool = tools((request, timeout) -> {
            asked.complete(request);
            return decision;
        }).get(TaskPullRequestEditBridge.TOOL_NAME);
        String body = "x".repeat(60_000);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<String> called = executor.submit(() -> tool.call("{\"expectedBody\":\"Before\",\"body\":\"" + body + "\"}"));
            ProviderApprovalRequest request = asked.get(10, TimeUnit.SECONDS);
            assertThat(request.title()).isEqualTo("Update task PR description");
            assertThat(request.detail()).isEqualTo("Update owner/repo#7\n" + body);
            assertThat(request.requestedPermissions()).containsExactly(TaskPullRequestEditBridge.TOOL_NAME);
            assertThat(request.availableDecisions()).containsExactly(ALLOW_ONCE, DENY);
            assertThat(request.source()).isEqualTo(ProviderAgentEventSource.root());
            assertThat(writes).hasValue(0);
            assertThat(called.isDone()).isFalse();
            decision.complete(ProviderApprovalDecision.allow());
            assertThat(called.get(10, TimeUnit.SECONDS)).isEqualTo("Updated PR #7 description");
            assertThat(writes).hasValue(1);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void denialOrExpiryLeavesTheDescriptionUntouched(boolean expired)
            throws Exception
    {
        Tool tool = tools((request, timeout) -> CompletableFuture.completedFuture(expired ? ProviderApprovalDecision.expired() : ProviderApprovalDecision.deny()))
                .get(TaskPullRequestEditBridge.TOOL_NAME);
        assertThat(tool.call(EDIT)).startsWith(expired ? "Approval expired." : "Not approved.")
                .contains("description was not changed").endsWith("Do not retry without a new user request.");
        assertThat(writes).hasValue(0);
    }

    @Test
    void anEditTheApplicationAuthorizedNeedsNoApproval()
            throws Exception
    {
        descriptionAuthorization.set(Optional.of("it is your own open pull request"));
        assertThat(tools(failing()).get(TaskPullRequestEditBridge.TOOL_NAME).call("{\"expectedBody\":\"Before\",\"body\":\"\"}"))
                .isEqualTo("Updated PR #7 description");
        assertThat(edits).containsExactly(new TaskPullRequestEditBridge.Edit("Before", ""));
        assertThat(writes).hasValue(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "[]", "{\"expectedBody\":\"Before\"}", "{\"expectedBody\":false,\"body\":\"After\"}",
            "{\"expectedBody\":\"Before\",\"body\":\"After\",\"words\":false}",
            "{\"expectedBody\":\"Before\",\"body\":\"After\",\"words\":\" \"}",
            "{\"expectedBody\":\"Before\",\"body\":\"After\",\"number\":8}"})
    void invalidEditsPrepareNothing(String arguments)
    {
        assertThatThrownBy(() -> tools(failing()).get(TaskPullRequestEditBridge.TOOL_NAME).call(arguments)).isInstanceOf(IllegalArgumentException.class);
        assertThat(edits).isEmpty();
    }

    @Test
    void overlongBodiesAndWordsPrepareNothing()
    {
        Tool tool = tools(failing()).get(TaskPullRequestEditBridge.TOOL_NAME);
        for (String field : ImmutableList.of("body", "expectedBody", "words")) {
            String arguments = switch (field) {
                case "body" -> "{\"expectedBody\":\"Before\",\"body\":\"" + "x".repeat(60_001) + "\"}";
                case "expectedBody" -> "{\"expectedBody\":\"" + "x".repeat(60_001) + "\",\"body\":\"After\"}";
                default -> "{\"expectedBody\":\"Before\",\"body\":\"After\",\"words\":\"" + "x".repeat(2001) + "\"}";
            };
            assertThatThrownBy(() -> tool.call(arguments)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(edits).isEmpty();
    }

    @Test
    void offersEachPullRequestChangeToTheRootAgentOnly()
    {
        Map<String, Tool> tools = tools(failing());
        for (String name : ImmutableList.of(TaskPullRequestEditBridge.TITLE_TOOL_NAME, TaskPullRequestEditBridge.LABELS_TOOL_NAME, TaskPullRequestEditBridge.READY_TOOL_NAME,
                TaskPullRequestEditBridge.DRAFT_TOOL_NAME, TaskPullRequestEditBridge.REVIEWERS_TOOL_NAME, TaskPullRequestEditBridge.COMMENT_TOOL_NAME)) {
            assertThat(tools.get(name).subagents()).as(name).isFalse();
        }
        assertThat(catalog.forSession("task", new AgentPermissionScope(AgentPermissionPolicy.CI_AUTOFIX, SessionAccess.FULL, false, true), failing()).tools())
                .extracting(Tool::name).doesNotContain(TaskPullRequestEditBridge.TITLE_TOOL_NAME, TaskPullRequestEditBridge.COMMENT_TOOL_NAME);
    }

    @Test
    void passesEachChangeAndTheUsersWordsToTheBridge()
            throws Exception
    {
        Map<String, Tool> tools = tools(failing());
        assertThat(tools.get(TaskPullRequestEditBridge.TITLE_TOOL_NAME).call("{\"title\":\"Remove redundant executeExclusively\",\"words\":\"change the title\"}"))
                .isEqualTo("did title Remove redundant executeExclusively");
        assertThat(tools.get(TaskPullRequestEditBridge.LABELS_TOOL_NAME).call("{\"labels\":[\" bug \",\"backport\"],\"words\":\"label it\"}"))
                .isEqualTo("did labels [bug, backport]");
        assertThat(tools.get(TaskPullRequestEditBridge.LABELS_TOOL_NAME).call("{\"labels\":[],\"words\":\"clear the labels\"}")).isEqualTo("did labels []");
        assertThat(tools.get(TaskPullRequestEditBridge.READY_TOOL_NAME).call("{\"words\":\"mark it ready\"}")).isEqualTo("did draft false");
        assertThat(tools.get(TaskPullRequestEditBridge.DRAFT_TOOL_NAME).call("{\"words\":\"make it a draft\"}")).isEqualTo("did draft true");
        assertThat(tools.get(TaskPullRequestEditBridge.REVIEWERS_TOOL_NAME).call("{\"reviewers\":[\" alice \",\"org/team\"],\"words\":\"ask alice and org/team to review\"}"))
                .isEqualTo("did reviewers [alice, org/team]");
        assertThat(tools.get(TaskPullRequestEditBridge.COMMENT_TOOL_NAME).call("{\"body\":\"Rebased\",\"words\":\"comment that it's rebased\"}"))
                .isEqualTo("did comment Rebased");
        assertThat(changes).hasSize(7);
    }

    @Test
    void anUnaskedChangeWaitsForItsCard()
            throws Exception
    {
        AtomicReference<ProviderApprovalRequest> asked = new AtomicReference<>();
        Tool tool = tools((request, timeout) -> {
            asked.set(request);
            return CompletableFuture.completedFuture(ProviderApprovalDecision.deny());
        }).get(TaskPullRequestEditBridge.TITLE_TOOL_NAME);
        assertThat(tool.call("{\"title\":\"New\"}")).isEqualTo("Not approved. The title was not changed. Do not retry without a new user request.");
        assertThat(asked.get().title()).isEqualTo("Rename task PR");
        assertThat(asked.get().detail()).isEqualTo("preview title New");
        assertThat(asked.get().requestedPermissions()).containsExactly(TaskPullRequestEditBridge.TITLE_TOOL_NAME);
        assertThat(changes).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"title\":\" \"}", "{\"title\":7}", "{\"title\":\"New\",\"number\":8}",
            "{\"reviewers\":[]}", "{\"reviewers\":[\"\"]}", "{\"reviewers\":\"alice\"}", "{\"body\":\"\"}", "{\"draft\":true}",
            "{\"labels\":\"bug\"}", "{\"labels\":[\" \"]}", "{\"labels\":[\"bug\"],\"title\":\"New\"}"})
    void invalidChangesPrepareNothing(String arguments)
    {
        Map<String, Tool> tools = tools(failing());
        String name = arguments.contains("labels") ? TaskPullRequestEditBridge.LABELS_TOOL_NAME
                : arguments.contains("reviewers") ? TaskPullRequestEditBridge.REVIEWERS_TOOL_NAME : arguments.contains("body") ? TaskPullRequestEditBridge.COMMENT_TOOL_NAME
                : arguments.contains("draft") ? TaskPullRequestEditBridge.READY_TOOL_NAME : TaskPullRequestEditBridge.TITLE_TOOL_NAME;
        assertThatThrownBy(() -> tools.get(name).call(arguments)).isInstanceOf(IllegalArgumentException.class);
        assertThat(changes).isEmpty();
    }

    private TaskPublicationBridge.Prepared change(String change, Optional<String> words)
    {
        return new TaskPublicationBridge.Prepared("preview " + change, () -> {
            changes.add(change);
            return "did " + change;
        }, words);
    }

    private Map<String, Tool> tools(AgentApprovalHandler approvals)
    {
        return catalog.forSession("task", ATTENDED, approvals).tools().stream().collect(toImmutableMap(Tool::name, tool -> tool));
    }

    private static AgentApprovalHandler failing()
    {
        return (request, timeout) -> {
            throw new AssertionError("No approval should be requested");
        };
    }
}
