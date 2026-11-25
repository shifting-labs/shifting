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
package com.bytequay.app.assistant;

import com.bytequay.agent.core.AgentTask;
import com.bytequay.agent.core.AgentTaskDefaults;
import com.bytequay.agent.core.RepositoryIdentity;
import com.bytequay.agent.core.TaskId;
import com.bytequay.agent.core.store.AgentTaskStore;
import com.bytequay.agent.spi.AgentLaneId;
import com.bytequay.agent.spi.AgentPermissionPolicy;
import com.bytequay.app.service.InMemoryAppSettingsStore;
import com.bytequay.app.service.rules.AgentRuleService;
import com.bytequay.app.service.rules.InMemoryRuleRunStore;
import com.bytequay.app.workspace.TaskPullRequestOwnership;
import com.bytequay.core.domain.DelegatedPick;
import com.bytequay.core.domain.RuleAuthorization;
import com.bytequay.core.domain.RuleRun;
import com.bytequay.core.store.DelegatedPickStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;

import static com.bytequay.agent.core.AgentTaskFixtures.created;
import static org.assertj.core.api.Assertions.assertThat;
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
    private final AssistantFinished finished = new AssistantFinished(picks, tasks, ownership, rules, CLOCK);

    @Test
    void listsTheCardsDecideForMeAnsweredAndTheWorkRulesDidNewestFirst()
    {
        AgentTask task = created(TaskId.random(), Optional.of("workspace"), true, "Rename the retry setting", new AgentLaneId("codex"),
                new RepositoryIdentity("owner", "repo"), Path.of("/tmp/finished-worktree"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);
        when(tasks.find(task.id())).thenReturn(Optional.of(task));
        when(ownership.linkedPullRequest(any())).thenReturn(Optional.empty());
        when(picks.listAfter(NOW.minus(Duration.ofDays(1)))).thenReturn(ImmutableList.of(
                pick("approval-push", task, DelegatedPick.Kind.PUSH, DelegatedPick.Pick.ALLOW, ImmutableMap.of(), true, false, hoursAgo(3)),
                pick("question:turn-1", task, DelegatedPick.Kind.GO_ON, DelegatedPick.Pick.ANSWER, ImmutableMap.of("Go on?", "Rebase onto the fix"), true, true, hoursAgo(1)),
                // Only shown on its card, so the user answered it.
                pick("approval-choice", task, DelegatedPick.Kind.CHOICE, DelegatedPick.Pick.ANSWER, ImmutableMap.of("Which way?", "Per connection"), false, false, hoursAgo(2))));
        RuleAuthorization merge = new RuleAuthorization("builtin-merge-when-ready", "Merge when ready", 2);
        runs.save(RuleRun.automatic(merge, "pr:7:ready:abc", "owner/repo#4021", "Cache block reads", hoursAgo(5)).started("pr:7").finished(RuleRun.Outcome.MERGED));
        runs.save(RuleRun.suggested("builtin-assigned-issues", "issue:9:github.com", "owner/repo#9", "Importer crashes on empty files", hoursAgo(4)).started("task:t-9"));
        // What a rule only watched, an action still waiting, and anything older than a day did nothing in the last day.
        runs.save(RuleRun.observed("builtin-prepare-reviews", "pr:8:requested:0", "owner/repo#4022", "Split the storage writer", hoursAgo(2)));
        runs.save(RuleRun.automatic(merge, "pr:6:ready:def", "owner/repo#4023", "Retry flaky uploads", hoursAgo(2)).started("pr:6").finished(RuleRun.Outcome.WAITING));
        runs.save(RuleRun.automatic(merge, "pr:5:ready:fed", "owner/repo#4020", "Drop the old cache", NOW.minus(Duration.ofHours(30))).started("pr:5")
                .finished(RuleRun.Outcome.MERGED));

        assertThat(finished.lastDay()).extracting(AssistantFinished.Item::rule, AssistantFinished.Item::level, AssistantFinished.Item::did,
                AssistantFinished.Item::what, AssistantFinished.Item::decided, AssistantFinished.Item::wrong).containsExactly(
                tuple("Decide for me", "Act", "Answered “Rebase onto the fix”", "Rename the retry setting", true, true),
                tuple("Decide for me", "Act", "Allowed the push", "Rename the retry setting", true, false),
                tuple("Start on assigned issues", "Suggest", "Started a task", "Importer crashes on empty files", false, false),
                tuple("Merge when ready", "Act", "Merged", "Cache block reads", false, false));
        assertThat(finished.lastDay().get(1)).satisfies(push -> {
            assertThat(push.id()).isEqualTo("approval-push");
            assertThat(push.because()).contains("You asked to push once the tests pass.");
            assertThat(push.key()).isEmpty();
        });
        assertThat(finished.lastDay().get(3).key()).contains("owner/repo#4021");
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
