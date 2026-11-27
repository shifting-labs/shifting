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
package io.github.shiftinglabs.shifting.app.cherrypick;

import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestCherryPickBranch
{
    private final Path worktree = Path.of("/worktree");
    private final GitCommandRunner git = mock(GitCommandRunner.class);
    private final CherryPickBranch branch = new CherryPickBranch(git);

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void refusesAnIncompleteHistoryInsteadOfTreatingItAsNoCommits(boolean truncated)
    {
        when(git.run(eq(worktree), any(String[].class))).thenReturn(new GitCommandRunner.Result(truncated ? 0 : 1, "", truncated));

        assertThat(branch.readCommits(worktree, "base", "tip")).isEmpty();
    }

    @Test
    void refusesMalformedHistoryInsteadOfDroppingTheCommit()
    {
        when(git.run(eq(worktree), any(String[].class))).thenReturn(new GitCommandRunner.Result(0, "\u001emalformed commit", false));

        assertThat(branch.readCommits(worktree, "base", "tip")).isEmpty();
    }
}
