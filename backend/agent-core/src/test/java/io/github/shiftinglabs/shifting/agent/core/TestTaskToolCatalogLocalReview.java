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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.codej.Tool;
import io.github.shiftinglabs.shifting.agent.spi.AgentApprovalHandler;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionScope;
import io.github.shiftinglabs.shifting.agent.spi.LocalReviewBridge;
import io.github.shiftinglabs.shifting.agent.spi.SessionAccess;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestTaskToolCatalogLocalReview
{
    private static final AgentApprovalHandler NO_APPROVALS = (request, timeout) -> {
        throw new AssertionError("Nothing here asks for approval");
    };
    private static final AgentPermissionScope FULL = new AgentPermissionScope(AgentPermissionPolicy.AUTO, SessionAccess.FULL, false, false);

    private final List<String> operations = new ArrayList<>();
    private final AtomicBoolean available = new AtomicBoolean(true);
    private final LocalReviewBridge bridge = new LocalReviewBridge(
            (commentId, contextOffset) -> "[{\"id\":\"" + commentId.orElse("comment-1") + "\",\"contextOffset\":" + contextOffset + "}]",
            reply -> {
                if (!reply.commentId().equals("comment-1")) {
                    throw new IllegalArgumentException("Comment belongs to another task");
                }
                operations.add(reply.commentId() + "|" + reply.body() + "|" + reply.operationKey());
                return "reply accepted";
            },
            resolution -> {
                operations.add(resolution.commentId() + "|" + resolution.resolved() + "|" + resolution.operationKey());
                return "resolution accepted";
            },
            Optional.of(id -> {
                checkArgument(id.equals("copy-1"), "No shared talk with this id is available here");
                return "a shared talk";
            }),
            LocalReviewBridge.INSTRUCTION + LocalReviewBridge.FINDINGS_INSTRUCTION);
    private final TaskToolCatalog catalog = AgentTaskFixtures.toolCatalog()
            .localReviews(taskId -> taskId.equals("task-1") && available.get() ? Optional.of(bridge) : Optional.empty())
            .build();

    @Test
    void aTaskWithLocalReviewGetsItsToolsAndTheBridgesInstruction()
            throws Exception
    {
        TaskToolCatalog.SessionTools offered = catalog.forSession("task-1", FULL, NO_APPROVALS);

        assertThat(offered.tools()).extracting(Tool::name)
                .containsExactly(LocalReviewBridge.LIST_TOOL, LocalReviewBridge.REPLY_TOOL, LocalReviewBridge.RESOLVE_TOOL, LocalReviewBridge.SHARED_TOOL);
        // A child may read and answer the task's private comments like the root, and only the root reads what the user shared with it.
        assertThat(offered.tools()).extracting(Tool::subagents).containsExactly(true, true, true, false);
        // Where subagents only read, they may list comments but only the main agent replies or resolves.
        assertThat(catalog.forSession("task-1", FULL.withReadOnlySubagents(true), NO_APPROVALS).tools()).extracting(Tool::subagents)
                .containsExactly(true, false, false, false);
        assertThat(offered.instructions()).isEqualTo(bridge.instruction());
        assertThat(new ObjectMapper().readTree(offered.tools().get(1).inputSchema()).path("required").toString()).isEqualTo("[\"commentId\",\"body\",\"operationKey\"]");
        assertThat(catalog.forSession("task-2", FULL, NO_APPROVALS)).isEqualTo(new TaskToolCatalog.SessionTools(ImmutableList.of(), ""));
        assertThat(catalog.forSession("task-1", new AgentPermissionScope(AgentPermissionPolicy.AUTO, SessionAccess.TEXT_ONLY, false, false), NO_APPROVALS))
                .isEqualTo(new TaskToolCatalog.SessionTools(ImmutableList.of(), ""));
    }

    @Test
    void listsRepliesAndResolvesThroughTheCurrentBridge()
            throws Exception
    {
        Map<String, Tool> tools = tools();

        assertThat(tools.get(LocalReviewBridge.LIST_TOOL).call("{}")).contains("comment-1");
        assertThat(tools.get(LocalReviewBridge.LIST_TOOL).call("{\"commentId\":\"comment-2\"}")).contains("comment-2");
        assertThat(new ObjectMapper().readTree(tools.get(LocalReviewBridge.LIST_TOOL).call("{\"commentId\":\"comment-1\",\"contextOffset\":4000}"))
                .get(0).path("contextOffset").intValue()).isEqualTo(4000);
        assertThat(tools.get(LocalReviewBridge.REPLY_TOOL).call("{\"commentId\":\"comment-1\",\"body\":\"Answer\",\"operationKey\":\"reply-1\"}"))
                .isEqualTo("reply accepted");
        for (boolean resolved : ImmutableList.of(true, false)) {
            String arguments = "{\"commentId\":\"comment-1\",\"resolved\":%s,\"operationKey\":\"resolve-%s\"}".formatted(resolved, resolved);
            assertThat(tools.get(LocalReviewBridge.RESOLVE_TOOL).call(arguments)).isEqualTo("resolution accepted");
        }
        assertThat(operations).containsExactly("comment-1|Answer|reply-1", "comment-1|true|resolve-true", "comment-1|false|resolve-false");
        assertThatThrownBy(() -> tools.get(LocalReviewBridge.REPLY_TOOL).call("{\"commentId\":\"foreign-comment\",\"body\":\"Answer\",\"operationKey\":\"foreign\"}"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Local review operation failed: Comment belongs to another task");
        assertThat(tools.get(LocalReviewBridge.SHARED_TOOL).call("{\"id\":\"copy-1\"}")).isEqualTo("a shared talk");
        assertThatThrownBy(() -> tools.get(LocalReviewBridge.SHARED_TOOL).call("{\"id\":\"copy-2\"}"))
                .hasMessage("Local review operation failed: No shared talk with this id is available here");
        available.set(false);
        assertThatThrownBy(() -> tools.get(LocalReviewBridge.LIST_TOOL).call("{}")).hasMessage("Local review is unavailable for this task");
    }

    @Test
    void rejectsArgumentsOutsideEachToolsSchema()
    {
        Map<String, Tool> tools = tools();

        for (String invalid : ImmutableList.of(
                "{}", "[]", "{\"commentId\":\"comment-1\",\"body\":\"Answer\",\"operationKey\":null}",
                "{\"commentId\":\"comment-1\",\"body\":\" \",\"operationKey\":\"reply-2\"}",
                "{\"commentId\":\"comment-1\",\"body\":\"Answer\",\"operationKey\":\"reply-2\",\"taskId\":\"task-2\"}",
                "{\"commentId\":\"comment-1\",\"body\":\"" + "a".repeat(LocalReviewBridge.MAXIMUM_BODY_LENGTH + 1) + "\",\"operationKey\":\"reply-2\"}")) {
            assertThatThrownBy(() -> tools.get(LocalReviewBridge.REPLY_TOOL).call(invalid)).as(invalid)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageStartingWith("Invalid " + LocalReviewBridge.REPLY_TOOL + " arguments: ");
        }
        for (String offset : ImmutableList.of("-1", "60001", "2147483648", "0.5", "null", "\"4000\"")) {
            assertThatThrownBy(() -> tools.get(LocalReviewBridge.LIST_TOOL).call("{\"commentId\":\"comment-1\",\"contextOffset\":" + offset + "}")).as(offset)
                    .isInstanceOf(IllegalArgumentException.class);
        }
        for (String invalid : ImmutableList.of(
                "{\"contextOffset\":0}", "{\"taskId\":\"task-2\"}", "{\"commentId\":null}", "{\"commentId\":\" \"}", "{\"commentId\":\"comment-1\",\"taskId\":\"task-2\"}")) {
            assertThatThrownBy(() -> tools.get(LocalReviewBridge.LIST_TOOL).call(invalid)).as(invalid)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageStartingWith("Invalid " + LocalReviewBridge.LIST_TOOL + " arguments: ");
        }
        for (String invalid : ImmutableList.of("{}", "{\"id\":1}", "{\"id\":\" \"}", "{\"id\":\"copy-1\",\"taskId\":\"task-2\"}",
                "{\"id\":\"" + "a".repeat(LocalReviewBridge.MAXIMUM_ID_LENGTH + 1) + "\"}")) {
            assertThatThrownBy(() -> tools.get(LocalReviewBridge.SHARED_TOOL).call(invalid)).as(invalid).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageStartingWith("Invalid " + LocalReviewBridge.SHARED_TOOL + " arguments: ");
        }
        assertThatThrownBy(() -> tools.get(LocalReviewBridge.RESOLVE_TOOL).call("{\"commentId\":\"comment-1\",\"resolved\":\"true\",\"operationKey\":\"wrong-type\"}"))
                .hasMessage("Invalid " + LocalReviewBridge.RESOLVE_TOOL + " arguments: resolved must be a boolean");
        assertThat(operations).isEmpty();
    }

    private Map<String, Tool> tools()
    {
        return catalog.forSession("task-1", FULL, NO_APPROVALS).tools().stream().collect(toImmutableMap(Tool::name, tool -> tool));
    }
}
