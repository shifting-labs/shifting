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

import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.app.service.rules.AgentRuleService;
import io.github.shiftinglabs.shifting.app.service.rules.AgentRuleView;
import io.github.shiftinglabs.shifting.app.service.rules.RuleDefinition;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.core.domain.DelegatedPick;
import io.github.shiftinglabs.shifting.core.domain.RuleRun;
import io.github.shiftinglabs.shifting.core.store.DelegatedPickStore;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * What the Assistant did without being asked, for Home's Finished and the Assistant's week: each card Decide for me answered or showed its
 * pick on, and each pull request or issue a rule acted on, prepared work for, or only watched. Read from their records on each look, newest
 * first.
 */
@Component
public class AssistantFinished
{
    static final int MAXIMUM_DAYS = 7;
    private static final String REVIEW = "review:";
    private static final String FIX = "fix:";
    private static final Map<DelegatedPick.Kind, String> ALLOW = ImmutableMap.of(
            DelegatedPick.Kind.PUSH, "the push",
            DelegatedPick.Kind.PR_DESCRIPTION, "the PR description edit",
            DelegatedPick.Kind.REVIEW_REPLIES, "the review replies",
            DelegatedPick.Kind.CLOSE, "closing its PR");
    private static final Map<RuleDefinition.Action, String> WOULD = ImmutableMap.of(
            RuleDefinition.Action.REVIEW, "Would have prepared a review",
            RuleDefinition.Action.TASK, "Would have started a task",
            RuleDefinition.Action.MERGE, "Would have merged",
            RuleDefinition.Action.REBASE, "Would have rebased the branch",
            RuleDefinition.Action.BACKPORT, "Would have prepared the backport",
            RuleDefinition.Action.FIX, "Would have handed off the chore");

    private final DelegatedPickStore picks;
    private final AgentTaskStore tasks;
    private final TaskPullRequestOwnership ownership;
    private final AgentRuleService rules;
    private final AssistantSettings settings;
    private final AssistantDecisions decisions;
    private final Clock clock;

