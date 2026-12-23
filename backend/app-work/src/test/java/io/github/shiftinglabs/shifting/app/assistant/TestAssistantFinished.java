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
import io.github.shiftinglabs.shifting.agent.core.AgentMetrics;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentTurnOrigin;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.QueuedInputStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultReport;
import io.github.shiftinglabs.shifting.agent.spi.ProviderTurnRef;
import io.github.shiftinglabs.shifting.app.assistant.AssistantFinished.Did;
import io.github.shiftinglabs.shifting.app.assistant.AssistantFinished.Quiet;
import io.github.shiftinglabs.shifting.app.assistant.AssistantFinished.Step;
import io.github.shiftinglabs.shifting.app.notices.ToldTasks;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.app.service.rules.AgentRuleService;
import io.github.shiftinglabs.shifting.app.service.rules.InMemoryRuleRunStore;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.AssistantAssessment;
import io.github.shiftinglabs.shifting.core.domain.AssistantReport;
import io.github.shiftinglabs.shifting.core.domain.DelegatedPick;
import io.github.shiftinglabs.shifting.core.domain.EventRead;
import io.github.shiftinglabs.shifting.core.domain.RuleAuthorization;
import io.github.shiftinglabs.shifting.core.domain.RuleRun;
import io.github.shiftinglabs.shifting.core.store.AssistantFollowStore;
import io.github.shiftinglabs.shifting.core.store.DelegatedPickStore;
import io.github.shiftinglabs.shifting.core.store.EventReadStore;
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
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestAssistantFinished
{
    private static final Instant NOW = Instant.parse("2026-11-25T09:00:00Z");
    private static final Instant WEEK_AGO = NOW.minus(Duration.ofDays(7));
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final AgentTurnSettings SETTINGS = new AgentTurnSettings(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Duration.ZERO,
            ImmutableList.of(), Optional.empty(), Optional.empty());

    private final DelegatedPickStore picks = mock(DelegatedPickStore.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final InMemoryRuleRunStore runs = new InMemoryRuleRunStore();
    private final AgentRuleService rules = new AgentRuleService(new InMemoryAppSettingsStore(), runs, new ObjectMapper().findAndRegisterModules(), CLOCK);
    private final AssistantDecisions decisions = mock(AssistantDecisions.class);
    private final AssistantFollowStore follows = mock(AssistantFollowStore.class);
    private final EventReadStore updates = mock(EventReadStore.class);
    private final AssistantRows rows = mock(AssistantRows.class);
    private final AssistantSettings settings = new AssistantSettings(new InMemoryAppSettingsStore(), new ObjectMapper());
    private final InMemoryAppSettingsStore marks = new InMemoryAppSettingsStore();
    private final ToldTasks toldTasks = new ToldTasks(marks, tasks, follows, CLOCK);
    private final AssistantFinished finished = new AssistantFinished(picks, tasks, turns, mock(QueuedInputStore.class), mock(TaskPullRequestOwnership.class), rules, decisions,
            follows, updates, rows, settings, toldTasks, CLOCK);

    @Test
    void listsWhatDecideForMeAndTheRulesDidNewestFirst()
    {
        AgentTask task = task("Rename the retry setting");
        // The user takes six minutes to allow a push themselves, and never answered a question to go on.
        when(decisions.answerTimes()).thenReturn(ImmutableMap.of(DelegatedPick.Kind.PUSH, Duration.ofMinutes(6)));
        when(picks.listAfter(WEEK_AGO)).thenReturn(ImmutableList.of(
                pick("approval-push", task, DelegatedPick.Kind.PUSH, DelegatedPick.Pick.ALLOW, ImmutableMap.of(), true, false, hoursAgo(3)),
                pick("question:turn-1", task, DelegatedPick.Kind.GO_ON, DelegatedPick.Pick.ANSWER, ImmutableMap.of("Go on?", "Rebase onto the fix"), true, true, hoursAgo(1)),
                // Picks it only showed on a card or kept where its kind watches are left out.
                pick("approval-choice", task, DelegatedPick.Kind.CHOICE, DelegatedPick.Pick.ANSWER, ImmutableMap.of("Which way?", "Per connection"), false, false, hoursAgo(2)),
                pick("approval-command", task, DelegatedPick.Kind.COMMAND, DelegatedPick.Pick.ALLOW, ImmutableMap.of(), false, false, hoursAgo(6))));
        RuleAuthorization merge = new RuleAuthorization("builtin-merge-when-ready", "Merge when ready", 2);
        runs.save(RuleRun.automatic(merge, "pr:7:rule:2:ready:abc", "owner/repo#4021", "Cache block reads", hoursAgo(5)).started("pr:7").finished(RuleRun.Outcome.MERGED));
        runs.save(RuleRun.suggested("builtin-assigned-issues", "issue:9:github.com", "owner/repo#9", "Importer crashes on empty files", hoursAgo(4)).started("task:t-9"));
        runs.save(RuleRun.automatic(merge, "pr:5:rule:2:ready:fed", "owner/repo#4020", "Drop the old cache", hoursAgo(30)).started("pr:5").finished(RuleRun.Outcome.MERGED));
        // Left out: a watching rule's record, an action still waiting, one that failed and has its own card, and one older than the week.
        runs.save(RuleRun.observed("builtin-prepare-reviews", "pr:8:requested:0", "owner/repo#4022", "Split the storage writer", hoursAgo(2)));
        runs.save(RuleRun.automatic(merge, "pr:6:rule:2:ready:def", "owner/repo#4023", "Retry flaky uploads", hoursAgo(2)).started("pr:6").finished(RuleRun.Outcome.WAITING));
        runs.save(RuleRun.automatic(merge, "pr:3:rule:2:ready:eee", "owner/repo#4024", "Bump the parser", hoursAgo(2)).started("pr:3").finished(RuleRun.Outcome.FAILED));
        runs.save(RuleRun.automatic(merge, "pr:4:rule:2:ready:bed", "owner/repo#4019", "Name the cache", hoursAgo(200)).started("pr:4").finished(RuleRun.Outcome.MERGED));
        AssistantRow pull = pull("pr:owner/repo#4021", 7, "Cache block reads");
        when(rows.titles(any())).thenReturn(ImmutableMap.of("pr:owner/repo#4021", pull));

        List<Did> did = finished.lastWeek().did();
        assertThat(did).extracting(Did::title, Did::key, Did::why, Did::rule, Did::level, Did::decided, Did::wrong).containsExactly(
                tuple("Rename the retry setting", "owner/repo", "Answered “Rebase onto the fix”. You asked to push once the tests pass.", "Decide for me", "Act", true, true),
                tuple("Rename the retry setting", "owner/repo", "Allowed the push. You asked to push once the tests pass.", "Decide for me", "Act", true, false),
                tuple("Importer crashes on empty files", "owner/repo#9", "Started a task. It waits for you to check it.", "Start on assigned issues", "Suggest", false, false),
                tuple("Cache block reads", "owner/repo#4021", "Merged it.", "Merge when ready", "Act", false, false),
                tuple("Drop the old cache", "owner/repo#4020", "Merged it.", "Merge when ready", "Act", false, false));
        assertThat(did.get(1)).satisfies(push -> {
            assertThat(push.id()).isEqualTo("approval-push");
            assertThat(push.steps()).containsExactly(new Step(hoursAgo(3), "Allowed the push"));
            assertThat(push.waitRemovedSeconds()).hasValue(360);
        });
        assertThat(did.get(0).waitRemovedSeconds()).isEmpty();
        // A merge opens its pull request, and nothing where Shifting no longer has it.
        assertThat(did.get(3).target()).contains(pull.target());
        assertThat(did.get(4).target()).isEmpty();
    }

    @Test
    void offersToTakeBackOnlyWhatARuleStillDoesByItself()
    {
        RuleAuthorization merge = new RuleAuthorization("builtin-merge-when-ready", "Merge when ready", 2);
        runs.save(RuleRun.automatic(merge, "pr:7:rule:2:ready:abc", "owner/repo#4021", "Cache block reads", hoursAgo(5)).started("pr:7").finished(RuleRun.Outcome.MERGED));
        assertThat(finished.lastWeek().did()).singleElement().extracting(Did::acts).isEqualTo(Optional.empty());

        rules.activate("builtin-merge-when-ready", rules.list().stream().filter(rule -> rule.id().equals("builtin-merge-when-ready")).findFirst().orElseThrow().version());
        assertThat(finished.lastWeek().did()).singleElement().extracting(Did::acts).isEqualTo(Optional.of("builtin-merge-when-ready"));
    }

    @Test
    void joinsAHandedOffChoreWithWhatCameOfIt()
    {
        AgentTask task = task("Cache block reads");
        RuleAuthorization chores = new RuleAuthorization("builtin-hand-off-chores", "Hand off chores", 2);
        String key = "pr:7:rule:2:chore:failing:0";
        runs.save(RuleRun.observed("builtin-hand-off-chores", "pr:8:chore:conflict:0", "owner/repo#4022", "Split the storage writer", hoursAgo(2)));
        runs.save(RuleRun.automatic(chores, key, "owner/repo#4021", "Cache block reads", hoursAgo(3)).started("fix:" + task.id()).finished(RuleRun.Outcome.STARTED));

        // Until the task ends that turn, the row says what was sent.
        assertThat(finished.lastWeek().did()).singleElement().satisfies(sent -> {
            assertThat(sent.why()).isEqualTo("Sent its failed check to the task.");
            assertThat(sent.steps()).extracting(Step::text).containsExactly("A check failed on your last push", "The Assistant asked the task to fix it");
            assertThat(sent.target()).contains(AgendaTarget.of(AgendaTarget.Kind.TASK, "workspace", task.id().toString()));
        });

        // Shifting's own step after the turn, which commits it, is what ends: its finish is the chore's.
        AgentTurn asked = ended(task, hoursAgo(3).plusSeconds(60), hoursAgo(2));
        AgentTurn commit = followup(task, DevelopmentTurnOrigin.Kind.AUTO_COMMIT, asked.id(), hoursAgo(2), hoursAgo(1));
        when(turns.findByIdempotencyKey(task.id(), "rule:builtin-hand-off-chores:" + key)).thenReturn(Optional.of(asked));
        AssistantAssessment read = quiet(task, commit, "The fix is pushed and its checks pass.");
        when(follows.assessments(task.id().toString())).thenReturn(ImmutableList.of(read));

        AssistantFinished.Week week = finished.lastWeek();
        assertThat(week.did()).singleElement().satisfies(fixed -> {
            assertThat(fixed.why()).isEqualTo("Sent its failed check to the task. The fix is pushed and its checks pass.");
            assertThat(fixed.steps()).containsExactly(new Step(hoursAgo(3), "A check failed on your last push"),
                    new Step(hoursAgo(3).plusSeconds(60), "The Assistant asked the task to fix it"), new Step(hoursAgo(1), "The fix is pushed and its checks pass"));
            assertThat(fixed.at()).isEqualTo(hoursAgo(1));
        });
        // One thing happened, so the same finish is not listed again.
        assertThat(week.quiet()).isEmpty();
    }

    @Test
    void saysATaskWasSentBackWithTheRulesItBreaksButNotThatOneWasGood()
    {
        AgentTask task = task("Cache block reads");
        RuleAuthorization check = new RuleAuthorization("builtin-check-tasks", "Check finished tasks", 2);
        runs.save(RuleRun.automatic(check, "task:t-8:rule:2:turn-8", "owner/repo", "Retry uploads", hoursAgo(2)).skip("Good by your rules"));
        runs.save(RuleRun.automatic(check, "task:" + task.id() + ":rule:2:turn-7", "owner/repo", "Cache block reads", hoursAgo(1)).started("check:" + task.id())
                .finished(RuleRun.Outcome.STARTED));

        assertThat(finished.lastWeek().did()).extracting(Did::rule, Did::why, Did::title)
                .containsExactly(tuple("Check finished tasks", "Sent it back with the rules it breaks.", "Cache block reads"));
    }

    @Test
    void listsTheNewestFinishOfEachTaskThatStayedQuiet()
    {
        AgentTask quiet = task("Retry uploads");
        AgentTurn earlier = ended(quiet, hoursAgo(9), hoursAgo(8));
        AgentTurn newest = ended(quiet, hoursAgo(4), hoursAgo(3));
        when(follows.assessments(quiet.id().toString())).thenReturn(ImmutableList.of(quiet(quiet, earlier, "Nothing changed."),
                quiet(quiet, newest, "Every test passed, and nothing is left for you.")));
        // A finish whose first read asked the user is not one it kept quiet, though a later read settled it.
        AgentTask asked = task("Split the storage writer");
        AgentTurn question = ended(asked, hoursAgo(4), hoursAgo(3));
        AssistantAssessment settled = quiet(asked, question, "You already chose.");
        when(follows.assessments(asked.id().toString())).thenReturn(ImmutableList.of(settled, new AssistantAssessment("asked", Optional.empty(), asked.id().toString(),
                "fingerprint", hoursAgo(3), "Result ready", settled.report(), "", true, false, AssistantAssessment.State.PUBLISHED)));
        // A pull request it opened tells the user itself, and a finish from before the week is over.
        AgentTask opened = task("Name the cache");
        AgentTurn draft = followup(opened, DevelopmentTurnOrigin.Kind.CREATE_DRAFT_PR, TurnId.random(), hoursAgo(4), hoursAgo(3));
        when(follows.assessments(opened.id().toString())).thenReturn(ImmutableList.of(quiet(opened, draft, "It is a draft.")));
        AgentTask old = task("Bump the parser");
        AssistantAssessment before = quiet(old, ended(old, hoursAgo(201), hoursAgo(200)), "Nothing changed.");
        when(follows.assessments(old.id().toString())).thenReturn(ImmutableList.of(before));
        when(tasks.listLive()).thenReturn(ImmutableList.of(quiet, asked, opened, old));

        assertThat(finished.lastWeek().quiet()).containsExactly(new Quiet("task:" + quiet.id(), "Retry uploads", "owner/repo", Optional.empty(),
                "Every test passed, and nothing is left for you.", "It ran the tests.", ImmutableList.of("Unit tests pass"), ImmutableList.of("Not run on Windows"), hoursAgo(3),
                AgendaTarget.of(AgendaTarget.Kind.TASK, "workspace", quiet.id().toString()), false, false));

        // Asked to be told the next time, the row says so; the finish they then hear about is no longer one that stayed quiet.
        toldTasks.change(quiet.id(), true);
        assertThat(finished.lastWeek().quiet()).singleElement().extracting(Quiet::told).isEqualTo(true);
        marks.put("assistant.tell-me:" + quiet.id(), String.valueOf(hoursAgo(5).toEpochMilli()));
        assertThat(finished.lastWeek().quiet()).isEmpty();
        toldTasks.change(quiet.id(), false);
        assertThat(finished.lastWeek().quiet()).singleElement().extracting(Quiet::told).isEqualTo(false);

        // With quiet finishes off every finish told them.
        settings.save(new AssistantPermissions(false, false, false, true, true, true, true, false));
        assertThat(finished.lastWeek().quiet()).isEmpty();
    }

    @Test
    void listsUpdatesThatAskedNothingAndSaysWhichOnlyBotsWrote()
    {
        AssistantRow thanked = pull("pr:owner/repo#4021", 7, "Cache block reads");
        AssistantRow automated = pull("pr:owner/repo#4022", 8, "Split the storage writer");
        when(rows.titles(any())).thenReturn(ImmutableMap.of(thanked.ref(), thanked, automated.ref(), automated));
        when(updates.findAfter(WEEK_AGO)).thenReturn(ImmutableList.of(
                update(automated.ref(), hoursAgo(5), false, "Only automated comments; nothing is asked of you."),
                update(thanked.ref(), hoursAgo(2), false, "Only thanks; nothing is asked of you."),
                // Left out: one that needs the user has its card, and one on a pull request Shifting no longer has opens nothing.
                update(thanked.ref(), hoursAgo(1), true, "It asks you to rebase."),
                update("pr:owner/repo#1", hoursAgo(1), false, "Only thanks; nothing is asked of you.")));

        assertThat(finished.lastWeek().quiet()).extracting(Quiet::id, Quiet::title, Quiet::key, Quiet::state, Quiet::why, Quiet::bots, Quiet::at, Quiet::target).containsExactly(
                tuple(thanked.ref(), "Cache block reads", "owner/repo#4021", Optional.of("open"), "Only thanks; nothing is asked of you.", false, hoursAgo(2), thanked.target()),
                tuple(automated.ref(), "Split the storage writer", "owner/repo#4022", Optional.of("open"), "Only automated comments; nothing is asked of you.", true, hoursAgo(5),
                        automated.target()));
    }

    @Test
    void countsWordsOlderThanTheWeekFromTheirFirstRead()
    {
        AssistantRow opened = pull("pr:owner/repo#4021", 7, "Cache block reads");
        when(rows.titles(any())).thenReturn(ImmutableMap.of(opened.ref(), opened));
        when(updates.findAfter(WEEK_AGO)).thenReturn(ImmutableList.of(new EventRead(opened.ref(), WEEK_AGO.minus(Duration.ofDays(14)), hoursAgo(1), false,
                "sam assigned it to you.", "Nothing is asked of you yet.", ImmutableList.of(), 1, Optional.empty())));

        assertThat(finished.lastWeek().quiet()).extracting(Quiet::at).containsExactly(hoursAgo(1));
    }

    private AgentTask task(String title)
    {
        AgentTask task = created(TaskId.random(), Optional.of("workspace"), true, title, new AgentLaneId("codex"), new RepositoryIdentity("owner", "repo"),
                Path.of("/tmp/finished-worktree"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW.minus(Duration.ofDays(30)));
        when(tasks.find(task.id())).thenReturn(Optional.of(task));
        when(tasks.listLive()).thenReturn(ImmutableList.of(task));
        return task;
    }

    private AgentTurn ended(AgentTask task, Instant from, Instant at)
    {
        return ended(AgentTurn.accepted(TurnId.random(), task.id(), "input-" + from, SETTINGS, from), at);
    }

    /** A turn Shifting ran after the user's, ready. */
    private AgentTurn followup(AgentTask task, DevelopmentTurnOrigin.Kind kind, TurnId parent, Instant from, Instant at)
    {
        return ended(AgentTurn.accepted(TurnId.random(), task.id(), kind + "-" + from, SETTINGS, from).withDevelopmentOrigin(new DevelopmentTurnOrigin(kind, parent)), at);
    }

    private AgentTurn ended(AgentTurn accepted, Instant at)
    {
        AgentTurn turn = accepted.markDeliveryStarted(accepted.createdAt()).running(new ProviderTurnRef("provider-" + accepted.id()), Optional.empty())
                .withDevelopmentResult(new DevelopmentResultReport(true, Optional.of("Done."))).finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), at);
        when(turns.find(turn.id())).thenReturn(Optional.of(turn));
        return turn;
    }

    private static AssistantAssessment quiet(AgentTask task, AgentTurn turn, String why)
    {
        AssistantReport report = new AssistantReport(AssistantReport.State.RESULT_READY, "finished:" + turn.id(),
                AgendaTarget.of(AgendaTarget.Kind.TASK, "workspace", task.id().toString()), Optional.of(turn.id().toString()), Optional.empty(), ImmutableList.of(),
                ImmutableList.of(), Optional.empty()).assessed("It ran the tests.").checking(ImmutableList.of("Unit tests pass"), ImmutableList.of("Not run on Windows"))
                .delivered(AssistantReport.Delivery.PASSIVE, why);
        return new AssistantAssessment("read:" + turn.id(), Optional.empty(), task.id().toString(), "fingerprint", turn.endedAt().orElseThrow().plusSeconds(20), "Result ready",
                report, "", true, false, AssistantAssessment.State.QUIET);
    }

    private static AssistantRow pull(String ref, long id, String title)
    {
        int number = Integer.parseInt(ref.substring(ref.indexOf('#') + 1));
        return AssistantRow.row(ref, AssistantRow.Kind.PULL, title, AgendaTarget.pull(id, "owner/repo", number, Optional.of("workspace"))).state(Optional.of("open")).build();
    }

    private static EventRead update(String subject, Instant newest, boolean needsYou, String why)
    {
        return new EventRead(subject, newest, newest.plusSeconds(30), needsYou, "riley thanked you for the fix.", why, ImmutableList.of(), 1, Optional.empty());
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
