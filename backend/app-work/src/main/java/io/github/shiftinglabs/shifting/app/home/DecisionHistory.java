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
package io.github.shiftinglabs.shifting.app.home;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentApproval;
import io.github.shiftinglabs.shifting.agent.core.AgentStorageException;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.ApprovalDecision;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest;
import io.github.shiftinglabs.shifting.agent.spi.QuestionToolInput;
import io.github.shiftinglabs.shifting.app.agent.runtime.TaskRequests;
import io.github.shiftinglabs.shifting.core.discussion.DiscussionMessage;
import io.github.shiftinglabs.shifting.core.discussion.TaskDiscussion;
import io.github.shiftinglabs.shifting.core.discussion.TaskDiscussionStore;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.review.ReviewMessage;
import io.github.shiftinglabs.shifting.core.review.ReviewRun;
import io.github.shiftinglabs.shifting.core.store.PullRequestTaskStore;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Comparator.comparing;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

/** The private part of a Decide timeline, from the same local records as the task and review pages. */
@Service
public class DecisionHistory
{
    private final PullRequestTaskStore pullTasks;
    private final AgentTaskStore tasks;
    private final AgentTurnStore turns;
    private final TaskRequests requests;
    private final AgentApprovalStore approvals;
    private final TaskDiscussionStore discussions;
    private final AgentReviewStore reviews;

