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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.cherrypick.CherryPickItem;
import io.github.shiftinglabs.shifting.core.cherrypick.CherryPickItem.ConflictPath;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static io.github.shiftinglabs.shifting.core.cherrypick.CherryPickItem.ConflictType.CONTENT;
import static io.github.shiftinglabs.shifting.core.cherrypick.CherryPickItem.Disposition.TO_CHERRY_PICK;
import static org.assertj.core.api.Assertions.assertThat;

class TestCherryPickPromptBuilder
{
    @Test
    void asksTheAgentToResolveAndBuildTheConflictedFiles()
    {
        CherryPickItem item = CherryPickItem.planned(1, "a".repeat(40), "b".repeat(40), "Change", Optional.empty(), TO_CHERRY_PICK)
                .withConflict(ImmutableList.of(new ConflictPath("seed.txt", CONTENT, Optional.empty(), ImmutableList.of())));
        String snapshot = "c".repeat(40);

        String prompt = CherryPickPromptBuilder.resolveConflict(item, item.sourceParentSha(), snapshot, Optional.empty(), 1, Optional.empty());

        assertThat(prompt).contains(
                "Shifting has already committed",
                "git commit --fixup=" + snapshot,
                "Do not run git cherry-pick --continue, --skip, or --abort",
                "push, use gh or glab, or",
                "Your final message is for the user",
                "Conflict files:\n- seed.txt",
                "Build or type-check the modules you touched");
    }
}
