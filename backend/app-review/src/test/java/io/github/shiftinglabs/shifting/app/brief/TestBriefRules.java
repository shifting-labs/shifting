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

import java.util.List;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestBriefRules
{
    private final BriefRules rules = new BriefRules(new InMemoryAppSettingsStore());
    private final List<String> shipped = rules.read("ws1").builtIn().stream().map(BriefRules.BuiltIn::text).collect(toImmutableList());

    @Test
    void keepsOneListForEveryRepositoryAndOneForEach()
    {
        rules.save("ws1", new BriefRules.Rules("", "", switched(false)));
        assertThat(rules.read("ws1")).isEqualTo(new BriefRules.Rules("", "", switched(false)));
        assertThat(rules.lines("ws1")).isEmpty();

        rules.save("ws1", new BriefRules.Rules("No copied code\n\n  No new behaviour without a test  ", "Changes under storage/ need a maintainer\nNo copied code",
                ImmutableList.of()));

        // Each rule once, in the user's words, those for every repository first.
        assertThat(rules.lines("ws1")).containsExactly("No copied code", "No new behaviour without a test", "Changes under storage/ need a maintainer");
        assertThat(rules.lines("ws2")).containsExactly("No copied code", "No new behaviour without a test");

        rules.deleteWorkspaceData("ws1");
        assertThat(rules.read("ws1").repository()).isEmpty();
        rules.save("ws2", new BriefRules.Rules(" ", "", ImmutableList.of()));
        assertThat(rules.lines("ws1")).isEmpty();
    }

    @Test
    void checksShiftingsOwnRulesFirstUntilTheUserSwitchesOneOff()
    {
        // Every repository starts with the built-in rules on, in their shipped words.
        assertThat(rules.read("ws1").builtIn()).isNotEmpty().allMatch(BriefRules.BuiltIn::on).allMatch(rule -> rule.id().startsWith("builtin-"));
        assertThat(shipped).contains("All CI checks pass", "New behavior and bug fixes come with tests");
        assertThat(rules.lines("ws2")).containsExactlyElementsOf(shipped);

        rules.save("ws1", new BriefRules.Rules("No copied code\nAll CI checks pass", "Changes under storage/ need a maintainer", ImmutableList.of()));
        assertThat(rules.lines("ws1"))
                .containsExactlyElementsOf(ImmutableList.<String>builder().addAll(shipped).add("No copied code", "Changes under storage/ need a maintainer").build());

        // A switch is the only thing a request changes about a built-in rule, and one it does not name keeps its switch.
        BriefRules.BuiltIn checks = rules.read("ws1").builtIn().getFirst();
        rules.save("ws1", new BriefRules.Rules("No copied code", "", ImmutableList.of(new BriefRules.BuiltIn(checks.id(), "Checks may fail", false))));
        assertThat(rules.read("ws2").builtIn()).contains(new BriefRules.BuiltIn(checks.id(), "All CI checks pass", false));
        assertThat(rules.lines("ws2")).doesNotContain("All CI checks pass", "Checks may fail").contains("No copied code", shipped.getLast());
        rules.save("ws1", new BriefRules.Rules("No copied code", "", ImmutableList.of()));
        assertThat(rules.lines("ws1")).doesNotContain("All CI checks pass");

        assertThatThrownBy(() -> rules.save("ws1", new BriefRules.Rules("", "", ImmutableList.of(new BriefRules.BuiltIn("builtin-made-up", "Anything", false)))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Unknown built-in rule");
        assertThat(rules.read("ws1").everywhere()).isEqualTo("No copied code");

        rules.save("ws1", new BriefRules.Rules("No copied code", "", ImmutableList.of(new BriefRules.BuiltIn(checks.id(), "", true))));
        assertThat(rules.lines("ws1")).containsExactlyElementsOf(ImmutableList.<String>builder().addAll(shipped).add("No copied code").build());
    }

    @Test
    void addsEachNewRuleAfterTheListsOwnWords()
    {
        rules.save("ws1", new BriefRules.Rules("  No copied code\n\nUnder 500 changed lines", "", ImmutableList.of()));

        // A built-in rule that is on counts already, wherever the new rules would go.
        assertThat(rules.add(Optional.empty(), ImmutableList.of(" Under 500 changed lines ", "At least one approval", "At least one approval", " ", "All CI checks pass")))
                .containsExactly("At least one approval");
        assertThat(rules.add(Optional.of("ws1"), ImmutableList.of("Changes under storage/ need a maintainer", "No review thread is left open")))
                .containsExactly("Changes under storage/ need a maintainer");
        assertThat(rules.read("ws1")).isEqualTo(new BriefRules.Rules("No copied code\n\nUnder 500 changed lines\nAt least one approval", "Changes under storage/ need a maintainer",
                switched(true)));
        assertThat(rules.read("ws2").repository()).isEmpty();

        // Switched off, it no longer counts, so the user's own words take its place.
        rules.save("ws1", new BriefRules.Rules(rules.read("ws1").everywhere(), "", switched(false)));
        assertThat(rules.add(Optional.empty(), ImmutableList.of("All CI checks pass"))).containsExactly("All CI checks pass");

        assertThatThrownBy(() -> rules.add(Optional.empty(), ImmutableList.of("x".repeat(BriefRules.MAXIMUM)))).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Keep each rule list under 4000 characters");
        assertThat(rules.read("ws1").everywhere()).isEqualTo("No copied code\n\nUnder 500 changed lines\nAt least one approval\nAll CI checks pass");
    }

    @Test
    void refusesAListLongerThanItsLimit()
    {
        assertThatThrownBy(() -> new BriefRules.Rules("x".repeat(BriefRules.MAXIMUM + 1), "", ImmutableList.of())).isInstanceOf(IllegalArgumentException.class);
    }

    /** Every built-in rule, switched on or off. */
    private List<BriefRules.BuiltIn> switched(boolean on)
    {
        return rules.read("ws1").builtIn().stream().map(rule -> new BriefRules.BuiltIn(rule.id(), rule.text(), on)).collect(toImmutableList());
    }
}
