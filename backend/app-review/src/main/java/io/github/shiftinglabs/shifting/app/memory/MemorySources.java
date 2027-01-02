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
package io.github.shiftinglabs.shifting.app.memory;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventSource;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.LogMark;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.TaskLogStore;
import io.github.shiftinglabs.shifting.app.context.OthersPullRequests;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.review.MavenCommands;
import io.github.shiftinglabs.shifting.app.review.ReviewToolAssignment;
import io.github.shiftinglabs.shifting.app.utils.ContextText;
import io.github.shiftinglabs.shifting.core.domain.UserWords;
import io.github.shiftinglabs.shifting.core.memory.MemorySource;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewConflictException;
import io.github.shiftinglabs.shifting.core.review.ReviewMessage;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/**
 * Binds the source of a memory an agent remembers, so it can only rest on what Shifting recorded: the user's words in the turn it
 * answers, or a command that finished with exit code 0 in its task. A model never names a source itself.
 */
@Component
public class MemorySources
{
    static final int MAX_RECORDS = 4000;
    static final String NO_WORDS = "quote: this turn answers no message the user wrote, so it has no words to remember; remember the user's corrections in the turn "
            + "that answers them";
    /** What passes whatever the repository holds: it prints, looks, waits or moves files, and builds, tests and runs nothing. */
    private static final Set<String> PROVES_NOTHING = ImmutableSet.of("true", ":", "test", "[", "[[", "echo", "printf", "cd", "pushd", "popd", "pwd", "ls", "tree", "cat", "head",
            "tail", "less", "more", "grep", "egrep", "rg", "find", "fd", "sed", "awk", "cut", "sort", "uniq", "tr", "wc", "diff", "stat", "file", "du", "which", "type", "basename",
            "dirname", "readlink", "realpath", "date", "whoami", "uname", "sleep", "wait", "exit", "export", "set", "mkdir", "touch", "cp", "mv", "rm", "ln", "chmod", "tee",
            "if", "then", "else", "fi", "for", "while", "do", "done", "{", "}", "!");

    private final AgentTurnStore turns;
    private final TaskLogStore logs;
    private final AgentReviewStore reviews;
    private final ReviewToolAssignment assignments;
    private final GitCommandRunner git;
    private final OthersPullRequests others;

    public MemorySources(AgentTurnStore turns, TaskLogStore logs, AgentReviewStore reviews, ReviewToolAssignment assignments, GitCommandRunner git, OthersPullRequests others)
    {
        this.turns = requireNonNull(turns, "turns is null");
        this.logs = requireNonNull(logs, "logs is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.assignments = requireNonNull(assignments, "assignments is null");
        this.git = requireNonNull(git, "git is null");
        this.others = requireNonNull(others, "others is null");
    }

    /**
     * The user's words the turn answers: a review discussion question, or the messages the user sent in the turn, including steers.
     * A quote must be the user's own words from them; without one, the first message is quoted. Shifting's own requests, such as a
     * review step or a generated follow-up, carry no user words.
     */
    public MemorySource userWords(AgentTask task, TurnId turnId, Optional<String> quote)
    {
        AgentTurn turn = active(task, turnId);
        Optional<AgentReview> review = reviews.findReviewByTask(task.id().toString());
        if (review.isPresent()) {
            checkArgument(!turn.idempotencyKey().startsWith("review-step:"), NO_WORDS);
            Optional<ReviewMessage> discussion;
            try {
                discussion = assignments.resolve(review.orElseThrow().id(), Optional.of(turnId)).discussion();
            }
            catch (ReviewConflictException refusal) {
                throw new IllegalArgumentException(refusal.getMessage(), refusal);
            }
            if (discussion.isPresent()) {
                ReviewMessage message = discussion.orElseThrow();
                return MemorySource.user(words(quote, message.body()), message.createdAt(),
                        new MemorySource.UserPart(MemorySource.Where.REVIEW_MESSAGE, review.orElseThrow().id(), message.id()));
            }
        }
        else {
            checkArgument(turn.developmentOrigin().isEmpty() && !turn.idempotencyKey().startsWith("local-review:"), NO_WORDS);
        }
        List<AgentEventEnvelope> messages = userMessages(task, turnId);
        checkArgument(!messages.isEmpty(), NO_WORDS);
        AgentEventEnvelope bound = quote.map(ContextText::oneLine)
                .map(wanted -> messages.stream().filter(message -> ContextText.oneLine(text(message)).contains(wanted)).findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("quote: the user did not write these words in this turn; quote them exactly")))
                .orElse(messages.getFirst());
        return MemorySource.user(words(quote, text(bound)), bound.occurredAt(),
                new MemorySource.UserPart(MemorySource.Where.TASK_MESSAGE, task.id().toString(), bound.eventId().toString()));
    }

