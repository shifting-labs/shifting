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
package io.github.shiftinglabs.shifting.app.service.rules;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalScope;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.core.domain.RuleRun;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.app.service.rules.TestRuleText.NETWORK_PERMISSION;
import static io.github.shiftinglabs.shifting.app.service.rules.TestRuleText.STORAGE_REVIEW;
import static io.github.shiftinglabs.shifting.core.domain.RuleRun.Verdict.AGREED;
import static io.github.shiftinglabs.shifting.core.domain.RuleRun.Verdict.DISAGREED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestAgentRuleService
{
    private static final Instant SAVED = Instant.parse("2026-11-03T08:00:00Z");
    private static final Instant EDITED = SAVED.plusSeconds(3600);

    private final InMemoryAppSettingsStore store = new InMemoryAppSettingsStore();
    private final InMemoryRuleRunStore runs = new InMemoryRuleRunStore();
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

    @Test
    void activationBindsTheReviewedRevisionAndEveryEditWithdrawsItsAuthority()
    {
        AgentRuleService rules = service(SAVED);
        AgentRuleView draft = rules.add(NETWORK_PERMISSION).getFirst();
        assertThat(rules.authorization(draft.id(), draft.version())).isEmpty();
        AgentRuleView active = rules.activate(draft.id(), draft.version()).getFirst();
        assertThat(active.mode()).isEqualTo(AgentRule.Mode.AUTO);
        assertThat(active.version()).isEqualTo(draft.version() + 1);
        assertThat(service(EDITED).authorization(active.id(), active.version())).hasValueSatisfying(authorization -> {
            assertThat(authorization.ruleId()).isEqualTo(active.id());
            assertThat(authorization.ruleName()).isEqualTo(active.rule().name());
            assertThat(authorization.ruleVersion()).isEqualTo(active.version());
        });
        assertThatThrownBy(() -> rules.activate(draft.id(), draft.version())).hasMessageContaining("rule changed");
        rules.pause(active.id(), true);
        assertThat(rules.authorization(active.id(), active.version())).isEmpty();
        AgentRuleView resumed = rules.pause(active.id(), false).getFirst();
        assertThat(rules.authorization(active.id(), resumed.version())).isPresent();
        AgentRuleView edited = rules.update(active.id(), NETWORK_PERMISSION.replace("selected repository", "current repository")).getFirst();
        assertThat(edited.mode()).isEqualTo(AgentRule.Mode.OBSERVE);
        assertThat(rules.authorization(edited.id(), edited.version())).isEmpty();
        assertThat(edited.recordSince()).isEqualTo(SAVED);
    }

    @Test
    void permissionRulesRequireExactHostsOperationsAndRepositoryAndDoNotLearnAuthority()
    {
        AgentRuleService rules = service(SAVED);
        AgentRuleView draft = rules.add(NETWORK_PERMISSION).getFirst();
        ProviderApprovalScope network = new ProviderApprovalScope(ProviderApprovalScope.Operation.NETWORK_ACCESS, ImmutableList.of("api.github.com"), Optional.empty());
        assertThat(rules.authorizePermission(network, "acme/warehouse")).isEmpty();
        answer(draft.id(), 0, 12, AGREED);
        assertThat(rules.authorizePermission(network, "acme/warehouse")).isEmpty();
        AgentRuleView active = rules.activate(draft.id(), draft.version()).getFirst();
        assertThat(rules.authorizePermission(network, "acme/warehouse")).isPresent();
        assertThat(rules.authorizePermission(network, "acme/other")).isEmpty();
        assertThat(rules.authorizePermission(new ProviderApprovalScope(ProviderApprovalScope.Operation.NETWORK_ACCESS,
                ImmutableList.of("api.github.com", "other.example"), Optional.empty()), "acme/warehouse")).isEmpty();
        assertThat(rules.authorizePermission(new ProviderApprovalScope(ProviderApprovalScope.Operation.NETWORK_ACCESS,
                ImmutableList.of("api.github.com.attacker.example"), Optional.empty()), "acme/warehouse")).isEmpty();
        assertThat(rules.authorizePermission(new ProviderApprovalScope(ProviderApprovalScope.Operation.GITHUB_READ,
                ImmutableList.of("api.github.com"), Optional.of("acme/warehouse")), "acme/warehouse")).isEmpty();
        rules.pause(active.id(), true);
        assertThat(rules.authorizePermission(network, "acme/warehouse")).isEmpty();
    }

    @Test
    void aSavedRuleStartsInObserveWithAnEmptyRecordAndSurvivesARestart()
    {
        AgentRuleView saved = service(SAVED).add(STORAGE_REVIEW).getFirst();

        assertThat(saved.mode()).isEqualTo(AgentRule.Mode.OBSERVE);
        assertThat(saved.paused()).isFalse();
        assertThat(saved.recordSince()).isEqualTo(SAVED);
        assertThat(saved.rule().name()).isEqualTo("Review PRs that touch storage");
        assertThat(service(EDITED).list()).first().isEqualTo(saved);
    }

    @Test
    void builtInRulesStartObservingAtTheFirstReadAndCanBePausedButNotEditedOrRemoved()
    {
        List<AgentRuleView> shipped = service(SAVED).list();
        assertThat(shipped).extracting(view -> view.rule().name())
                .containsExactly("Prepare reviews", "Start on assigned issues", "Merge when ready", "Hand off chores", "Check finished tasks");
        assertThat(shipped).allSatisfy(view -> {
            assertThat(view.builtIn()).isTrue();
            assertThat(view.mode()).isEqualTo(AgentRule.Mode.OBSERVE);
            assertThat(view.paused()).isFalse();
            assertThat(view.recordSince()).isEqualTo(SAVED);
        });

        AgentRuleService later = service(EDITED);
        assertThat(later.list()).isEqualTo(shipped);
        assertThat(later.pause(BuiltInRules.MERGE_WHEN_READY, true)).filteredOn(view -> view.id().equals(BuiltInRules.MERGE_WHEN_READY)).singleElement()
                .satisfies(view -> assertThat(view.paused()).isTrue()).extracting(AgentRuleView::recordSince).isEqualTo(SAVED);
        assertThatThrownBy(() -> later.update(BuiltInRules.PREPARE_REVIEWS, STORAGE_REVIEW)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("text is fixed");
        assertThatThrownBy(() -> later.remove(BuiltInRules.PREPARE_REVIEWS)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("not removed");
        assertThat(later.add(STORAGE_REVIEW)).extracting(AgentRuleView::builtIn).containsExactly(false, true, true, true, true, true);
    }

    @Test
    void handingOffChoresMovesFromWatchToActOnlyByTheUsersClick()
    {
        AgentRuleService rules = service(SAVED);
        rules.list();
        // Its queue card already offers Fix in one click, so a record that agrees never moves it up to Suggest.
        answer(BuiltInRules.HAND_OFF_CHORES, 0, 12, AGREED);
        assertThat(rules.movable()).isEmpty();

        AgentRuleView chores = rules.list().stream().filter(view -> view.id().equals(BuiltInRules.HAND_OFF_CHORES)).findFirst().orElseThrow();
        AgentRuleView active = rules.activate(chores.id(), chores.version()).stream().filter(view -> view.id().equals(chores.id())).findFirst().orElseThrow();
        assertThat(active.mode()).isEqualTo(AgentRule.Mode.AUTO);
        assertThat(rules.authorization(active.id(), active.version())).isPresent();
    }

    @Test
    void checkingFinishedTasksMovesFromWatchToActOnlyByTheUsersClick()
    {
        AgentRuleService rules = service(SAVED);
        rules.list();
        // Sending a task back is the job itself, so an agreeing record never moves it up to Suggest.
        answer(BuiltInRules.CHECK_TASKS, 0, 12, AGREED);
        assertThat(rules.movable()).isEmpty();

        AgentRuleView check = rules.list().stream().filter(view -> view.id().equals(BuiltInRules.CHECK_TASKS)).findFirst().orElseThrow();
        assertThat(check.rule().event()).isEqualTo(RuleDefinition.Event.TASK_READY);
        AgentRuleView active = rules.activate(check.id(), check.version()).stream().filter(view -> view.id().equals(check.id())).findFirst().orElseThrow();
        assertThat(active.mode()).isEqualTo(AgentRule.Mode.AUTO);
        assertThat(rules.authorization(active.id(), active.version())).isPresent();
    }

    @Test
    void aNewShippedTextReplacesTheSavedOneAsAnEditWould()
            throws Exception
    {
        String older = BuiltInRules.current(ImmutableList.of(), SAVED).stream().filter(rule -> rule.id().equals(BuiltInRules.MERGE_WHEN_READY)).findFirst().orElseThrow()
                .text().replace("Merge your pull request", "Merge it");
        store.put("agent.rules", mapper.writeValueAsString(ImmutableList.of(
                new AgentRule(BuiltInRules.MERGE_WHEN_READY, older, AgentRule.Mode.AUTO, false, SAVED, Optional.empty(), 4))));

        AgentRuleView merge = service(EDITED).list().stream().filter(view -> view.id().equals(BuiltInRules.MERGE_WHEN_READY)).findFirst().orElseThrow();
        assertThat(merge.text()).doesNotContain("Merge it");
        // Like the user's own edit, new words keep the record and withdraw an activation, which the user then grants again.
        assertThat(merge.mode()).isEqualTo(AgentRule.Mode.OBSERVE);
        assertThat(merge.version()).isEqualTo(5);
        assertThat(merge.recordSince()).isEqualTo(SAVED);
    }

    @Test
    void aNewNameOrNewInstructionsKeepTheRecordAndAChangedHeaderStartsANewOneInObserve()
            throws Exception
    {
        store.put("agent.rules", mapper.writeValueAsString(ImmutableList.of(new AgentRule("rule-1", STORAGE_REVIEW, AgentRule.Mode.SUGGEST, true, SAVED, Optional.empty(), 0))));
        AgentRuleService later = service(EDITED);

        AgentRuleView renamed = later.update("rule-1", STORAGE_REVIEW.replace("touch storage", "change storage").replace("post nothing", "never post")).getFirst();
        assertThat(renamed.rule().name()).isEqualTo("Review PRs that change storage");
        assertThat(renamed.mode()).isEqualTo(AgentRule.Mode.SUGGEST);
        assertThat(renamed.recordSince()).isEqualTo(SAVED);

        AgentRuleView narrowed = later.update("rule-1", STORAGE_REVIEW.replace(", docs/storage.md", "")).getFirst();
        assertThat(narrowed.mode()).isEqualTo(AgentRule.Mode.OBSERVE);
        assertThat(narrowed.recordSince()).isEqualTo(EDITED);
        assertThat(narrowed.paused()).isTrue();
    }

    @Test
    void pausesRemovesAndRefusesWhatIsNotARule()
    {
        AgentRuleService rules = service(SAVED);
        String id = rules.add(STORAGE_REVIEW).getFirst().id();

        assertThat(rules.pause(id, true).getFirst().paused()).isTrue();
        assertThat(rules.pause(id, false).getFirst().paused()).isFalse();
        assertThatThrownBy(() -> rules.add(STORAGE_REVIEW.replace("does: review", "does: merge")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("not merge");
        assertThatThrownBy(() -> rules.update(id, "not a rule")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rules.pause("missing", true)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Unknown rule");
        assertThat(rules.remove(id)).allMatch(AgentRuleView::builtIn);
        assertThat(rules.list()).noneMatch(rule -> rule.id().equals(id));
    }

    @Test
    void theRecordCountsOnlyRunsSinceItBegan()
    {
        AgentRuleService rules = service(SAVED);
        String id = rules.add(STORAGE_REVIEW).getFirst().id();
        RuleRun before = RuleRun.observed(id, "pr:1:head:1", "acme/warehouse#1", "Before", SAVED.minusSeconds(60)).decide(AGREED);
        RuleRun agreed = RuleRun.observed(id, "pr:2:head:1", "acme/warehouse#2", "Agreed", SAVED.plusSeconds(60)).decide(AGREED);
        RuleRun disagreed = RuleRun.observed(id, "pr:3:head:1", "acme/warehouse#3", "Disagreed", SAVED.plusSeconds(120)).decide(DISAGREED);
        RuleRun pending = RuleRun.observed(id, "pr:4:head:1", "acme/warehouse#4", "Pending", SAVED.plusSeconds(180));
        for (RuleRun run : ImmutableList.of(before, agreed, disagreed, pending)) {
            runs.save(run);
        }

        AgentRuleView view = rules.list().getFirst();
        assertThat(view.runs()).isEqualTo(3);
        assertThat(view.agreed()).isEqualTo(1);
        assertThat(view.disagreed()).isEqualTo(1);
        assertThat(rules.record(id)).containsExactly(pending, disagreed, agreed, before);
        assertThat(rules.record("missing")).isEmpty();
        rules.remove(id);
        assertThat(rules.record(id)).containsExactly(pending, disagreed, agreed, before);
    }

    @Test
    void aRuleMovesUpOnlyWhenItsRecordAllowsAndAsksAgainAfterFiveMoreRunsWhenKeptObserving()
    {
        AgentRuleService rules = service(SAVED);
        String id = rules.add(STORAGE_REVIEW).getFirst().id();
        answer(id, 0, 3, AGREED);
        answer(id, 3, 1, DISAGREED);
        assertThat(rules.movable()).isEmpty();
        assertThatThrownBy(() -> rules.moveUp(id)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("does not let it move up yet");

        answer(id, 4, 1, AGREED);
        AgentRuleView ready = rules.movable().getFirst();
        assertThat(ready.agreed()).isEqualTo(4);
        assertThat(ready.answered()).isEqualTo(5);

        AgentRuleService later = service(SAVED.plusSeconds(3600));
        later.keepObserving(id);
        assertThat(later.movable()).isEmpty();
        answer(id, 3700, 4, AGREED);
        assertThat(later.movable()).isEmpty();
        answer(id, 3704, 1, AGREED);
        assertThat(later.movable()).extracting(AgentRuleView::id).containsExactly(id);
        assertThat(later.moveUp(id).getFirst().mode()).isEqualTo(AgentRule.Mode.SUGGEST);
        assertThat(later.movable()).isEmpty();

        AgentRuleView down = service(SAVED.plusSeconds(7200)).level(id, AgentRuleService.Level.WATCH).getFirst();
        assertThat(down.mode()).isEqualTo(AgentRule.Mode.OBSERVE);
        assertThat(down.recordSince()).isEqualTo(SAVED);
        assertThat(down.keptObserving()).contains(SAVED.plusSeconds(7200));
        assertThat(later.movable()).isEmpty();
    }

    @Test
    void theLevelTheUserPicksPausesResumesAndUnlocksSuggestOnlyOnceItsRecordEarnsIt()
    {
        AgentRuleService rules = service(SAVED);
        String id = rules.add(STORAGE_REVIEW).getFirst().id();
        AgentRuleView watching = rules.list().getFirst();
        assertThat(watching.suggestable()).isFalse();
        assertThatThrownBy(() -> rules.level(id, AgentRuleService.Level.SUGGEST)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not let it suggest yet");

        // Off pauses it where it stands; Watch resumes it without restarting its count.
        assertThat(rules.level(id, AgentRuleService.Level.OFF).getFirst()).satisfies(view -> {
            assertThat(view.paused()).isTrue();
            assertThat(view.mode()).isEqualTo(AgentRule.Mode.OBSERVE);
        });
        answer(id, 0, 4, AGREED);
        assertThat(rules.list().getFirst().answeredSince()).isEqualTo(4);
        assertThat(rules.level(id, AgentRuleService.Level.WATCH).getFirst()).satisfies(view -> {
            assertThat(view.paused()).isFalse();
            assertThat(view.keptObserving()).isEmpty();
        });

        // Five answered, all agreeing: Suggest is the user's to pick, even while paused.
        answer(id, 10, 1, AGREED);
        rules.level(id, AgentRuleService.Level.OFF);
        assertThat(rules.list().getFirst().suggestable()).isTrue();
        assertThat(rules.level(id, AgentRuleService.Level.SUGGEST).getFirst()).satisfies(view -> {
            assertThat(view.mode()).isEqualTo(AgentRule.Mode.SUGGEST);
            assertThat(view.paused()).isFalse();
        });

        // Off on an active rule keeps it from acting; picking a level again resumes it only where it is picked.
        AgentRuleView active = rules.activate(id, rules.list().getFirst().version()).getFirst();
        AgentRuleView off = rules.level(id, AgentRuleService.Level.OFF).getFirst();
        assertThat(off.mode()).isEqualTo(AgentRule.Mode.AUTO);
        assertThat(rules.authorization(id, off.version())).isEmpty();
        assertThat(rules.level(id, AgentRuleService.Level.SUGGEST).getFirst().mode()).isEqualTo(AgentRule.Mode.SUGGEST);
        assertThat(active.mode()).isEqualTo(AgentRule.Mode.AUTO);
    }

    @Test
    void aReviewRuleInSuggestIsOfferedActivationOnceItsSuggestionsWereUsedAsWritten()
            throws Exception
    {
        store.put("agent.rules", mapper.writeValueAsString(ImmutableList.of(
                new AgentRule("rule-1", STORAGE_REVIEW, AgentRule.Mode.SUGGEST, false, SAVED, Optional.empty(), 3),
                new AgentRule("rule-2", NETWORK_PERMISSION, AgentRule.Mode.SUGGEST, false, SAVED, Optional.empty(), 0))));
        AgentRuleService rules = service(SAVED);
        // What it only observed before it moved up says nothing about its own work, and an edited suggestion was not used as written.
        answer("rule-1", 0, 10, AGREED);
        suggest("rule-1", 100, 3, AGREED);
        suggest("rule-1", 103, 1, RuleRun.Verdict.EDITED);
        suggest("rule-2", 100, 10, AGREED);
        assertThat(rules.activatable()).isEmpty();

        suggest("rule-1", 104, 1, AGREED);
        assertThat(rules.activatable()).singleElement().satisfies(offer -> {
            assertThat(offer.rule().id()).isEqualTo("rule-1");
            assertThat(offer.agreed()).isEqualTo(4);
            assertThat(offer.answered()).isEqualTo(5);
            assertThat(offer.latest()).isEqualTo(SAVED.plusSeconds(105));
        });

        // Not now asks again only after five more answered suggestions, and a paused rule is not asked about.
        AgentRuleService later = service(SAVED.plusSeconds(3600));
        later.keepObserving("rule-1");
        assertThat(later.activatable()).isEmpty();
        suggest("rule-1", 3700, 4, AGREED);
        assertThat(later.activatable()).isEmpty();
        suggest("rule-1", 3704, 1, DISAGREED);
        assertThat(later.activatable()).extracting(AgentRuleService.ActivationOffer::answered).containsExactly(5);
        later.pause("rule-1", true);
        assertThat(later.activatable()).isEmpty();
    }

    @Test
    void aRuleThatOnlyActsIsOfferedActivationFromWhatItWatchedAndAMergeOnlyAfterTenInARow()
    {
        AgentRuleService rules = service(SAVED);
        String fix = BuiltInRules.HAND_OFF_CHORES;
        String merge = BuiltInRules.MERGE_WHEN_READY;
        answer(fix, 0, 1, DISAGREED);
        answer(fix, 1, 3, AGREED);
        answer(merge, 0, 1, DISAGREED);
        answer(merge, 1, 9, AGREED);
        assertThat(rules.activatable()).isEmpty();

        answer(fix, 4, 1, AGREED);
        assertThat(rules.activatable()).singleElement().satisfies(offer -> {
            assertThat(offer.rule().id()).isEqualTo(fix);
            assertThat(offer.agreed()).isEqualTo(4);
            assertThat(offer.answered()).isEqualTo(5);
        });
        answer(merge, 10, 1, AGREED);
        assertThat(rules.activatable()).extracting(offer -> offer.rule().id()).containsExactlyInAnyOrder(fix, merge);

        // Not now keeps it watching, and an active rule has nothing left to ask.
        AgentRuleService later = service(SAVED.plusSeconds(3600));
        later.keepObserving(fix);
        assertThat(later.activatable()).extracting(offer -> offer.rule().id()).containsExactly(merge);
        later.activate(merge, later.list().stream().filter(rule -> rule.id().equals(merge)).findFirst().orElseThrow().version());
        assertThat(later.activatable()).isEmpty();
    }

    @Test
    void aRuleWhoseWorkCannotBeSuggestedYetKeepsObserving()
    {
        AgentRuleService rules = service(SAVED);
        String id = rules.add(STORAGE_REVIEW.replace("does: review", "does: task")).getFirst().id();
        answer(id, 0, 10, AGREED);
        assertThat(rules.movable()).isEmpty();
        assertThat(rules.activatable()).isEmpty();
    }

    @Test
    void dismissingASuggestionDisagreesWithItOnce()
    {
        AgentRuleService rules = service(SAVED);
        String id = rules.add(STORAGE_REVIEW).getFirst().id();
        runs.save(RuleRun.suggested(id, "pr:7:head:1", "acme/warehouse#7", "Fix the flaky test", SAVED.plusSeconds(60)).started("review:review-1"));
        runs.save(RuleRun.observed(id, "pr:8:head:1", "acme/warehouse#8", "Add a cache", SAVED.plusSeconds(60)));

        rules.dismiss(id, "pr:7:head:1");
        assertThat(rules.record(id)).filteredOn(RuleRun::suggestion).singleElement().extracting(RuleRun::verdict).isEqualTo(DISAGREED);
        assertThatThrownBy(() -> rules.dismiss(id, "pr:7:head:1")).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("waiting for you");
        assertThatThrownBy(() -> rules.dismiss(id, "pr:8:head:1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rules.dismiss(id, "pr:9:head:1")).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Unknown run");
    }

    @Test
    void savingARuleChangesTheRevision()
    {
        AgentRuleService rules = service(SAVED);
        // The first read saves the built-in rules.
        rules.list();
        long before = rules.revision();
        String id = rules.add(STORAGE_REVIEW).getFirst().id();
        rules.pause(id, true);
        assertThat(rules.revision()).isEqualTo(before + 2);
    }

    /** Saves {@code count} answered runs of the rule, a second apart, from {@code fromSecond} seconds after it was saved. */
    private void suggest(String id, int fromSecond, int count, RuleRun.Verdict verdict)
    {
        for (int i = 0; i < count; i++) {
            int second = fromSecond + i + 1;
            runs.save(RuleRun.suggested(id, "pr:" + second + ":head:2", "acme/warehouse#" + second, "Change " + second, SAVED.plusSeconds(second)).decide(verdict));
        }
    }

    private void answer(String id, int fromSecond, int count, RuleRun.Verdict verdict)
    {
        for (int i = 0; i < count; i++) {
            int second = fromSecond + i + 1;
            runs.save(RuleRun.observed(id, "pr:" + second + ":head:1", "acme/warehouse#" + second, "Change " + second, SAVED.plusSeconds(second)).decide(verdict));
        }
    }

    @Test
    void keepsAtMostFiftyRules()
    {
        AgentRuleService rules = service(SAVED);
        for (int i = 0; i < 50; i++) {
            rules.add(STORAGE_REVIEW);
        }
        assertThatThrownBy(() -> rules.add(STORAGE_REVIEW)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("At most 50 rules");
    }

    private AgentRuleService service(Instant now)
    {
        return new AgentRuleService(store, runs, mapper, Clock.fixed(now, ZoneOffset.UTC));
    }
}
