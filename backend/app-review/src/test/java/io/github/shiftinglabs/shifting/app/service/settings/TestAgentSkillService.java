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
package io.github.shiftinglabs.shifting.app.service.settings;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy.AUTO;
import static io.github.shiftinglabs.shifting.app.review.ReviewTestData.pullRequestReview;
import static io.github.shiftinglabs.shifting.app.service.settings.AgentSkillScope.DEVELOPMENT;
import static io.github.shiftinglabs.shifting.app.service.settings.AgentSkillScope.GLOBAL;
import static io.github.shiftinglabs.shifting.app.service.settings.AgentSkillScope.REVIEW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestAgentSkillService
{
    private final InMemoryAppSettingsStore store = new InMemoryAppSettingsStore();
    private final ObjectMapper mapper = new ObjectMapper().registerModule(new Jdk8Module());
    private final AgentReviewStore reviews = mock(AgentReviewStore.class);
    private final AgentSkillService service = new AgentSkillService(store, mapper, reviews);
    private final List<AgentSkill> shipped = BuiltInSkills.current(ImmutableList.of());

    @Test
    void systemGuidanceIsAlwaysAppliedButNeverStoredOrListedAsAUserSkill()
    {
        assertThat(service.list()).isEqualTo(shipped);
        assertThat(store.get("agent.skills")).isEmpty();
        String system = service.instructions();
        assertThat(system).contains("# Shifting agent behavior", "## Pull-request review", "internal\nimplementation details");
        assertThat(system).contains("## Parallel exploration", "only where they help", "Poor fit: reading", "Never: writing", "does not offer subagents explores directly");
        assertThat(system).contains("in anchored\n  Findings", "design", "implementation", "```suggestion", "RIGHT-side line range");
        assertThat(system).contains("short, complete sentences", "Never pad text", "preserves the reasoning", "including full explanations when asked");
        assertThat(system).doesNotContain("60–100", "50–90", "**Problem**", "**Approach**", "**Result**", "- Combined result:", "- Evidence and tests:", "- Limitations");
        assertThat(system).doesNotContain("summary refinement", "- Purpose:", "- Each commit:", "Summary reports");
        assertThat(system).contains("They\n  may accompany other findings", "The title starts with `Question:` and has no severity")
                .doesNotContain("when a review has no other finding");
        assertThat(service.list()).isEqualTo(shipped);
        assertThat(store.get("agent.skills")).isEmpty();

        service.remove("shifting-system");
        assertThatThrownBy(() -> service.update("shifting-system", "Disabled", "Replacement", GLOBAL, false)).isInstanceOf(IllegalArgumentException.class);
        AgentSkillService restarted = new AgentSkillService(store, mapper, reviews);
        assertThat(restarted.list()).isEqualTo(shipped);
        assertThat(restarted.instructions()).isEqualTo(system);
    }

    @Test
    void readingSavedSkillsDoesNotRewriteSettings()
    {
        AgentSkill skill = service.add("My guidance", "Use the project terminology.", GLOBAL, true).getLast();
        String saved = store.get("agent.skills").orElseThrow();
        AgentSkillService restarted = new AgentSkillService(store, mapper, reviews);
        assertThat(restarted.list()).containsExactlyElementsOf(shippedThen(skill));
        assertThat(restarted.instructions()).contains("# Shifting agent behavior", "Use the project terminology.");
        assertThat(store.get("agent.skills")).contains(saved);
    }

    @ParameterizedTest
    @CsvSource({
            "codex, true, AUTO, true",
            "claude, true, AUTO, true",
            "api, true, AUTO, true",
            "codex, false, CI_AUTOFIX, true",
            "claude, false, CI_AUTOFIX, true",
            "codex, false, CHERRY_PICK, true",
            "claude, false, CHERRY_PICK, true",
            "codex, false, AUTO, false",
            "claude, false, AUTO, false"
    })
    void developmentGuidanceIsScopedByTaskAcrossProviders(String lane, boolean interactive, AgentPermissionPolicy permission, boolean development)
    {
        AgentTask task = task(lane, interactive, permission);
        String instructions = service.instructions(task);
        assertThat(instructions).contains("# Shifting agent behavior");
        if (development) {
            assertThat(instructions).contains("# Shifting development rules", "## Done means tested (DEVELOPMENT)");
        }
        else {
            assertThat(instructions).isEqualTo(service.instructions());
        }
        assertThat(service.instructions()).doesNotContain("# Shifting development rules", "Done means tested");
        assertThat(service.list()).isEqualTo(shipped);
        assertThat(store.get("agent.skills")).isEmpty();
    }

    @Test
    void userSkillChangesPreserveDevelopmentGuidanceAndHelperExclusion()
    {
        AgentTask task = task("codex", true, AUTO);
        String development = service.instructions(task);
        AgentSkill custom = service.add("Team style", "Use the project terminology.", GLOBAL, true).getLast();
        assertThat(service.instructions(task)).containsSubsequence("# Shifting agent behavior", "# Shifting development rules", "## Team style", "## Done means tested");
        assertThat(service.instructions()).contains("Use the project terminology.").doesNotContain("# Shifting development rules");

        service.update(custom.id(), custom.name(), custom.instructions(), GLOBAL, false);
        assertThat(service.instructions(task)).isEqualTo(development);
        service.remove(custom.id());
        service.remove("shifting-development");
        assertThatThrownBy(() -> service.update("shifting-development", "Override", "Replacement", GLOBAL, false)).isInstanceOf(IllegalArgumentException.class);
        AgentSkillService restarted = new AgentSkillService(store, mapper, reviews);
        assertThat(restarted.instructions(task)).isEqualTo(development);
        assertThat(restarted.instructions()).doesNotContain("# Shifting development rules");
        assertThat(restarted.list()).isEqualTo(shipped);
    }

    @Test
    void userEditsTogglesAndRemovalNeverDisableTheSystemGuidance()
    {
        String system = service.instructions();
        AgentSkill custom = service.add("  Team style  ", "Use the project terminology.", GLOBAL, true).getLast();
        AgentSkill other = service.add("Another preference", "Give useful examples.", GLOBAL, true).getLast();
        assertThat(custom.name()).isEqualTo("Team style");
        assertThat(service.instructions()).containsSubsequence("# Shifting agent behavior", "## Team style", "## Another preference");

        service.update(custom.id(), "Team terminology", "Use concise terminology.", GLOBAL, false);
        String disabled = new AgentSkillService(store, mapper, reviews).instructions();
        assertThat(disabled).contains("# Shifting agent behavior", "Give useful examples.").doesNotContain("Use the project terminology.", "Use concise terminology.");
        assertThat(system).doesNotContain("Use the project terminology.");

        service.update(custom.id(), "Team terminology", "Use concise terminology.", GLOBAL, true);
        assertThat(service.instructions()).containsSubsequence("# Shifting agent behavior", "## Team terminology", "Use concise terminology.", "## Another preference");
        service.remove(custom.id());
        service.remove(other.id());
        assertThat(new AgentSkillService(store, mapper, reviews).instructions()).isEqualTo(system);
        assertThat(service.list()).isEqualTo(shipped);
    }

    @Test
    void scopedSkillsRoundTripAndMoveWithoutKeepingEarlierApplicability()
    {
        AgentTask development = task("codex", true, AUTO);
        AgentTask review = task("claude", false, AUTO);
        when(reviews.findReviewByTask(review.id().toString())).thenReturn(Optional.of(review(review)));
        AgentSkill added = service.add("Task rules", "Original guidance.", DEVELOPMENT, true).getLast();
        AgentSkillService restarted = new AgentSkillService(store, mapper, reviews);
        assertThat(restarted.list()).containsExactlyElementsOf(shippedThen(added));
        assertThat(restarted.instructions(development)).contains("Original guidance.");
        assertThat(restarted.instructions(review)).doesNotContain("Original guidance.");
        assertThat(restarted.instructions()).doesNotContain("Original guidance.");

        AgentSkill moved = restarted.update(added.id(), "Review rules", "Revised guidance.", REVIEW, true).getLast();
        assertThat(moved.id()).isEqualTo(added.id());
        assertThat(moved.scope()).isEqualTo(REVIEW);
        assertThat(service.list()).containsExactlyElementsOf(shippedThen(moved));
        assertThat(service.instructions(development)).contains("scope: DEVELOPMENT", "out-of-scope", "moved to a different scope")
                .doesNotContain("Original guidance.", "Revised guidance.");
        assertThat(service.instructions(review)).contains("scope: REVIEW", "Revised guidance.").doesNotContain("Original guidance.");

        service.update(moved.id(), moved.name(), moved.instructions(), REVIEW, false);
        assertThat(restarted.instructions(review)).doesNotContain("Revised guidance.");
        service.update(moved.id(), moved.name(), moved.instructions(), GLOBAL, true);
        assertThat(restarted.instructions()).contains("Revised guidance.");
        service.remove(moved.id());
        assertThat(restarted.list()).isEqualTo(shipped);
        assertThat(restarted.instructions(review)).contains("No user-added skills apply to this turn.").doesNotContain("Revised guidance.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"codex", "claude", "api"})
    void userSkillsAreIsolatedAndOrderedByScopeAcrossProviders(String lane)
    {
        service.add("Dev first", "Development rule one.", DEVELOPMENT, true);
        service.add("Review first", "Review rule one.", REVIEW, true);
        service.add("Global first", "Common rule one.", GLOBAL, true);
        service.add("Dev second", "Development rule two.", DEVELOPMENT, true);
        service.add("Global second", "Common rule two.", GLOBAL, true);
        service.add("Review second", "Review rule two.", REVIEW, true);

        AgentTask development = task(lane, true, AUTO);
        AgentTask review = task(lane, false, AUTO);
        when(reviews.findReviewByTask(review.id().toString())).thenReturn(Optional.of(review(review)));
        assertThat(service.instructions(development))
                .containsSubsequence("## Global first", "## Global second", "## Dev first", "## Dev second")
                .doesNotContain("## Review first", "## Review second");
        assertThat(service.instructions(review))
                .containsSubsequence("## Global first", "## Global second", "## Review first", "## Review second")
                .doesNotContain("## Dev first", "## Dev second", "# Shifting development rules", "# Shifting review rules");
        for (String generic : ImmutableList.of(service.instructions(), service.instructions(task(lane, false, AUTO)))) {
            assertThat(generic).contains("scope: GLOBAL").containsSubsequence("## Global first", "## Global second")
                    .doesNotContain("## Dev first", "## Dev second", "## Review first", "## Review second", "# Shifting development rules");
        }
        assertThat(own()).extracting(AgentSkill::name).containsExactly("Dev first", "Review first", "Global first", "Dev second", "Global second", "Review second");
    }

    @ParameterizedTest
    @CsvSource({"true, AUTO", "false, CI_AUTOFIX", "false, CHERRY_PICK"})
    void openReviewOwnershipTakesPriorityOverDevelopmentIdentity(boolean interactive, AgentPermissionPolicy permission)
    {
        service.add("Development", "Only for development.", DEVELOPMENT, true);
        service.add("Review", "Only for review.", REVIEW, true);
        AgentTask task = task("codex", interactive, permission);
        AgentReview review = review(task);
        when(reviews.findReviewByTask(task.id().toString())).thenReturn(Optional.of(review));
        assertThat(service.instructions(task)).contains("scope: REVIEW", "Only for review.")
                .doesNotContain("Only for development.", "# Shifting development rules");

        when(reviews.findReviewByTask(task.id().toString())).thenReturn(Optional.of(review.closed(Instant.EPOCH)));
        assertThat(service.instructions(task)).contains("scope: DEVELOPMENT", "Only for development.", "# Shifting development rules")
                .doesNotContain("Only for review.");
    }

    @Test
    void closedReviewsAndHelpersReceiveOnlyGlobalUserSkills()
    {
        AgentTask task = task("codex", false, AUTO);
        when(reviews.findReviewByTask(task.id().toString())).thenReturn(Optional.of(review(task).closed(Instant.EPOCH)));
        service.add("Review", "Only for review.", REVIEW, true);
        service.add("Development", "Only for development.", DEVELOPMENT, true);
        service.add("Global", "For every session.", GLOBAL, true);
        assertThat(service.instructions(task)).isEqualTo(service.instructions()).contains("For every session.")
                .doesNotContain("Only for review.", "Only for development.");
    }

    @Test
    void missingOrInvalidSavedScopesFailWithoutDefaultingOrRewriting()
    {
        for (String scopeField : ImmutableList.of("", ",\"scope\":null", ",\"scope\":\"INVALID\"", ",\"scope\":1")) {
            String saved = "[{\"id\":\"custom\",\"name\":\"A skill\",\"instructions\":\"Use this guidance\",\"enabled\":true" + scopeField + "}]";
            store.put("agent.skills", saved);
            assertThatThrownBy(service::list).isInstanceOf(IllegalStateException.class).hasMessageContaining("could not be read");
            assertThat(store.get("agent.skills")).contains(saved);
        }
    }

    @Test
    void invalidUpdatesLeaveSavedCollectionUntouched()
    {
        service.add("Existing", "Preserve these instructions.", GLOBAL, true);
        String saved = store.get("agent.skills").orElseThrow();
        assertThatThrownBy(() -> service.add(" ", "Useful instructions", GLOBAL, true)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.add("x".repeat(101), "Useful instructions", GLOBAL, true)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.add("Too large", "x".repeat(20_001), GLOBAL, true)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.update("missing", "A name", "Some instructions", GLOBAL, false)).isInstanceOf(IllegalArgumentException.class);
        assertThat(store.get("agent.skills")).contains(saved);
    }

    @Test
    void collectionLimitsRejectWithoutDroppingExistingSkills()
    {
        for (int i = 0; i < 5; i++) {
            service.add("Skill " + i, "x".repeat(20_000), GLOBAL, true);
        }
        assertThatThrownBy(() -> service.add("Too much", "x", GLOBAL, false)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("100000");
        assertThat(own()).hasSize(5);

        for (AgentSkill skill : own()) {
            service.remove(skill.id());
        }
        for (int i = 0; i < 50; i++) {
            service.add("Skill " + i, "x", GLOBAL, false);
        }
        assertThatThrownBy(() -> service.add("One too many", "x", GLOBAL, true)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("50");
        assertThat(own()).hasSize(50);
    }

    @Test
    void corruptSettingsFailWithoutOverwritingSavedData()
    {
        store.put("agent.skills", "broken json");
        assertThatThrownBy(service::instructions).isInstanceOf(IllegalStateException.class).hasMessageContaining("could not be read");
        assertThat(store.get("agent.skills")).contains("broken json");
    }

    @Test
    void collectionLimitAccountsForUtf8ProviderArguments()
    {
        service.add("First", "字".repeat(20_000), GLOBAL, true);
        assertThatThrownBy(() -> service.add("Second", "字".repeat(20_000), GLOBAL, true)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("UTF-8 bytes");
        assertThat(own()).hasSize(1);
    }

    @Test
    void builtInRulesStartOnForDevelopmentTasksAndCanOnlyBeSwitchedOff()
    {
        AgentTask development = task("codex", true, AUTO);
        assertThat(shipped).isNotEmpty().allMatch(skill -> AgentSkillService.builtIn(skill.id()) && skill.enabled() && skill.scope() == DEVELOPMENT);
        assertThat(service.instructions(development)).contains("## Done means tested (DEVELOPMENT)", "update the test and say why", "don’t fix it on the side");
        assertThat(service.instructions()).doesNotContain("Done means tested");
        assertThat(service.userInstructions()).isEmpty();
        assertThat(store.get("agent.skills")).isEmpty();

        AgentSkill tested = shipped.getFirst();
        assertThatThrownBy(() -> service.update(tested.id(), tested.name(), "Tests are optional.", DEVELOPMENT, true)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("switch it off and add your own");
        assertThatThrownBy(() -> service.update(tested.id(), tested.name(), tested.instructions(), GLOBAL, true)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.remove(tested.id())).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("switched off, not removed");
        assertThat(store.get("agent.skills")).isEmpty();

        service.update(tested.id(), tested.name(), tested.instructions(), DEVELOPMENT, false);
        AgentSkillService restarted = new AgentSkillService(store, mapper, reviews);
        assertThat(restarted.list().getFirst().enabled()).isFalse();
        assertThat(restarted.instructions(development)).doesNotContain("Done means tested").contains("## Stay on the task (DEVELOPMENT)");

        // A later version's words replace the saved ones, and the switch stays where the user left it.
        store.put("agent.skills", store.get("agent.skills").orElseThrow().replace(tested.instructions(), "Older words."));
        assertThat(restarted.list().getFirst()).isEqualTo(new AgentSkill(tested.id(), tested.name(), tested.instructions(), DEVELOPMENT, false));
    }

    /** The user's own instructions, without Shifting's built-in ones. */
    private List<AgentSkill> own()
    {
        return service.list().stream().filter(skill -> !AgentSkillService.builtIn(skill.id())).collect(toImmutableList());
    }

    private List<AgentSkill> shippedThen(AgentSkill... own)
    {
        return ImmutableList.<AgentSkill>builder().addAll(shipped).add(own).build();
    }

    private static AgentTask task(String lane, boolean interactive, AgentPermissionPolicy permission)
    {
        return created(
                TaskId.random(),
                Optional.of("workspace"),
                interactive,
                "Task",
                new AgentLaneId(lane),
                new RepositoryIdentity("owner", "repository"),
                Path.of("/worktree"),
                permission,
                Instant.EPOCH);
    }

    private static AgentReview review(AgentTask task)
    {
        return pullRequestReview("review-" + task.id(), "workspace", "owner/repository", 1, task.id().toString(), Instant.EPOCH);
    }
}
