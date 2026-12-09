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

import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestTaskBranches
{
    private static final TaskId TASK_ID = TaskId.valueOf("c587a121-a71d-40a1-9755-3f6ee9db0547");

    @Test
    void generatesReadableNamesFromTheAuthenticatedLoginAndInitialPrompt()
    {
        assertThat(TaskBranches.generate(TASK_ID, "Contributor", "Find and refactor a minor issue"))
                .isEqualTo("contributor/shifting/c587a121/find-and-refactor-c587a121");
        assertThat(TaskBranches.generate(TASK_ID, "user", "## Réparer [CSV](https://example.test) / types!\nMore details"))
                .isEqualTo("user/shifting/c587a121/reparer-csv-types-c587a121");
        assertThat(TaskBranches.generate(TASK_ID, "user", "修复问题"))
                .isEqualTo("user/shifting/c587a121/task-c587a121");
        String longBranch = TaskBranches.generate(TASK_ID, "user", "a".repeat(1000));
        assertThat(longBranch).isEqualTo("user/shifting/c587a121/" + "a".repeat(32) + "-c587a121");
        assertThat(TaskBranches.matches(longBranch)).isTrue();
        assertThat(TaskBranches.matches(TaskBranches.generate(TASK_ID, "u".repeat(39), "ﬃ".repeat(100)))).isTrue();
    }

    @Test
    void preservesGitLabLoginCharacters()
    {
        String branch = TaskBranches.generate(TASK_ID, "First.Last_Name", "Fix bug");
        assertThat(branch).isEqualTo("first.last_name/shifting/c587a121/fix-bug-c587a121");
        TaskWorktree.checkGeneratedBranch(TASK_ID, branch);
        assertThat(branch).startsWith(TaskBranches.prefix(branch.split("/", 2)[0]));
    }

    @Test
    void removesConversationalLeadInsBeforeShorteningTheDescription()
    {
        for (String prefix : new String[] {
                "Let's ", "Let’s ", "Let us ", "Please ", "Can you ", "Will you ", "I want to ", "We need to ",
                "I'd like to ", "We’d like to ", "Could you please help me to ", "Would you please help us ",
                "I would like to please "}) {
            assertThat(TaskBranches.generate(TASK_ID, "contributor", prefix + "refactor nits in table store"))
                    .as(prefix)
                    .isEqualTo("contributor/shifting/c587a121/refactor-nits-in-table-c587a121");
        }
        assertThat(TaskBranches.generate(TASK_ID, "user", "Could you please help me to refactor nit in table store"))
                .isEqualTo("user/shifting/c587a121/refactor-nit-in-table-c587a121");
        assertThat(TaskBranches.generate(TASK_ID, "user", "Please, let's refactor nits in table store"))
                .isEqualTo("user/shifting/c587a121/refactor-nits-in-table-c587a121");
        assertThat(TaskBranches.generate(TASK_ID, "user", "Please help me"))
                .isEqualTo("user/shifting/c587a121/task-c587a121");
        assertThat(TaskBranches.generate(TASK_ID, "user", "please ".repeat(10000) + "refactor nits in table store"))
                .isEqualTo("user/shifting/c587a121/refactor-nits-in-table-c587a121");
        assertThat(TaskBranches.generate(TASK_ID, "user", "Help messaging clients connect"))
                .isEqualTo("user/shifting/c587a121/help-messaging-clients-connect-c587a121");
    }

    @Test
    void keepsWholeWordsWithoutDanglingConnectorsOrLosingNegation()
    {
        assertThat(TaskBranches.generate(TASK_ID, "user", "Refactor the authentication layer"))
                .isEqualTo("user/shifting/c587a121/refactor-the-authentication-c587a121");
        assertThat(TaskBranches.generate(TASK_ID, "user", "Fix flaky tests in the backend"))
                .isEqualTo("user/shifting/c587a121/fix-flaky-tests-c587a121");
        assertThat(TaskBranches.generate(TASK_ID, "user", "Please do not remove authentication"))
                .isEqualTo("user/shifting/c587a121/do-not-remove-authentication-c587a121");
    }

    @Test
    void keepsEachTaskBranchInAFolderOfItsOwn()
    {
        assertThat(TaskBranches.named(TASK_ID, "User", "fix-dup-table-sample-issue-4012")).isEqualTo("user/shifting/c587a121/fix-dup-table-sample-issue-4012");
        TaskWorktree.checkGeneratedBranch(TASK_ID, TaskBranches.named(TASK_ID, "user", "fix-dup-table-sample-issue-4012"));
        assertThat(TaskBranches.isInitial(TASK_ID, TaskBranches.generate(TASK_ID, "user", "Fix bug"))).isTrue();
        assertThat(TaskBranches.isInitial(TASK_ID, TaskBranches.named(TASK_ID, "user", "fix-bug"))).isFalse();
    }

    @Test
    void validatesGeneratedNamesWithoutCuttingOffTheIssueNumber()
    {
        TaskNames names = new TaskNames("Fix duplicate table samples", "fix-dup-table-sample-issue-4012");
        assertThat(names.branch()).endsWith("issue-4012");
        for (String invalid : new String[] {"main", "fix/issue", "-fix-issue", "fix..issue", "fix--issue", "fix-issue.lock", "fix-" + "a".repeat(61)}) {
            assertThatThrownBy(() -> new TaskNames("Fix samples", invalid)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new TaskNames("Fix duplicate samples without losing issue references", "fix-samples"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsUnsafeOrWrongTaskBranchesAndRetainsRecordedBranches()
    {
        TaskWorktree.checkGeneratedBranch(TASK_ID, "contributor/shifting/fix-dup-table-sample-issue-4012");
        String branch = TaskBranches.generate(TASK_ID, "user", "Fix bug");
        TaskWorktree.checkGeneratedBranch(TASK_ID, branch);
        TaskWorktree.checkGeneratedBranch(TASK_ID, "shifting/task/" + TASK_ID);
        TaskWorktree.checkGeneratedBranch(TASK_ID, "user/shifting/let-s-refactor-nits-in-table-store-c587a121");
        for (String login : new String[] {"../user", "user..name", "user.lock"}) {
            assertThatThrownBy(() -> TaskBranches.generate(TASK_ID, login, "Fix bug"))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> TaskBranches.generate(TASK_ID, "user", " "))
                .isInstanceOf(IllegalArgumentException.class);
        for (String invalid : new String[] {
                "other/branch", "user/shifting/../fix-c587a121", "user/shifting/fix.lock-c587a121",
                "user..name/shifting/fix-c587a121", "user.lock/shifting/fix-c587a121", ".user/shifting/fix-c587a121",
                "user/shifting/fix@{1}-c587a121", "fix-dup-table-sample-issue-4012",
                "shifting/task/00000000-a71d-40a1-9755-3f6ee9db0547", "user/shifting/c587a121/fix/more", "user/shifting/C587A121/fix"}) {
            assertThatThrownBy(() -> new TaskWorktree(TASK_ID, "workspace", RepositoryIdentity.valueOf("org/repo"),
                    Path.of("/tmp").resolve(TASK_ID.toString()), invalid, "a".repeat(40)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("branch is not a safe generated name");
        }
    }
}
