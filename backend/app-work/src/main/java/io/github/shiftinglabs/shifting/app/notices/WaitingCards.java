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
package io.github.shiftinglabs.shifting.app.notices;

import com.google.common.base.CharMatcher;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.home.HomeDecisions;
import io.github.shiftinglabs.shifting.app.notices.PullFacts.Standing;
import io.github.shiftinglabs.shifting.app.utils.ContextText;
import io.github.shiftinglabs.shifting.core.domain.AssistantAssessment;
import io.github.shiftinglabs.shifting.core.domain.AssistantReport;
import io.github.shiftinglabs.shifting.core.domain.DecisionEvent;
import io.github.shiftinglabs.shifting.core.domain.HomeDecision;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.store.AssistantFollowStore;
import io.github.shiftinglabs.shifting.core.store.DecisionEventStore;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Comparator.comparing;
import static java.util.Objects.requireNonNull;

/**
 * Keeps a card that waits on the user true to the pull request it asks about: whether the question still stands, why one that no longer
 * does left, and whether an answer still meets the question it was given to.
 */
@Service
public class WaitingCards
{
    /** A question a development turn ended on, the agent's own or the Assistant's; the turn's id follows. */
    public static final String QUESTION = "question:";
    private static final String FINISHED = "finished:";
    private static final String CI = "ci:";
    private static final String FAILED = "failed:";
    private static final String LEFT = "left:";
    /** As long as a decision's outcome may be, less the words before the reason. */
    private static final int WHY = 360;

    private final HomeNotices home;
    private final AssistantFollowStore follows;
    private final AgentTaskStore tasks;
    private final AgentTurnStore turns;
    private final PullFacts facts;
    private final GitCommandRunner git;
    private final HomeDecisions decisions;
    private final DecisionEventStore history;
    private final Clock clock;