    public DecisionHistory(PullRequestTaskStore pullTasks, AgentTaskStore tasks, AgentTurnStore turns, TaskRequests requests, AgentApprovalStore approvals,
            TaskDiscussionStore discussions, AgentReviewStore reviews)
    {
        this.pullTasks = requireNonNull(pullTasks, "pullTasks is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.requests = requireNonNull(requests, "requests is null");
        this.approvals = requireNonNull(approvals, "approvals is null");
        this.discussions = requireNonNull(discussions, "discussions is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
    }

    /** `reviewId` is the private review the entry is the result of, whose comments a card can open. */
    public record Entry(String id, Instant at, String label, String text, Optional<String> taskId, Optional<String> reviewId)
    {
        public Entry(String id, Instant at, String label, String text, Optional<String> taskId)
        {
            this(id, at, label, text, taskId, Optional.empty());
        }
    }

    /** A PR may have had several tasks. A task may already have a private review when it opens its first PR. */
    public List<Entry> read(String work, Optional<String> workspaceId, Set<String> taskIds, Set<String> reviewIds)
    {
        if (workspaceId.isEmpty()) {
            return ImmutableList.of();
        }
        String workspace = workspaceId.orElseThrow();
        String prefix = "pr:" + workspace + ":";
        Optional<PullRequestRef> pull = work.startsWith(prefix) ? PullRequestRef.parse(work.substring(prefix.length())) : Optional.empty();
        Set<String> linked = new LinkedHashSet<>();
        if (pull.isPresent()) {
            linked.addAll(taskIds);
            PullRequestRef ref = pull.orElseThrow();
            linked.addAll(pullTasks.taskIds(workspace, ref.repoFullName(), ref.number()));
        }
        else if (work.startsWith("task:")) {
            linked.add(work.substring("task:".length()));
        }
        else {
            return ImmutableList.of();
        }

        List<Entry> entries = new ArrayList<>();
        List<AgentReview> related = reviews.listReviews(workspace).stream()
                .filter(review -> review.workspaceId().equals(workspace) && matches(review, pull, linked, reviewIds))
                .collect(toImmutableList());
        for (AgentReview review : related) {
            addReview(review, entries);
            linked.add(review.taskId());
            review.sourceTaskId().ifPresent(linked::add);
        }
        for (String value : linked) {
            TaskId id;
            try {
                id = TaskId.valueOf(value);
            }
            catch (IllegalArgumentException ignored) {
                continue;
            }
            tasks.find(id).filter(task -> task.workspaceId().equals(workspaceId)).ifPresent(task -> addTask(task, pull, entries));
        }
        return entries.stream().sorted(comparing(Entry::at).thenComparing(Entry::id)).collect(toImmutableList());
    }

    private static boolean matches(AgentReview review, Optional<PullRequestRef> pull, Set<String> linked, Set<String> reviewIds)
    {
        if (pull.isPresent() && review.number().isPresent()) {
            PullRequestRef ref = pull.orElseThrow();
            return review.repo().equalsIgnoreCase(ref.repoFullName()) && review.number().getAsInt() == ref.number();
        }
        return linked.contains(review.taskId()) || review.sourceTaskId().filter(linked::contains).isPresent() || (pull.isPresent() && reviewIds.contains(review.id()));
    }

    private void addTask(AgentTask task, Optional<PullRequestRef> pull, List<Entry> entries)
    {
        TaskId id = task.id();
        approvals.listResolved(id).forEach(approval -> addDecision(approval, entries));
        for (TaskDiscussion discussion : discussions.listByTask(id.toString())) {
            if (pull.isPresent() && discussion.comment().isPresent()) {
                var comment = discussion.comment().orElseThrow();
                PullRequestRef ref = pull.orElseThrow();
                if (!comment.repo().equalsIgnoreCase(ref.repoFullName()) || comment.number() != ref.number()) {
                    continue;
                }
            }
            for (DiscussionMessage message : discussion.messages()) {
                String label = message.author() == DiscussionMessage.Author.USER ? "You asked privately" : "Private reply";
                entries.add(new Entry("discussion:" + discussion.id() + ":" + message.id(), message.createdAt(), label, message.body(), Optional.of(id.toString())));
            }
        }
        // Review tasks have generated instructions. Their private messages and verdicts are read from the review itself.
        if (!task.interactive()) {
            return;
        }
        Map<String, String> answers = new HashMap<>();
        Map<String, Integer> counts = new HashMap<>();
        try {
            for (TaskRequests.Request message : requests.read(id)) {
                String turn = message.turnId();
                String key = "request:" + turn + ":" + counts.merge(turn, 1, Integer::sum);
                entries.add(new Entry(key, message.at(), "You asked the dev agent", message.words(), Optional.of(id.toString())));
                message.answer().ifPresent(answer -> answers.put(turn, answer));
            }
        }
        catch (AgentStorageException unavailable) {
            // Turn reports and questions survive independently of the message log.
        }
        for (AgentTurn turn : turns.list(id)) {
            turn.endedAt().ifPresent(at -> addTurn(turn, at, Optional.ofNullable(answers.get(turn.id().toString())), entries));
        }
    }

    // A task can ask and get a reply while Home is closed. Recover each question and its options from the original turn.
    private static void addTurn(AgentTurn turn, Instant at, Optional<String> answer, List<Entry> entries)
    {
        Optional<String> task = Optional.of(turn.taskId().toString());
        String id = turn.id().toString();
        answer.ifPresent(text -> entries.add(new Entry("finished:" + id, at, "Dev agent", text, task)));
        if (turn.state() == TurnState.FAILED || turn.state() == TurnState.INTERRUPTED) {
            turn.terminalReason().ifPresent(reason -> entries.add(new Entry("failed:" + id, at, "Turn stopped", reason, task)));
            return;
        }
        turn.developmentResult().ifPresent(report -> {
            report.message().filter(message -> answer.filter(message::equals).isEmpty())
                    .ifPresent(message -> entries.add(new Entry("report:" + id, at, "Agent report", message, task)));
            report.question().ifPresent(question -> {
                String choices = question.options().stream().map(option -> "\n• " + option).collect(joining());
                entries.add(new Entry("question:" + id, at, "Question", question.text() + choices, task));
            });
        });
    }

    private static void addDecision(AgentApproval approval, List<Entry> entries)
    {
        ApprovalDecision decision = approval.decision().orElseThrow();
        ProviderApprovalRequest request = approval.request().providerRequest();
        String label = switch (approval.outcome().orElseThrow()) {
            case ALLOWED -> decision.answers().isEmpty()
                    ? decision.authorization().map(rule -> "Allowed by " + rule.ruleName()).orElse(decision.forTask() ? "Allowed for this task" : "Allowed once")
                    : "You answered";
            case DENIED -> "Denied";
            case CANCELLED -> "Cancelled";
            case EXPIRED -> "Expired";
        };
        boolean question = request.requestedPermissions().contains(ProviderApprovalRequest.QUESTION_TOOL);
        String prompt = request.command().orElse(request.title());
        if (question) {
            String questions = QuestionToolInput.parse(request.detail()).questions().stream().map(DecisionHistory::questionText).collect(joining("\n\n"));
            if (!questions.isBlank()) {
                prompt = questions;
            }
        }
        Optional<String> task = Optional.of(approval.request().taskId().toString());
        entries.add(new Entry("approval:" + decision.approvalId(), approval.request().requestedAt(), question ? "Question" : "Approval requested", prompt, task));
        String answer = decision.answers().isEmpty() ? prompt : decision.answers().entrySet().stream()
                .map(entry -> entry.getKey() + " " + entry.getValue()).collect(joining("\n"));
        entries.add(new Entry("resolved:" + decision.approvalId(), decision.resolvedAt(), label, answer, task));
    }

    private static String questionText(QuestionToolInput.Question question)
    {
        return question.question() + question.options().stream()
                .map(option -> "\n• " + option.label() + (option.description().isBlank() ? "" : " — " + option.description())).collect(joining());
    }

    private void addReview(AgentReview review, List<Entry> entries)
    {
        Optional<String> task = Optional.of(review.taskId());
        List<ReviewFinding> findings = reviews.listFindings(review.id());
        for (ReviewRun run : reviews.listRuns(review.id())) {
            if (run.active() || run.explanationOnly()) {
                continue;
            }
            if (run.state() != ReviewRun.State.ACCEPTED) {
                entries.add(new Entry("review-stopped:" + run.id(), run.endedAt().orElseThrow(), "Review stopped", run.outcome().orElse("The review did not finish."), task));
                continue;
            }
            String id = run.turnIds().isEmpty() ? "review-result:" + run.id() : "finished:" + run.turnIds().getLast();
            String text = findings.stream().filter(finding -> finding.runId().equals(run.id())).map(ReviewFinding::title).collect(joining("\n"));
            String verdict = text.isEmpty() ? "No new findings." : text;
            String coverage = run.coverage().filter(found -> !found.complete()).map(_ -> " Coverage is incomplete.").orElse("");
            entries.add(new Entry(id, run.endedAt().orElseThrow(), "Review finished", run.outcome().orElse(verdict) + coverage, task, Optional.of(review.id())));
        }
        for (ReviewMessage message : reviews.listMessages(review.id())) {
            String label = message.author() == ReviewMessage.Author.USER ? "You asked privately" : message.developerTaskId().isPresent() ? "Dev agent" : "Reviewer";
            entries.add(new Entry("review-message:" + message.id(), message.createdAt(), label, message.body(), task));
        }
    }
}
