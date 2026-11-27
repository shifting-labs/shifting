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
package io.github.shiftinglabs.shifting.app.assistant;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.app.assistant.AssistantFinished.Kind;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.app.service.rules.AgentRuleService;
import io.github.shiftinglabs.shifting.app.service.rules.InMemoryRuleRunStore;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.core.domain.DelegatedPick;
import io.github.shiftinglabs.shifting.core.domain.RuleAuthorization;
import io.github.shiftinglabs.shifting.core.domain.RuleRun;
import io.github.shiftinglabs.shifting.core.store.DelegatedPickStore;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestAssistantFinished
{
    private static final Instant NOW = Instant.parse("2026-11-25T09:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private final DelegatedPickStore picks = mock(DelegatedPickStore.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final TaskPullRequestOwnership ownership = mock(TaskPullRequestOwnership.class);
    private final InMemoryRuleRunStore runs = new InMemoryRuleRunStore();
    private final AgentRuleService rules = new AgentRuleService(new InMemoryAppSettingsStore(), runs, new ObjectMapper().findAndRegisterModules(), CLOCK);
    private final AssistantDecisions decisions = mock(AssistantDecisions.class);
    private final AssistantFinished finished = new AssistantFinished(picks, tasks, ownership, rules, new AssistantSettings(new InMemoryAppSettingsStore(), new ObjectMapper()),
            decisions, CLOCK);

    @Test
    void listsWhatDecideForMeAndTheRulesDidNewestFirst()
    {
        AgentTask task = created(TaskId.random(), Optional.of("workspace"), true, "Rename the retry setting", new AgentLaneId("codex"),
                new RepositoryIdentity("owner", "repo"), Path.of("/tmp/finished-worktree"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);
        when(tasks.find(task.id())).thenReturn(Optional.of(task));
        when(ownership.linkedPullRequest(any())).thenReturn(Optional.empty());
        // The user takes six minutes to allow a push themselves, and never answered a question to go on.
        when(decisions.answerTimes()).thenReturn(ImmutableMap.of(DelegatedPick.Kind.PUSH, Duration.ofMinutes(6)));
        when(picks.listAfter(NOW.minus(Duration.ofDays(1)))).thenReturn(ImmutableList.of(
                pick("approval-push", task, DelegatedPick.Kind.PUSH, DelegatedPick.Pick.ALLOW, ImmutableMap.of(), true, false, hoursAgo(3)),
                pick("question:turn-1", task, DelegatedPick.Kind.GO_ON, DelegatedPick.Pick.ANSWER, ImmutableMap.of("Go on?", "Rebase onto the fix"), true, true, hoursAgo(1)),
                // Shown on its card, where the user answered; and only kept, where its kind watches.
                pick("approval-choice", task, DelegatedPick.Kind.CHOICE, DelegatedPick.Pick.ANSWER, ImmutableMap.of("Which way?", "Per connection"), false, false, hoursAgo(2)),
                pick("approval-command", task, DelegatedPick.Kind.COMMAND, DelegatedPick.Pick.ALLOW, ImmutableMap.of(), false, false, hoursAgo(6))));
        RuleAuthorization merge = new RuleAuthorization("builtin-merge-when-ready", "Merge when ready", 2);
        runs.save(RuleRun.automatic(merge, "pr:7:ready:abc", "owner/repo#4021", "Cache block reads", hoursAgo(5)).started("pr:7").finished(RuleRun.Outcome.MERGED));
        runs.save(RuleRun.suggested("builtin-assigned-issues", "issue:9:github.com", "owner/repo#9", "Importer crashes on empty files", hoursAgo(4)).started("task:t-9"));
        // A watching rule's record, an action still waiting, and one older than the day.
        runs.save(RuleRun.observed("builtin-prepare-reviews", "pr:8:requested:0", "owner/repo#4022", "Split the storage writer", hoursAgo(2)));
        runs.save(RuleRun.automatic(merge, "pr:6:ready:def", "owner/repo#4023", "Retry flaky uploads", hoursAgo(2)).started("pr:6").finished(RuleRun.Outcome.WAITING));
        runs.save(RuleRun.automatic(merge, "pr:5:ready:fed", "owner/repo#4020", "Drop the old cache", NOW.minus(Duration.ofHours(30))).started("pr:5")
                .finished(RuleRun.Outcome.MERGED));

        List<AssistantFinished.Item> day = finished.within(1);
        assertThat(day).extracting(AssistantFinished.Item::kind, AssistantFinished.Item::rule, AssistantFinished.Item::level, AssistantFinished.Item::did,
                AssistantFinished.Item::what, AssistantFinished.Item::decided, AssistantFinished.Item::wrong).containsExactly(
                tuple(Kind.DONE, "Decide for me", "Act", "Answered “Rebase onto the fix”", "Rename the retry setting", true, true),
                tuple(Kind.SUGGESTED, "Decide for me", "Suggest", "Picked “Per connection”", "Rename the retry setting", false, false),
                tuple(Kind.WATCHED, "Prepare reviews", "Watch", "Would have prepared a review", "Split the storage writer", false, false),
                tuple(Kind.DONE, "Decide for me", "Act", "Allowed the push", "Rename the retry setting", true, false),
                tuple(Kind.PREPARED, "Start on assigned issues", "Suggest", "Started a task", "Importer crashes on empty files", false, false),
                tuple(Kind.DONE, "Merge when ready", "Act", "Merged", "Cache block reads", false, false),
                tuple(Kind.WATCHED, "Decide for me", "Watch", "Would have allowed it", "Rename the retry setting", false, false));
        assertThat(day.get(3)).satisfies(push -> {
            assertThat(push.id()).isEqualTo("approval-push");
            assertThat(push.because()).contains("You asked to push once the tests pass.");
            assertThat(push.key()).isEmpty();
        });
        assertThat(day.get(3).waitRemovedSeconds()).hasValue(360);
        assertThat(day.get(0).waitRemovedSeconds()).isEmpty();
        assertThat(day.get(2).answer()).contains("Not yet");
        assertThat(day.get(4).answer()).contains("Waiting for you");
        assertThat(day.get(5).key()).contains("owner/repo#4021");
    }

    @Test
    void handingOffAChoreSaysSoAtEachLevel()
    {
        when(picks.listAfter(any())).thenReturn(ImmutableList.of());
        RuleAuthorization chores = new RuleAuthorization("builtin-hand-off-chores", "Hand off chores", 2);
        runs.save(RuleRun.observed("builtin-hand-off-chores", "pr:8:chore:conflict:0", "owner/repo#4022", "Split the storage writer", hoursAgo(2)));
        runs.save(RuleRun.automatic(chores, "pr:7:rule:2:chore:failing:0", "owner/repo#4021", "Cache block reads", hoursAgo(1)).started("fix:t-7")
                .finished(RuleRun.Outcome.STARTED));

        assertThat(finished.within(1)).extracting(AssistantFinished.Item::kind, AssistantFinished.Item::rule, AssistantFinished.Item::did).containsExactly(
                tuple(Kind.DONE, "Hand off chores", "Handed off the chore"),
                tuple(Kind.WATCHED, "Hand off chores", "Would have handed off the chore"));
    }

    @Test
    void aRunThatOnlyWatchedWhereTheUserIsGrowingSaysWhy()
    {
        when(picks.listAfter(any())).thenReturn(ImmutableList.of());
        runs.save(RuleRun.observed("builtin-prepare-reviews", "pr:8:requested:0", "owner/repo#4022", "Split the storage writer", hoursAgo(2))
                .skip("You’re growing in plugin/storage (Contributor, rising), so it only watched"));

        assertThat(finished.within(1)).singleElement().satisfies(item -> {
            assertThat(item.kind()).isEqualTo(Kind.WATCHED);
            assertThat(item.did()).isEqualTo("Would have prepared a review");
            assertThat(item.because()).contains("You’re growing in plugin/storage (Contributor, rising), so it only watched");
        });
    }

    @Test
    void readsUpToAWeek()
    {
        when(picks.listAfter(any())).thenReturn(ImmutableList.of());
        RuleAuthorization merge = new RuleAuthorization("builtin-merge-when-ready", "Merge when ready", 2);
        runs.save(RuleRun.automatic(merge, "pr:5:ready:fed", "owner/repo#4020", "Drop the old cache", NOW.minus(Duration.ofHours(30))).started("pr:5")
                .finished(RuleRun.Outcome.MERGED));

        assertThat(finished.within(1)).isEmpty();
        assertThat(finished.within(7)).extracting(AssistantFinished.Item::what).containsExactly("Drop the old cache");
        assertThatThrownBy(() -> finished.within(8)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> finished.within(0)).isInstanceOf(IllegalArgumentException.class);
    }

    private static DelegatedPick pick(String id, AgentTask task, DelegatedPick.Kind kind, DelegatedPick.Pick pick, Map<String, String> answers, boolean acted,
            boolean wrong, Instant at)
    {
        return new DelegatedPick(id, task.id().toString(), kind, pick, answers, "You asked to push once the tests pass.", true, acted, wrong, at);
    }

    private static Instant hoursAgo(int hours)
    {
        return NOW.minus(Duration.ofHours(hours));
    }
}