    public WaitingCards(HomeNotices home, AssistantFollowStore follows, AgentTaskStore tasks, AgentTurnStore turns, PullFacts facts,
            GitCommandRunner git, HomeDecisions decisions, DecisionEventStore history, Clock clock)
    {
        this.home = requireNonNull(home, "home is null");
        this.follows = requireNonNull(follows, "follows is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.facts = requireNonNull(facts, "facts is null");
        this.git = requireNonNull(git, "git is null");
        this.decisions = requireNonNull(decisions, "decisions is null");
        this.history = requireNonNull(history, "history is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** The cards on Home that a pull request can settle, apart from those the user asked to keep. */
    public List<AppNotice> waiting()
    {
        return home.listed().stream().filter(card -> card.reviewId().isEmpty())
                .filter(card -> card.id().startsWith(QUESTION) || card.id().startsWith(CI) || card.id().startsWith(FAILED))
                .filter(card -> !home.wanted(card.id())).collect(toImmutableList());
    }

    /** The card a finished turn's question shows on Home while it waits. */
    public Optional<AppNotice> waiting(String turnId)
    {
        return waiting().stream().filter(card -> card.id().equals(QUESTION + turnId)).findFirst();
    }

    public boolean wanted(String turnId)
    {
        return home.wanted(QUESTION + turnId);
    }

    /** The read a card stands on: the newest finished one about it, or about the finished turn it asks from. */
    public static Optional<AssistantAssessment> basis(List<AssistantAssessment> jobs, AppNotice card)
    {
        return jobs.stream().filter(AssistantAssessment::shown).filter(job -> about(job, card)).max(comparing(AssistantAssessment::at));
    }

    static boolean about(AssistantAssessment job, AppNotice card)
    {
        String source = job.report().noticeId();
        return source.equals(card.id()) || card.id().startsWith(QUESTION) && card.turnId().filter(turn -> source.equals(FINISHED + turn)).isPresent();
    }

    /** Why stored facts alone settle this card; empty while they do not. */
    public Optional<String> settled(AppNotice card, AgentTask task, Standing now, Optional<String> before)
    {
        PullRequest pull = now.pull();
        boolean merged = pull.mergedAt() != null;
        Instant ended = merged ? pull.mergedAt() : pull.closedAt();
        // A question asked after the pull request ended is about what comes next.
        if (ended != null && ended.isAfter(card.occurredAt()) && (merged || !card.id().startsWith(FAILED))) {
            return Optional.of(merged ? "the pull request was merged" : "the pull request was closed");
        }
        if (card.id().startsWith(CI) && before.filter(facts -> PullFacts.nowPassing(facts, now.facts())).isPresent()) {
            return Optional.of("the checks pass now");
        }
        if (card.report().flatMap(AssistantReport::offer).filter(AssistantReport.Offer.PUSH::equals).isPresent() && pushed(task, pull)) {
            return Optional.of("the branch is already pushed");
        }
        return Optional.empty();
    }

    private boolean pushed(AgentTask task, PullRequest pull)
    {
        return facts.head(pull).filter(head -> task.taskWorktree().map(TaskWorktree::canonicalWorktree).flatMap(worktree -> git.resolve(worktree, "HEAD"))
                .filter(head::equals).isPresent()).isPresent();
    }

    /** Takes the card off Home and keeps one line that says why, for both Finished tabs and the history of its work. */
    public void leave(AppNotice card, String why)
    {
        home.takeBack(card.id());
        String key = card.pullRequest().map(reference -> reference.substring(reference.lastIndexOf('/') + 1)).orElse("");
        String reason = CharMatcher.is('.').trimTrailingFrom(ContextText.lineExcerpt(why, WHY));
        String outcome = "No longer needed: " + reason;
        decisions.record(new HomeDecision(LEFT + card.id(), card.id(), outcome, Optional.empty(), "neutral", card.message(), key,
                card.report().map(AssistantReport::options).orElse(ImmutableList.of()), Optional.empty(), HomeDecision.Source.APP, Optional.empty(), Optional.empty(),
                clock.instant()));
        history.save(ImmutableList.of(new DecisionEvent("task:" + card.taskId(), Optional.of(card.workspaceId()), Optional.of(card.taskId()), Optional.empty(),
                LEFT + card.id(), ContextText.lineExcerpt(card.title(), 1000), "No longer needed", reason, clock.instant())));
    }

    /** Shows the turn's question again when a check had taken it back and a newer read found the user is needed after all. */
    public void neededAgain(String turnId)
    {
        String id = QUESTION + turnId;
        if (home.takenBack(id)) {
            home.restore(id);
            decisions.forget(LEFT + id);
        }
    }

    /**
     * Brings back a card a check took back, and stops checking it.
     *
     * @return whether the card is on Home again; its task may have moved on since
     */
    public boolean askAnyway(String id)
    {
        home.want(id);
        decisions.forget(LEFT + id);
        // A later read that found nothing for the user stands in for the question on its card, so it steps aside.
        if (id.startsWith(QUESTION)) {
            String turn = id.substring(QUESTION.length());
            turns.find(TurnId.valueOf(turn)).stream().flatMap(asked -> follows.assessments(asked.taskId().toString()).stream())
                    .filter(job -> job.shown() && job.state() == AssistantAssessment.State.QUIET && job.report().noticeId().equals(FINISHED + turn))
                    .forEach(job -> follows.save(job.assessed(job.report(), AssistantAssessment.State.SUPERSEDED, job.read())));
        }
        return home.listed().stream().anyMatch(card -> card.id().equals(id));
    }

    /**
     * What moved since the card the user answers was read, so an answer meant for a question that no longer stands is not sent unseen.
     *
     * @param asked the read the user's card showed
     */
    public Optional<String> moved(String asked)
    {
        Optional<AssistantAssessment> read = follows.assessment(asked);
        Optional<String> turn = read.flatMap(job -> job.report().sourceTurnId());
        if (turn.isEmpty() || wanted(turn.orElseThrow())) {
            return Optional.empty();
        }
        AssistantAssessment shown = read.orElseThrow();
        if (home.takenBack(QUESTION + turn.orElseThrow())) {
            return Optional.of(decisions.recent().stream().filter(left -> left.id().equals(LEFT + QUESTION + turn.orElseThrow())).map(HomeDecision::outcome).findFirst()
                    .orElse("No longer needed"));
        }
        Optional<AppNotice> card = waiting(turn.orElseThrow());
        if (card.isEmpty()) {
            return Optional.empty();
        }
        AssistantAssessment basis = basis(follows.assessments(shown.taskId()), card.orElseThrow()).orElse(shown);
        // An agent's own question keeps its words, whatever a check wrote about it.
        if (basis.report().noticeId().startsWith(FINISHED)
                && (!basis.report().assessment().equals(shown.report().assessment()) || !basis.report().options().equals(shown.report().options()))) {
            return Optional.of("The question changed since you saw it");
        }
        return tasks.find(TaskId.valueOf(shown.taskId())).flatMap(facts::standing).filter(now -> PullFacts.moved(basis.facts(), Optional.of(now.facts()), basis.at()))
                .map(now -> "Since this was asked, " + facts.summary(now, basis.facts(), basis.at()));
    }
}