    public AssistantFinished(DelegatedPickStore picks, AgentTaskStore tasks, TaskPullRequestOwnership ownership, AgentRuleService rules, AssistantSettings settings,
            AssistantDecisions decisions, Clock clock)
    {
        this.picks = requireNonNull(picks, "picks is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.ownership = requireNonNull(ownership, "ownership is null");
        this.rules = requireNonNull(rules, "rules is null");
        this.settings = requireNonNull(settings, "settings is null");
        this.decisions = requireNonNull(decisions, "decisions is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** Done for the user without a click; work prepared for them to check; a pick shown on a card they answered; what a rule only watched. */
    public enum Kind
    {
        DONE,
        PREPARED,
        SUGGESTED,
        WATCHED
    }

    /**
     * One thing the Assistant did.
     *
     * @param id what Wrong names for a card Decide for me answered; a rule's run is its rule and key
     * @param rule what it acted under: Decide for me, or the rule's name
     * @param level Watch, Suggest or Act
     * @param what the task, pull request or issue it was about
     * @param key the pull request or issue, as owner/repo#number, when there is one
     * @param because why Decide for me picked it, or why a rule that starts work only watched
     * @param answer what the user then did, as the rule's record judges it
     * @param decided whether Decide for me answered it, which the user can mark wrong
     * @param waitRemovedSeconds for a card Decide for me answered, how long the user takes to answer that kind themselves: the wait it removed
     */
    public record Item(String id, Kind kind, String rule, String level, String did, String what, Optional<String> key, Optional<String> because,
            Optional<String> answer, Instant at, boolean decided, boolean wrong, OptionalLong waitRemovedSeconds)
    {
        public Item
        {
            checkText(id, "id");
            requireNonNull(kind, "kind is null");
            checkText(rule, "rule");
            checkText(level, "level");
            checkText(did, "did");
            checkText(what, "what");
            requireNonNull(key, "key is null");
            requireNonNull(because, "because is null");
            requireNonNull(answer, "answer is null");
            requireNonNull(at, "at is null");
            requireNonNull(waitRemovedSeconds, "waitRemovedSeconds is null");
        }
    }

    /** Everything of the last {@code days}, up to a week. */
    public List<Item> within(int days)
    {
        checkArgument(days >= 1 && days <= MAXIMUM_DAYS, "Read 1 to %s days", MAXIMUM_DAYS);
        Instant since = clock.instant().minus(Duration.ofDays(days));
        List<AgentRuleView> saved = rules.list();
        Map<String, String> names = saved.stream().collect(toImmutableMap(AgentRuleView::id, rule -> rule.rule().name()));
        Map<String, RuleDefinition.Action> actions = saved.stream().collect(toImmutableMap(AgentRuleView::id, rule -> rule.rule().action()));
        Map<DelegatedPick.Kind, AssistantDecisions.Move> moves = settings.moves();
        List<DelegatedPick> read = picks.listAfter(since);
        // The user's own answer times are read only when Decide for me answered something.
        Map<DelegatedPick.Kind, Duration> waits = read.stream().anyMatch(DelegatedPick::acted) ? decisions.answerTimes() : ImmutableMap.of();
        return Stream.concat(
                        read.stream().filter(pick -> pick.acted() || pick.pick() != DelegatedPick.Pick.LEAVE).map(pick -> decided(pick, moves, waits)),
                        rules.recentRuns().stream().filter(run -> !run.occurredAt().isBefore(since)).flatMap(run -> ruleWork(run, names, actions).stream()))
                .sorted(Comparator.comparing(Item::at).reversed())
                .collect(toImmutableList());
    }

    /**
     * A card Decide for me read: answered, its pick shown on the card, or only kept where its kind watches. A kind's level now stands for
     * the level the pick was made at, which nothing stores.
     */
    private Item decided(DelegatedPick pick, Map<DelegatedPick.Kind, AssistantDecisions.Move> moves, Map<DelegatedPick.Kind, Duration> waits)
    {
        Optional<AgentTask> task = tasks.find(TaskId.valueOf(pick.taskId()));
        boolean allow = pick.pick() == DelegatedPick.Pick.ALLOW;
        String chosen = allow ? ALLOW.getOrDefault(pick.kind(), "it") : "“" + pick.answers().values().stream().findFirst().orElse("") + "”";
        Kind kind = pick.acted() ? Kind.DONE : AssistantDecisions.level(pick.kind(), moves) == AssistantDecisions.Level.WATCH ? Kind.WATCHED : Kind.SUGGESTED;
        String did = switch (kind) {
            case DONE -> (allow ? "Allowed " : "Answered ") + chosen;
            case SUGGESTED -> (allow ? "Would allow " : "Picked ") + chosen;
            case WATCHED, PREPARED -> (allow ? "Would have allowed " : "Would have answered ") + chosen;
        };
        return new Item(pick.approvalId(), kind, "Decide for me", kind == Kind.DONE ? "Act" : kind == Kind.SUGGESTED ? "Suggest" : "Watch", did,
                task.map(AgentTask::title).orElse("A task"), task.flatMap(ownership::linkedPullRequest).map(pr -> pr.repo() + "#" + pr.number()),
                Optional.of(pick.because()), Optional.empty(), pick.at(), pick.acted(), pick.wrong(),
                pick.acted() && waits.containsKey(pick.kind()) ? OptionalLong.of(waits.get(pick.kind()).toSeconds()) : OptionalLong.empty());
    }

    /** A rule's run: an action the user authorized that happened, work a suggestion started, or what a watching rule would have done. */
    private static Optional<Item> ruleWork(RuleRun run, Map<String, String> names, Map<String, RuleDefinition.Action> actions)
    {
        boolean review = run.work().filter(work -> work.startsWith(REVIEW)).isPresent();
        boolean fix = run.work().filter(work -> work.startsWith(FIX)).isPresent();
        String rule = run.authorization().map(authorization -> authorization.ruleName()).orElseGet(() -> names.getOrDefault(run.ruleId(), "A rule"));
        String id = run.ruleId() + ":" + run.key();
        if (run.authorization().isPresent()) {
            return run.outcome().flatMap(outcome -> acted(outcome, review, fix))
                    .map(did -> item(id, Kind.DONE, rule, "Act", did, run, Optional.empty()));
        }
        if (run.suggestion()) {
            return run.work().isPresent() && run.skipped().isEmpty()
                    ? Optional.of(item(id, Kind.PREPARED, rule, "Suggest", review ? "Prepared a review" : "Started a task", run, suggested(run.verdict())))
                    : Optional.empty();
        }
        return Optional.ofNullable(actions.get(run.ruleId())).map(action -> item(id, Kind.WATCHED, rule, "Watch", WOULD.getOrDefault(action, "Would have acted"), run,
                watched(run.verdict())));
    }

    private static Item item(String id, Kind kind, String rule, String level, String did, RuleRun run, Optional<String> answer)
    {
        // A watched run's reason says why a rule that starts work only watched, as where the user is growing.
        return new Item(id, kind, rule, level, did, run.title(), Optional.of(run.subject()), run.suggestion() ? Optional.empty() : run.skipped(), answer, run.occurredAt(),
                false, false, OptionalLong.empty());
    }

    private static Optional<String> acted(RuleRun.Outcome outcome, boolean review, boolean fix)
    {
        return switch (outcome) {
            case STARTED -> Optional.of(review ? "Started a review" : fix ? "Handed off the chore" : "Started the work");
            case RESULT_READY -> Optional.of(review ? "Reviewed it" : "Finished the work");
            case QUEUED -> Optional.of("Queued the merge");
            case MERGED -> Optional.of("Merged");
            case FAILED -> Optional.of("Failed");
            case STARTING, WAITING, CANCELLED, UNKNOWN -> Optional.empty();
        };
    }

    private static Optional<String> suggested(RuleRun.Verdict verdict)
    {
        return Optional.of(switch (verdict) {
            case AGREED -> "You used it as written";
            case EDITED -> "You changed it first";
            case DISAGREED -> "You did not take it";
            case PENDING -> "Waiting for you";
        });
    }

    private static Optional<String> watched(RuleRun.Verdict verdict)
    {
        return Optional.of(switch (verdict) {
            case AGREED, EDITED -> "You did it yourself";
            case DISAGREED -> "You did not, in time";
            case PENDING -> "Not yet";
        });
    }
}
