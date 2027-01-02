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
package io.github.shiftinglabs.shifting.app.agent.runtime;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static io.github.shiftinglabs.shifting.agent.spi.AgentLaneId.ANTIGRAVITY_CLI;
import static io.github.shiftinglabs.shifting.agent.spi.AgentLaneId.CLAUDE_CLI;
import static io.github.shiftinglabs.shifting.agent.spi.AgentLaneId.CODEX_CLI;
import static org.assertj.core.api.Assertions.assertThat;

class TestClosedFiles
{
    @Test
    void closesEverySignInAlsoOfAnAccountAddedLater(@TempDir Path data)
            throws IOException
    {
        ClosedFiles closed = new ClosedFiles(data.resolve("credentials.key").toString(), "jdbc:sqlite:" + data.resolve("shifting.db") + "?foreign_keys=ON");
        assertThat(closed.paths(CODEX_CLI))
                .contains(data.resolve("credentials.key"), data.resolve("shifting.db-wal"), data.resolve("codex-home/auth.json"), data.resolve("claude-token"));
        for (String folder : ImmutableList.of("codex-home/accounts", "codex-home/deepseek", "claude-home/accounts")) {
            Path account = Files.createDirectories(data.resolve(folder).resolve("11111111-1111-4111-8111-111111111111"));
            // The sign-in and those of its tool servers, but not what the agent's tools work with there.
            assertThat(closed.paths(CODEX_CLI)).as(folder).contains(account.resolve("auth.json"), account.resolve(".credentials.json")).doesNotContain(account);
        }
        assertThat(closed.in(data, CODEX_CLI).build().deniedReads()).containsAll(closed.paths(CODEX_CLI));

        Path antigravity = data.resolve("agent-runtime/agent-sdk/antigravity");
        assertThat(closed.paths(CODEX_CLI)).contains(antigravity, antigravity.resolveSibling("antigravity-accounts"));
        assertThat(closed.paths(CLAUDE_CLI)).contains(antigravity, antigravity.resolveSibling("antigravity-accounts"));
        // Its sandbox holds the agent itself, which would lose its own sign-in.
        assertThat(closed.paths(ANTIGRAVITY_CLI)).noneMatch(path -> path.startsWith(antigravity.getParent()))
                .contains(data.resolve("codex-home/auth.json"));
    }
}
