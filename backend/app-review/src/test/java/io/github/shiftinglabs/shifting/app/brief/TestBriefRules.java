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
package io.github.shiftinglabs.shifting.app.brief;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestBriefRules
{
    private final BriefRules rules = new BriefRules(new InMemoryAppSettingsStore());

    @Test
    void keepsOneListForEveryRepositoryAndOneForEach()
    {
        assertThat(rules.read("ws1")).isEqualTo(new BriefRules.Rules("", ""));
        assertThat(rules.lines("ws1")).isEmpty();

        rules.save("ws1", new BriefRules.Rules("No copied code\n\n  No new behaviour without a test  ", "Changes under storage/ need a maintainer\nNo copied code"));

        // Each rule once, in the user's words, those for every repository first.
        assertThat(rules.lines("ws1")).containsExactly("No copied code", "No new behaviour without a test", "Changes under storage/ need a maintainer");
        assertThat(rules.lines("ws2")).containsExactly("No copied code", "No new behaviour without a test");

        rules.deleteWorkspaceData("ws1");
        assertThat(rules.read("ws1").repository()).isEmpty();
        rules.save("ws2", new BriefRules.Rules(" ", ""));
        assertThat(rules.lines("ws1")).isEmpty();
    }

    @Test
    void addsEachNewRuleAfterTheListsOwnWords()
    {
        rules.save("ws1", new BriefRules.Rules("  No copied code\n\nAll CI checks pass", ""));

        assertThat(rules.add(Optional.empty(), ImmutableList.of(" All CI checks pass ", "At least one approval", "At least one approval", " ")))
                .containsExactly("At least one approval");
        assertThat(rules.add(Optional.of("ws1"), ImmutableList.of("Changes under storage/ need a maintainer"))).containsExactly("Changes under storage/ need a maintainer");
        assertThat(rules.read("ws1")).isEqualTo(new BriefRules.Rules("No copied code\n\nAll CI checks pass\nAt least one approval", "Changes under storage/ need a maintainer"));
        assertThat(rules.read("ws2").repository()).isEmpty();

        assertThatThrownBy(() -> rules.add(Optional.empty(), ImmutableList.of("x".repeat(BriefRules.MAXIMUM)))).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Keep each rule list under 4000 characters");
        assertThat(rules.read("ws1").everywhere()).isEqualTo("No copied code\n\nAll CI checks pass\nAt least one approval");
    }

    @Test
    void refusesAListLongerThanItsLimit()
    {
        assertThatThrownBy(() -> new BriefRules.Rules("x".repeat(BriefRules.MAXIMUM + 1), "")).isInstanceOf(IllegalArgumentException.class);
    }
}
