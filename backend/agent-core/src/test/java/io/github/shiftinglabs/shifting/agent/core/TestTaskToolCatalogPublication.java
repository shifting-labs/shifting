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
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalDecision;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest;
import io.github.shiftinglabs.shifting.agent.spi.ReviewBridge;
import io.github.shiftinglabs.shifting.agent.spi.SessionAccess;
import io.github.shiftinglabs.shifting.agent.spi.TaskPublicationBridge;
import io.github.shiftinglabs.shifting.agent.spi.TaskPublicationBridge.IssueRequest;
import io.github.shiftinglabs.shifting.agent.spi.TaskPublicationBridge.PullRequestRequest;
import io.github.shiftinglabs.shifting.agent.spi.TaskPublicationBridge.ThreadAnswer;
import io.github.shiftinglabs.shifting.agent.spi.TaskPullRequestReplacementBridge;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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

import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest.Decision.ALLOW_ONCE;
import static io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest.Decision.DENY;
import static io.github.shiftinglabs.shifting.agent.spi.TaskPublicationBridge.CLOSE_TOOL_NAME;
import static io.github.shiftinglabs.shifting.agent.spi.TaskPublicationBridge.ISSUE_TOOL_NAME;
import static io.github.shiftinglabs.shifting.agent.spi.TaskPublicationBridge.PULL_REQUEST_TOOL_NAME;
import static io.github.shiftinglabs.shifting.agent.spi.TaskPublicationBridge.PUSH_TOOL_NAME;
import static io.github.shiftinglabs.shifting.agent.spi.TaskPublicationBridge.THREADS_TOOL_NAME;
import static io.github.shiftinglabs.shifting.agent.spi.TaskPullRequestReplacementBridge.TOOL_NAME;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestTaskToolCatalogPublication
{
    private static final AgentPermissionScope ATTENDED = new AgentPermissionScope(AgentPermissionPolicy.AUTO, SessionAccess.FULL, false, false);

    private final AtomicInteger prepared = new AtomicInteger();
    private final AtomicInteger writes = new AtomicInteger();
    private final List<Optional<String>> quoted = new CopyOnWriteArrayList<>();
    private final List<List<ThreadAnswer>> answered = new CopyOnWriteArrayList<>();
    private final List<IssueRequest> requested = new CopyOnWriteArrayList<>();
    private final List<PullRequestRequest> opened = new CopyOnWriteArrayList<>();
    private final TaskPullRequestReplacementBridge replacement = new TaskPullRequestReplacementBridge((branch, said) -> {
        prepared.incrementAndGet();
        quoted.add(said);
        return new TaskPublicationBridge.Prepared("Replace PR #7 at revision abc with branch " + branch, () -> {
            writes.incrementAndGet();
            return "Replaced PR #7 with PR #8";
        }, said.filter("replace it as fix-value"::equals));
    });
    // The fake authorizes only words that name the action, as the app's words check does.
    private final TaskPublicationBridge publication = new TaskPublicationBridge(
            said -> prepared("Push abc to owner/repo:fix-value", "Pushed abc", said, "push it"),
            said -> prepared("Close owner/repo#7", "Closed PR #7", said, "close it"),
            () -> "PR #7 has 1 open review thread.",
            (answers, said) -> {
                answered.add(answers);
                return prepared("Reply on thread 11", "Replied on thread 11.", said, "reply and resolve them");
            },
            (issue, said) -> {
                requested.add(issue);
                return prepared("Create an issue in owner/repo", "Created owner/repo#9.", said, "create an issue");
            },
            (request, said) -> {
                opened.add(request);
                return prepared("Open a draft pull request from owner/repo:fix-value", "Created draft pull request owner/repo#8.", said, "open a PR");
            });
    private final TaskToolCatalog catalog = AgentTaskFixtures.toolCatalog()
            .reviews(taskId -> taskId.equals("review") ? Optional.of(new ReviewBridge(ImmutableList.of(), "Review privately")) : Optional.empty())
            .pullRequestReplacements(taskId -> Optional.of(replacement))
            .taskPublications(taskId -> Optional.of(publication))
            .build();

    @Test
    void anAttendedTaskGetsTheRootOnlyWritesAndTheirInstructions()
    {
        TaskToolCatalog.SessionTools offered = catalog.forSession("task", ATTENDED, denying());

        assertThat(offered.tools()).extracting(Tool::name).containsExactly(TOOL_NAME, PUSH_TOOL_NAME, CLOSE_TOOL_NAME, THREADS_TOOL_NAME, ISSUE_TOOL_NAME, PULL_REQUEST_TOOL_NAME);
        // Each write stays with the root agent; a child reports to the root instead.
        assertThat(offered.tools()).noneMatch(Tool::subagents);
        assertThat(offered.instructions()).isEqualTo(TaskPullRequestReplacementBridge.INSTRUCTION + "\n\n" + TaskPublicationBridge.INSTRUCTION)
                .contains("in-app Allow once / Deny", "never ask the user to run a command by hand");
        assertThat(prepared).hasValue(0);
    }

    @Test
    void theUsersOwnWordsActWithoutACard()
            throws Exception
    {
        Map<String, Tool> tools = tools((request, timeout) -> {
            throw new AssertionError("The user's own words must not ask again");
        });

        assertThat(tools.get(TOOL_NAME).call("{\"branch\":\"fix-value\",\"words\":\"replace it as fix-value\"}")).isEqualTo("Replaced PR #7 with PR #8");
        assertThat(tools.get(PUSH_TOOL_NAME).call("{\"words\":\"push it\"}")).isEqualTo("Pushed abc");
        assertThat(tools.get(CLOSE_TOOL_NAME).call("{\"words\":\"close it\"}")).isEqualTo("Closed PR #7");
        assertThat(tools.get(THREADS_TOOL_NAME).call("{\"threads\":[{\"commentId\":11,\"body\":\"Fixed in abc\",\"resolve\":true},{\"commentId\":12,\"resolve\":true}],"
                + "\"words\":\"reply and resolve them\"}")).isEqualTo("Replied on thread 11.");
        assertThat(tools.get(ISSUE_TOOL_NAME).call("{\"title\":\"Lost null\",\"body\":\"Steps\",\"words\":\"create an issue\"}")).isEqualTo("Created owner/repo#9.");
        assertThat(tools.get(PULL_REQUEST_TOOL_NAME).call("{\"title\":\"Fix value\",\"body\":\"\",\"words\":\"open a PR\"}"))
                .isEqualTo("Created draft pull request owner/repo#8.");
        assertThat(quoted).containsExactly(Optional.of("replace it as fix-value"), Optional.of("push it"), Optional.of("close it"), Optional.of("reply and resolve them"),
                Optional.of("create an issue"), Optional.of("open a PR"));
        assertThat(opened).containsExactly(new PullRequestRequest("Fix value", ""));
        assertThat(answered).containsExactly(ImmutableList.of(new ThreadAnswer(11, Optional.of("Fixed in abc"), true), new ThreadAnswer(12, Optional.empty(), true)));
        assertThat(writes).hasValue(6);
    }

    @ParameterizedTest
    @CsvSource({"replace_task_pull_request,Replace task pull request,Replace PR #7 at revision abc with branch fix-value,Replaced PR #7 with PR #8",
            "push_task_branch,Push task branch,Push abc to owner/repo:fix-value,Pushed abc",
            "create_task_pull_request,Create task pull request,Open a draft pull request from owner/repo:fix-value,Created draft pull request owner/repo#8."})
    void otherwiseWaitsForOneTimeApprovalBeforeWriting(String name, String title, String detail, String result)
            throws Exception
    {
        CompletableFuture<ProviderApprovalRequest> asked = new CompletableFuture<>();
        CompletableFuture<ProviderApprovalDecision> decision = new CompletableFuture<>();
        Tool tool = tools((request, timeout) -> {
            asked.complete(request);
            return decision;
        }).get(name);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            String arguments = name.equals(TOOL_NAME) ? "{\"branch\":\"fix-value\",\"words\":\"looks good\"}"
                    : name.equals(PULL_REQUEST_TOOL_NAME) ? "{\"title\":\"Fix value\",\"body\":\"Why\",\"words\":\"looks good\"}" : "{\"words\":\"looks good\"}";
            Future<String> called = executor.submit(() -> tool.call(arguments));
            ProviderApprovalRequest request = asked.get(10, TimeUnit.SECONDS);
            assertThat(request.title()).isEqualTo(title);
            assertThat(request.detail()).isEqualTo(detail);
            assertThat(request.requestedPermissions()).containsExactly(name);
            assertThat(request.availableDecisions()).containsExactly(ALLOW_ONCE, DENY);
            assertThat(request.taskScope()).isEmpty();
            assertThat(request.sandboxed()).isFalse();
            assertThat(writes).hasValue(0);
            assertThat(called.isDone()).isFalse();
            decision.complete(ProviderApprovalDecision.allow());
            assertThat(called.get(10, TimeUnit.SECONDS)).isEqualTo(result);
            assertThat(writes).hasValue(1);
        }
    }

    @ParameterizedTest
    @CsvSource({"push_task_branch,false,Not approved. Nothing was pushed", "push_task_branch,true,Approval expired. Nothing was pushed",
            "create_issue,false,Not approved. No issue was created", "create_issue,true,Approval expired. No issue was created",
            "create_task_pull_request,false,Not approved. No pull request was created", "create_task_pull_request,true,Approval expired. No pull request was created",
            "close_task_pull_request,false,Not approved. Nothing was closed", "close_task_pull_request,true,Approval expired. Nothing was closed",
            "replace_task_pull_request,false,Replacement was not approved. No replacement was performed",
            "replace_task_pull_request,true,Replacement approval expired. No replacement was performed"})
    void refusalOrExpiryDoesNothing(String name, boolean expired, String answer)
            throws Exception
    {
        Tool tool = tools((request, timeout) -> CompletableFuture.completedFuture(expired ? ProviderApprovalDecision.expired() : ProviderApprovalDecision.deny())).get(name);

        String arguments = name.equals(TOOL_NAME) ? "{\"branch\":\"fix-value\"}" : name.equals(ISSUE_TOOL_NAME) ? "{\"workItemId\":\"item\"}"
                : name.equals(PULL_REQUEST_TOOL_NAME) ? "{\"title\":\"Fix value\",\"body\":\"Why\"}" : "{}";
        assertThat(tool.call(arguments)).startsWith(answer).endsWith("Do not retry without a new user request.");
        assertThat(writes).hasValue(0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"[]", "{\"words\":\" \"}", "{\"words\":false}", "{\"words\":\"push it\",\"force\":true}", "{\"branch\":\"main\"}"})
    void invalidPublicationInputPreparesNothing(String arguments)
    {
        Map<String, Tool> tools = tools(failing());

        for (String name : ImmutableList.of(PUSH_TOOL_NAME, CLOSE_TOOL_NAME)) {
            assertThatThrownBy(() -> tools.get(name).call(arguments)).as(arguments)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage(name + " takes only the user's words, at most 2000 characters");
        }
        assertThat(quoted).isEmpty();
    }

    @Test
    void listingThreadsNeedsNoApprovalAndPreparesNothing()
            throws Exception
    {
        assertThat(tools(failing()).get(THREADS_TOOL_NAME).call("{}")).isEqualTo("PR #7 has 1 open review thread.");
        assertThat(prepared).hasValue(0);
    }

    @Test
    void threadRepliesTheUserDidNotAskForWaitForApproval()
            throws Exception
    {
        String called = tools(denying()).get(THREADS_TOOL_NAME).call("{\"threads\":[{\"commentId\":11,\"body\":\"Fixed\"}],\"words\":\"looks good\"}");

        assertThat(called).isEqualTo("Not approved. Nothing was posted. Do not retry without a new user request.");
        assertThat(writes).hasValue(0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"[]", "{\"threads\":[]}", "{\"threads\":{}}", "{\"threads\":[{\"commentId\":11}]}", "{\"threads\":[{\"commentId\":0,\"resolve\":true}]}",
            "{\"threads\":[{\"commentId\":\"11\",\"resolve\":true}]}", "{\"threads\":[{\"commentId\":11,\"body\":\" \"}]}",
            "{\"threads\":[{\"commentId\":11,\"resolve\":\"yes\"}]}", "{\"threads\":[{\"commentId\":11,\"resolve\":true,\"force\":true}]}",
            "{\"threads\":[{\"commentId\":11,\"resolve\":true}],\"words\":\" \"}", "{\"pr\":7}"})
    void invalidThreadInputPreparesNothing(String arguments)
    {
        assertThatThrownBy(() -> tools(failing()).get(THREADS_TOOL_NAME).call(arguments)).as(arguments).isInstanceOf(IllegalArgumentException.class);
        assertThat(prepared).hasValue(0);
    }

    @Test
    void anIssueTakesItsOwnTextInEitherRepositoryOrASavedWorkItem()
            throws Exception
    {
        Tool tool = tools((request, timeout) -> CompletableFuture.completedFuture(ProviderApprovalDecision.allow())).get(ISSUE_TOOL_NAME);

        for (String arguments : ImmutableList.of("{\"title\":\"Lost null\",\"body\":\"Steps\"}",
                "{\"title\":\"Lost null\",\"body\":\"Steps\",\"repository\":\"group/sub/project\"}", "{\"workItemId\":\"item\"}")) {
            assertThat(tool.call(arguments)).isEqualTo("Created owner/repo#9.");
        }
        assertThat(requested).containsExactly(
                new IssueRequest(Optional.empty(), Optional.empty(), Optional.of("Lost null"), Optional.of("Steps")),
                new IssueRequest(Optional.empty(), Optional.of("group/sub/project"), Optional.of("Lost null"), Optional.of("Steps")),
                new IssueRequest(Optional.of("item"), Optional.empty(), Optional.empty(), Optional.empty()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "[]", "{\"title\":\"Lost null\"}", "{\"body\":\"Steps\"}", "{\"title\":\" \",\"body\":\"Steps\"}", "{\"title\":\"Lost null\",\"body\":7}",
            "{\"title\":\"Lost null\",\"body\":\"Steps\",\"repository\":\"../project\"}", "{\"title\":\"Lost null\",\"body\":\"Steps\",\"labels\":[\"bug\"]}",
            "{\"workItemId\":\"item\",\"repository\":\"owner/repo\"}", "{\"workItemId\":\"item\",\"title\":\"Lost null\",\"body\":\"Steps\"}",
            "{\"workItemId\":\"item\",\"words\":\" \"}"})
    void invalidIssueInputPreparesNothing(String arguments)
    {
        assertThatThrownBy(() -> tools(failing()).get(ISSUE_TOOL_NAME).call(arguments)).as(arguments).isInstanceOf(IllegalArgumentException.class);
        assertThat(prepared).hasValue(0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "[]", "{\"title\":\"Fix value\"}", "{\"body\":\"Why\"}", "{\"title\":\" \",\"body\":\"Why\"}", "{\"title\":\"Fix value\",\"body\":7}",
            "{\"title\":\"Fix value\",\"body\":\"Why\",\"draft\":false}", "{\"title\":\"Fix value\",\"body\":\"Why\",\"words\":\" \"}"})
    void invalidPullRequestInputPreparesNothing(String arguments)
    {
        assertThatThrownBy(() -> tools(failing()).get(PULL_REQUEST_TOOL_NAME).call(arguments)).as(arguments).isInstanceOf(IllegalArgumentException.class);
        assertThat(prepared).hasValue(0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "[]", "{\"branch\":false}", "{\"branch\":\" \"}", "{\"branch\":\"fix-value\",\"authorized\":true}",
            "{\"branch\":\"fix-value\",\"words\":\" \"}", "{\"branch\":\"fix-value\",\"words\":7}", "{\"words\":\"replace it\"}"})
    void invalidReplacementInputPreparesNothing(String arguments)
    {
        assertThatThrownBy(() -> tools(failing()).get(TOOL_NAME).call(arguments)).as(arguments)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("replace_task_pull_request requires a non-empty branch");
        assertThat(prepared).hasValue(0);
    }

    @Test
    void aFailedWriteNamesWhereItStopped()
    {
        TaskToolCatalog broken = AgentTaskFixtures.toolCatalog()
                .pullRequestReplacements(taskId -> Optional.of(new TaskPullRequestReplacementBridge((branch, said) -> {
                    throw new IllegalStateException("The task pull request changed");
                })))
                .taskPublications(taskId -> Optional.of(new TaskPublicationBridge(said -> {
                    throw new IllegalStateException();
                }, said -> new TaskPublicationBridge.Prepared("x".repeat(16 * 1024 + 1), () -> "closed", Optional.empty()), () -> {
                    throw new IllegalStateException("The task's pull request is not open");
                }, (answers, said) -> {
                    throw new IllegalStateException();
                }, (issue, said) -> {
                    throw new IllegalStateException("Issue outcome unknown: Timed out");
                }, (request, said) -> {
                    throw new IllegalStateException("A pull request now tracks this branch; nothing was created");
                })))
                .build();
        Map<String, Tool> tools = broken.forSession("task", ATTENDED, failing()).tools().stream().collect(toImmutableMap(Tool::name, tool -> tool));

        assertThatThrownBy(() -> tools.get(TOOL_NAME).call("{\"branch\":\"fix-value\"}")).hasMessage("Pull request replacement stopped: The task pull request changed");
        assertThatThrownBy(() -> tools.get(PUSH_TOOL_NAME).call("{}")).hasMessage("Push stopped: IllegalStateException");
        assertThatThrownBy(() -> tools.get(CLOSE_TOOL_NAME).call("{}")).hasMessage("Close stopped: The preview is too long to approve");
        assertThatThrownBy(() -> tools.get(THREADS_TOOL_NAME).call("{}")).hasMessage("Review threads stopped: The task's pull request is not open");
        assertThatThrownBy(() -> tools.get(ISSUE_TOOL_NAME).call("{\"workItemId\":\"item\"}")).hasMessage("Creating the issue stopped: Issue outcome unknown: Timed out");
        assertThatThrownBy(() -> tools.get(PULL_REQUEST_TOOL_NAME).call("{\"title\":\"Fix value\",\"body\":\"Why\"}"))
                .hasMessage("Creating the pull request stopped: A pull request now tracks this branch; nothing was created");
    }

    @Test
    void restrictedReviewAndUnattendedSessionsDoNotReceiveThem()
    {
        TaskToolCatalog unresolvable = AgentTaskFixtures.toolCatalog()
                .pullRequestReplacements(taskId -> {
                    throw new AssertionError("Only an attended task resolves its replacement");
                })
                .taskPublications(taskId -> {
                    throw new AssertionError("Only an attended task resolves push or close");
                })
                .build();
        for (SessionAccess access : SessionAccess.values()) {
            if (access != SessionAccess.FULL) {
                assertThat(unresolvable.forSession("task", new AgentPermissionScope(AgentPermissionPolicy.AUTO, access, false, false), failing()))
                        .isEqualTo(new TaskToolCatalog.SessionTools(ImmutableList.of(), ""));
            }
        }
        for (AgentPermissionPolicy policy : ImmutableList.of(AgentPermissionPolicy.CI_AUTOFIX, AgentPermissionPolicy.CHERRY_PICK)) {
            assertThat(unresolvable.forSession("task", new AgentPermissionScope(policy, SessionAccess.FULL, false, false), failing()).tools())
                    .extracting(Tool::name).doesNotContain(TOOL_NAME, PUSH_TOOL_NAME, CLOSE_TOOL_NAME, THREADS_TOOL_NAME, ISSUE_TOOL_NAME, PULL_REQUEST_TOOL_NAME);
        }
        assertThat(unresolvable.forSession("review", new AgentPermissionScope(AgentPermissionPolicy.AUTO, SessionAccess.FULL, true, false), failing()))
                .isEqualTo(new TaskToolCatalog.SessionTools(ImmutableList.of(), ""));
    }

    private TaskPublicationBridge.Prepared prepared(String description, String result, Optional<String> said, String authorizing)
    {
        prepared.incrementAndGet();
        quoted.add(said);
        return new TaskPublicationBridge.Prepared(description, () -> {
            writes.incrementAndGet();
            return result;
        }, said.filter(authorizing::equals));
    }

    private Map<String, Tool> tools(AgentApprovalHandler approvals)
    {
        return catalog.forSession("task", ATTENDED, approvals).tools().stream().collect(toImmutableMap(Tool::name, tool -> tool));
    }

    private static AgentApprovalHandler denying()
    {
        return (request, timeout) -> CompletableFuture.completedFuture(ProviderApprovalDecision.deny());
    }

    private static AgentApprovalHandler failing()
    {
        return (request, timeout) -> {
            throw new AssertionError("Nothing here may ask for approval");
        };
    }
}
