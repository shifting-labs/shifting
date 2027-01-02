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
package io.github.shiftinglabs.shifting.app.items;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentProperties;
import io.github.shiftinglabs.shifting.app.service.settings.ClaudeAccounts;
import io.github.shiftinglabs.shifting.app.service.settings.CodexAccounts;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static java.util.Objects.requireNonNull;

/** Where the conversation of a task's agent lies on this Mac: Shifting's own log of it, and what the agents' command lines keep. */
@Component
class ConversationFiles
{
    private static final String HEX = "0123456789abcdef";
    /** How many digits of a task's id tell it from the others. */
    private static final int TELLING = 8;

    private final AgentProperties properties;
    private final ClaudeAccounts claude;
    private final CodexAccounts codex;

    ConversationFiles(AgentProperties properties, ClaudeAccounts claude, CodexAccounts codex)
    {
        this.properties = requireNonNull(properties, "properties is null");
        this.claude = requireNonNull(claude, "claude is null");
        this.codex = requireNonNull(codex, "codex is null");
    }

    /** Also those that do not exist yet. Codex files its conversations by day, so its whole folders are named. */
    List<Path> of(AgentTask task)
    {
        ImmutableList.Builder<Path> files = ImmutableList.<Path>builder().add(properties.runtimeRoot().resolve(task.id().toString()));
        task.taskWorktree().map(TaskWorktree::canonicalWorktree)
                .ifPresent(checkout -> claudeProjects().forEach(projects -> files.add(projects.resolve(project(checkout)))));
        codexSessions().forEach(files::add);
        return files.build();
    }

    /**
     * Every conversation that the agents in these workspaces ever had, for a task that may not know of them. A workspace can have thousands of
     * tasks, so none is named. A log's folder does not tell its workspace: the logs of all tasks but this one are closed.
     *
     * @param workspaces the folders that hold their checkouts
     */
    List<Path> in(List<Path> workspaces, AgentTask task)
    {
        if (workspaces.isEmpty()) {
            return ImmutableList.of();
        }
        ImmutableList.Builder<Path> files = ImmutableList.<Path>builder().addAll(codexSessions().iterator());
        if (!task.laneId().usesClaude()) {
            // ponytail: the other agents' sandboxes take no patterns, so the logs stay open to them until the SDK does or a log lies in its workspace's folder
            return files.addAll(claudeProjects().iterator()).build();
        }
        // Each DeepSeek key has a Codex home of its own in there.
        files.add(properties.codexHome().resolve("deepseek"));
        workspaces.forEach(workspace -> claudeProjects().forEach(projects -> files.add(projects.resolve(project(workspace) + "-*/**"))));
        String own = task.id().toString();
        for (int digit = 0; digit < TELLING; digit++) {
            files.add(properties.runtimeRoot().resolve(own.substring(0, digit) + "[" + HEX.replace(own.substring(digit, digit + 1), "") + "]" + "?".repeat(TELLING - digit - 1)
                    + "-????-????-????-????????????/**"));
        }
        return files.build();
    }

    private Stream<Path> claudeProjects()
    {
        return profiles(properties.claudeHome(), claude.list().stream().map(account -> account.id())).map(home -> home.resolve("projects"));
    }

    private Stream<Path> codexSessions()
    {
        return profiles(properties.codexHome(), codex.list().stream().map(account -> account.id())).map(home -> home.resolve("sessions"));
    }

    /** Claude names a conversation's folder after the one it worked in. */
    private static String project(Path folder)
    {
        return folder.toString().replaceAll("[^A-Za-z0-9]", "-");
    }

    private static Stream<Path> profiles(Path home, Stream<String> accounts)
    {
        return Stream.concat(Stream.of(home), accounts.map(id -> home.resolve("accounts").resolve(id)));
    }
}
