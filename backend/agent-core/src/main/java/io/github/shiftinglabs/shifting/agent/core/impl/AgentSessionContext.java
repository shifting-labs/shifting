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
package io.github.shiftinglabs.shifting.agent.core.impl;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.codej.McpServer;
import io.github.shiftinglabs.codej.Tool;
import io.github.shiftinglabs.shifting.agent.spi.AgentApprovalHandler;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionScope;
import io.github.shiftinglabs.shifting.agent.spi.CodeQueryBridge;
import io.github.shiftinglabs.shifting.agent.spi.SessionAccess;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static java.util.Objects.requireNonNull;

/**
 * What a provider session runs with.
 *
 * @param asksUser whether the agent may ask the user a question with choices (Claude's {@code AskUserQuestion}); each question reaches the
 * {@code approvals}, and the user's answers ride back on the allow. Shifting decides it: someone must be there to answer
 * @param scope what the session may do: its access and the settings Shifting chose for it
 */
public record AgentSessionContext(
        Path worktree,
        AgentPermissionScope scope,
        AgentApprovalHandler approvals,
        Optional<String> model,
        Optional<String> effort,
        Optional<CodeQueryBridge> codeQueries,
        String managedInstructions,
        List<Tool> sessionTools,
        boolean asksUser,
        List<McpServer> mcpServers)
{
    public AgentSessionContext
    {
        requireNonNull(worktree, "worktree is null");
        requireNonNull(scope, "scope is null");
        SessionAccess access = scope.access();
        requireNonNull(approvals, "approvals is null");
        checkOptionalText(model, "model");
        checkOptionalText(effort, "effort");
        requireNonNull(codeQueries, "codeQueries is null");
        requireNonNull(managedInstructions, "managedInstructions is null");
        sessionTools = ImmutableList.copyOf(sessionTools);
        mcpServers = ImmutableList.copyOf(mcpServers);
        checkArgument(mcpServers.isEmpty() || access == SessionAccess.FULL, "Only a full session connects to MCP servers");
        checkArgument(sessionTools.isEmpty() || access != SessionAccess.TEXT_ONLY, "A text-only session has no tools");
        checkArgument(model.isPresent() || effort.isEmpty(), "effort requires a model");
        checkArgument(!scope.review() || access == SessionAccess.FULL || access == SessionAccess.REVIEW_READ_ONLY, "Only a task's own or borrowed checkout is reviewed");
        checkArgument(!scope.publicationProtected() || !access.restricted(), "Only a full session publishes");
        // Its questions reach the user through the approvals, which only a task's turn and a read-only discussion keep for them.
        checkArgument(!asksUser || access == SessionAccess.FULL || access == SessionAccess.READ_ONLY, "Only a full or read-only session asks the user");
        checkArgument(worktree.isAbsolute(), "worktree is not absolute");
    }

    public SessionAccess access()
    {
        return scope.access();
    }
}
