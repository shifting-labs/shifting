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
package io.github.shiftinglabs.shifting.app.agenda;

import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.app.agent.PullRequestTaskService;
import io.github.shiftinglabs.shifting.app.agent.runtime.TaskInput;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

/**
 * Starts the fix a queue item of the user's own pull request asks for, on the user's click: its development task, as the pull request's
 * own Development task button opens or makes it, takes words that say what to fix. The task's own tools ask before anything is pushed.
 */
@Component
public class QueueFixes
{
    private final AgendaService agenda;
    private final PullRequestTaskService pullRequestTasks;
    private final AgentTurnService turns;
    private final Clock clock;

    public QueueFixes(AgendaService agenda, PullRequestTaskService pullRequestTasks, AgentTurnService turns, Clock clock)
    {
        this.agenda = requireNonNull(agenda, "agenda is null");
        this.pullRequestTasks = requireNonNull(pullRequestTasks, "pullRequestTasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /**
     * Sends the fix to the pull request's development task in one message: the changes asked for, the failing checks and the conflict with
     * its base, whichever it has, then {@code note}, such as the task's own open question, and the user's own {@code extra} words. The same
     * click again on the same ask sends nothing twice while its fix waits or runs.
     */
    public AgendaView fix(String ref, Optional<String> extra, Optional<String> note)
    {
        requireNonNull(ref, "ref is null");
        requireNonNull(note, "note is null");
        AgendaService.Yours yours = agenda.yours(ref).orElseThrow(() -> new IllegalArgumentException("That is not your own pull request in the queue"));
        AgendaItem item = yours.item();
        String words = words(item.action(), yours.also()).orElseThrow(() -> new IllegalArgumentException("That pull request needs no fix"))
                + note.map(text -> "\n\n" + text.strip()).orElse("")
                + extra.map(text -> "\n\nThe user adds: " + text.strip()).orElse("");
        AgendaTarget target = item.target();
        String workspaceId = target.workspaceId().orElseThrow(() -> new IllegalArgumentException("The Mac no longer watches that pull request's repository"));
        AgentTask task = pullRequestTasks.assign(workspaceId, target.repo().orElseThrow(), target.number().orElseThrow());
        String key = "agenda-fix:" + LocalDate.ofInstant(clock.instant(), ZoneId.systemDefault()) + ":" + ref + item.at().map(at -> "@" + at.getEpochSecond()).orElse("");
        deliver(turns, task, words, unspent(task, key));
        return agenda.today(Optional.empty());
    }

    /** Sends {@code words} to the pull request's development task, opening or making it, once for {@code key}. */
    public static AgentTask send(PullRequestTaskService pullRequestTasks, AgentTurnService turns, String workspaceId, String repo, int number, String words, String key)
    {
        AgentTask task = pullRequestTasks.assign(workspaceId, repo, number);
        deliver(turns, task, words, key);
        return task;
    }

    private static void deliver(AgentTurnService turns, AgentTask task, String words, String key)
    {
        // A task at work takes the words after its current turn, as a reply to it does.
        TaskInput.accepted(turns, task.id(), key)
                .orElseGet(() -> TaskInput.send(turns, task.id(), task.version(), words, key, task.worktreeMutationClaim().isPresent(), Optional.empty()));
    }

    /** A fix that ended without settling the ask leaves the next click free to ask again. */
    private String unspent(AgentTask task, String key)
    {
        return turns.findTurnByIdempotencyKey(task.id(), key).filter(turn -> !turn.state().active()).map(turn -> unspent(task, key + ":after:" + turn.id())).orElse(key);
    }

    /** What the task is asked to fix: the step the user's own pull request waits on, then everything else it needs. */
    public static Optional<String> words(AgendaItem.Action action, List<AgendaItem.Action> also)
    {
        String rest = also.stream().map(QueueFixes::alsoWords).flatMap(Optional::stream).map(line -> "\n- " + line).collect(joining());
        return words(action).map(words -> rest.isEmpty() ? words : words + "\n\nBefore you push, also:" + rest);
    }

    private static Optional<String> alsoWords(AgendaItem.Action action)
    {
        return switch (action) {
            case RERUN -> Optional.of("The checks failed on the last push. Find out why and fix the cause.");
            case OPEN -> Optional.of("It conflicts with its base branch. Rebase it onto the base branch and resolve the conflicts.");
            case REPLY, REVIEW, RE_REVIEW, START, MERGE, MARK_READY -> Optional.empty();
        };
    }

    /** What the task is asked to fix, by the step the user's own pull request waits on. */
    public static Optional<String> words(AgendaItem.Action action)
    {
        return switch (action) {
            case REPLY -> Optional.of("Address the newest review of this pull request: make the changes the reviewers asked for, answer each of their comments, and push.");
            case RERUN -> Optional.of("The checks failed on this pull request's last push. Find out why, fix the cause, and push.");
            case OPEN -> Optional.of("This pull request conflicts with its base branch. Rebase it onto the base branch, resolve the conflicts, and push.");
            case REVIEW, RE_REVIEW, START, MERGE, MARK_READY -> Optional.empty();
        };
    }
}
