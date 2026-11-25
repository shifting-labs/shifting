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
import com.bytequay.agent.core.TaskId;
import com.bytequay.agent.core.store.AgentTaskStore;
import com.bytequay.app.service.rules.AgentRuleService;
import com.bytequay.app.service.rules.AgentRuleView;
import com.bytequay.app.workspace.TaskPullRequestOwnership;
import com.bytequay.core.domain.DelegatedPick;
import com.bytequay.core.domain.RuleRun;
import com.bytequay.core.store.DelegatedPickStore;
import com.google.common.collect.ImmutableMap;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static com.bytequay.core.domain.Checks.checkText;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.util.Objects.requireNonNull;

/**
 * What the Assistant did without being asked in the last day, for Home's Finished: each card Decide for me answered, and each pull request a
 * rule acted on or prepared work for. Read from their records on each look, newest first; what a rule only watched did nothing.
 */
@Component
public class AssistantFinished
{
    static final Duration DAY = Duration.ofDays(1);
    private static final String REVIEW = "review:";
    private static final Map<DelegatedPick.Kind, String> ALLOWED = ImmutableMap.of(
            DelegatedPick.Kind.PUSH, "Allowed the push",
            DelegatedPick.Kind.PR_DESCRIPTION, "Allowed the PR description edit",
            DelegatedPick.Kind.REVIEW_REPLIES, "Allowed the review replies",
            DelegatedPick.Kind.CLOSE, "Allowed closing its PR");

    private final DelegatedPickStore picks;
    private final AgentTaskStore tasks;
    private final TaskPullRequestOwnership ownership;
    private final AgentRuleService rules;
    private final Clock clock;

    public AssistantFinished(DelegatedPickStore picks, AgentTaskStore tasks, TaskPullRequestOwnership ownership, AgentRuleService rules, Clock clock)
    {
        this.picks = requireNonNull(picks, "picks is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.ownership = requireNonNull(ownership, "ownership is null");
        this.rules = requireNonNull(rules, "rules is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /**
     * One thing the Assistant did.
     *
     * @param id what Wrong names for a card Decide for me answered; a rule's run is its rule and key
     * @param rule what it acted under: Decide for me, or the rule's name
     * @param level Suggest for work it prepared for the user to check, else Act
     * @param what the task or the pull request it was about
     * @param key the pull request, as owner/repo#number, when there is one
     * @param because why Decide for me picked it
     * @param decided whether Decide for me answered it, which the user can mark wrong
     */
    public record Item(String id, String rule, String level, String did, String what, Optional<String> key, Optional<String> because, Instant at, boolean decided,
            boolean wrong)
    {
        public Item
        {
            checkText(id, "id");
            checkText(rule, "rule");
            checkText(level, "level");
            checkText(did, "did");
            checkText(what, "what");
            requireNonNull(key, "key is null");
            requireNonNull(because, "because is null");
            requireNonNull(at, "at is null");
        }
    }

    public List<Item> lastDay()
    {
        Instant since = clock.instant().minus(DAY);
        Map<String, String> names = rules.list().stream().collect(toImmutableMap(AgentRuleView::id, rule -> rule.rule().name()));
        return Stream.concat(
                        picks.listAfter(since).stream().filter(DelegatedPick::acted).map(this::decided),
                        rules.recentRuns().stream().filter(run -> !run.occurredAt().isBefore(since)).flatMap(run -> ruleWork(run, names).stream()))
                .sorted(Comparator.comparing(Item::at).reversed())
                .collect(toImmutableList());
    }

    private Item decided(DelegatedPick pick)
    {
        Optional<AgentTask> task = tasks.find(TaskId.valueOf(pick.taskId()));
        String did = pick.pick() == DelegatedPick.Pick.ALLOW ? ALLOWED.getOrDefault(pick.kind(), "Allowed it")
                : "Answered “" + pick.answers().values().stream().findFirst().orElse("") + "”";
        return new Item(pick.approvalId(), "Decide for me", "Act", did, task.map(AgentTask::title).orElse("A task"),
                task.flatMap(ownership::linkedPullRequest).map(pr -> pr.repo() + "#" + pr.number()), Optional.of(pick.because()), pick.at(), true, pick.wrong());
    }

    /** A rule's run as done work: an action the user authorized that happened, or work a suggestion started; a watched run did nothing. */
    private static Optional<Item> ruleWork(RuleRun run, Map<String, String> names)
    {
        boolean review = run.work().filter(work -> work.startsWith(REVIEW)).isPresent();
        Optional<String> did = run.authorization().isPresent() ? run.outcome().flatMap(outcome -> acted(outcome, review))
                : run.suggestion() && run.work().isPresent() && run.skipped().isEmpty() ? Optional.of(review ? "Prepared a review" : "Started a task") : Optional.empty();
        String rule = run.authorization().map(authorization -> authorization.ruleName()).orElseGet(() -> names.getOrDefault(run.ruleId(), "A rule"));
        return did.map(text -> new Item(run.ruleId() + ":" + run.key(), rule, run.authorization().isPresent() ? "Act" : "Suggest", text, run.title(),
                Optional.of(run.subject()), Optional.empty(), run.occurredAt(), false, false));
    }

    private static Optional<String> acted(RuleRun.Outcome outcome, boolean review)
    {
        return switch (outcome) {
            case STARTED -> Optional.of(review ? "Started a review" : "Started the work");
            case RESULT_READY -> Optional.of(review ? "Reviewed it" : "Finished the work");
            case QUEUED -> Optional.of("Queued the merge");
            case MERGED -> Optional.of("Merged");
            case FAILED -> Optional.of("Failed");
            case STARTING, WAITING, CANCELLED, UNKNOWN -> Optional.empty();
        };
    }
}