    /**
     * The newest run of the command in the task that finished with exit code 0, at the head the task's worktree holds now. Later tasks run what the
     * recipe says, so it has to say that command, and no stranger's code may have led to it.
     *
     * @param text what the recipe says
     */
    public MemorySource passingCommand(AgentTask task, TurnId turnId, String command, String text)
    {
        active(task, turnId);
        checkArgument(others.of(task).filter(pr -> pr.mergedAt() == null).isEmpty(),
                "command: this is somebody else's pull request and not merged, so nothing that runs here makes a recipe");
        String typed = MavenCommands.typedCommand(ImmutableList.of(command));
        checkArgument(!typed.isEmpty() && typed.length() <= MemorySource.CommandPart.MAX_COMMAND_LENGTH, "command: give the command exactly as you ran it");
        checkArgument(!PROVES_NOTHING.containsAll(MavenCommands.programs(typed)), "command: it builds, tests or runs nothing, so that it passed says nothing");
        checkArgument(ContextText.oneLine(text).contains(typed), "text: name the command in it exactly as it passed");
        AgentEventEnvelope run = logs.findLatest(task.id(), envelope -> passed(envelope, typed), MAX_RECORDS)
                .orElseThrow(() -> new IllegalArgumentException("command: no run of this command finished with exit code 0 in this task; remember only a command "
                        + "that passed, exactly as you ran it"));
        AgentEventPayload.CommandActivity activity = (AgentEventPayload.CommandActivity) run.payload();
        return MemorySource.command(ContextText.excerpt(typed, MemorySource.MAX_QUOTE_BYTES), run.occurredAt(), new MemorySource.CommandPart(task.id().toString(),
                run.turnId().orElse(turnId).toString(), typed, activity.cwd().filter(directory -> !directory.isBlank()).orElse("."), head(task)));
    }

    private AgentTurn active(AgentTask task, TurnId turnId)
    {
        return turns.findActive(task.id()).filter(turn -> turn.id().equals(turnId))
                .orElseThrow(() -> new IllegalArgumentException("This tool belongs to a stopped or replaced turn"));
    }

    private static boolean passed(AgentEventEnvelope envelope, String typed)
    {
        return envelope.payload() instanceof AgentEventPayload.CommandActivity command
                && (command.state() == AgentEventPayload.ActivityState.COMPLETED || command.state() == AgentEventPayload.ActivityState.FAILED)
                && command.exitCode().equals(Optional.of(0)) && !command.background() && MavenCommands.typedCommand(command.argv()).equals(typed);
    }

    /** The messages of the turn that hold words of the user's, oldest first. */
    private List<AgentEventEnvelope> userMessages(AgentTask task, TurnId turnId)
    {
        return logs.readMarked(task.id(), EnumSet.of(LogMark.USER)).stream()
                .filter(envelope -> envelope.turnId().filter(turnId::equals).isPresent() && envelope.source().equals(AgentEventSource.root()))
                .filter(envelope -> !text(envelope).isBlank())
                .collect(toImmutableList());
    }

    private String head(AgentTask task)
    {
        TaskWorktree worktree = task.taskWorktree().orElseThrow(() -> new IllegalArgumentException("command: this task has no worktree"));
        GitCommandRunner.Result head = git.run(worktree.canonicalWorktree(), "rev-parse", "--verify", "HEAD^{commit}");
        return head.successful() && !head.truncated() ? head.output().strip() : worktree.startCommit();
    }

    private static String text(AgentEventEnvelope envelope)
    {
        return UserWords.withoutTitles(((AgentEventPayload.UserMessage) envelope.payload()).words());
    }

    /** The quote, or the start of the message the user wrote, within a source's quote limit. */
    private static String words(Optional<String> quote, String message)
    {
        String words = quote.map(String::strip).orElseGet(() -> ContextText.excerpt(message.strip(), MemorySource.MAX_QUOTE_BYTES));
        checkArgument(!words.isBlank(), "quote: the user's words are empty");
        checkArgument(ContextText.excerpt(words, MemorySource.MAX_QUOTE_BYTES).equals(words), "quote: keep the user's words within %s bytes", MemorySource.MAX_QUOTE_BYTES);
        return words;
    }
}
