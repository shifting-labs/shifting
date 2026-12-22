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

import com.fasterxml.jackson.annotation.JsonInclude;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.core.domain.AgendaCalendar;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * Everything one agenda run may read, gathered before its session starts so every page answers from the same moment.
 *
 * <p>Each kind's record is its page entry exactly: a field added here reaches the model on every run, so it must help pick
 * today's work or say why. Bodies, diffs, commits, logs, finding text and transcripts stay out on purpose.
 *
 * @param refs every ref a page can hand out, with what the app needs to keep an item the reply picks
 */
public record AgendaSnapshot(
        Overview overview,
        List<Change> changes,
        List<Mine> mine,
        List<Task> tasks,
        List<Ask> asks,
        List<EpicEntry> epics,
        List<HistoryDay> history,
        List<Other> others,
        Map<String, RefInfo> refs)
{
    public AgendaSnapshot
    {
        requireNonNull(overview, "overview is null");
        changes = ImmutableList.copyOf(changes);
        mine = ImmutableList.copyOf(mine);
        tasks = ImmutableList.copyOf(tasks);
        asks = ImmutableList.copyOf(asks);
        epics = ImmutableList.copyOf(epics);
        history = ImmutableList.copyOf(history);
        others = ImmutableList.copyOf(others);
        refs = ImmutableMap.copyOf(refs);
    }

    /**
     * Where a ref opens, and since when its thing has waited: the row's age when the reply picks it.
     *
     * @param where what a row names beside the reason when the target alone cannot: an Epic's progress, a task's pull request
     */
    public record RefInfo(Optional<Instant> at, Optional<String> workspaceId, AgendaTarget target, Optional<String> where)
    {
        RefInfo(Optional<Instant> at, Optional<String> workspaceId, AgendaTarget target)
        {
            this(at, workspaceId, target, Optional.empty());
        }
    }

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    record Overview(String today, String weekday, Instant since, Counts counts, List<String> newlyWatched, Optional<Calendar> calendar) {}

    /** The day's busy time as the agent reads it: only the state unless the calendar was read. */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    record Calendar(String state, Optional<Double> busyHours, Optional<Boolean> allDay, List<List<String>> busy, List<List<String>> free)
    {
        static Calendar of(AgendaCalendar calendar)
        {
            if (!calendar.used()) {
                return new Calendar(calendar.state(), Optional.empty(), Optional.empty(), ImmutableList.of(), ImmutableList.of());
            }
            return new Calendar(calendar.state(), Optional.of(calendar.busyHours()), Optional.of(calendar.allDay()), blocks(calendar.busy()), blocks(calendar.free()));
        }

        private static List<List<String>> blocks(List<AgendaCalendar.Block> blocks)
        {
            return blocks.stream().map(block -> (List<String>) ImmutableList.of(block.from(), block.to())).collect(ImmutableList.toImmutableList());
        }
    }

    record Counts(int changes, int mine, int tasks, int asks, int epics) {}

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    record Change(String ref, String title, List<String> facts, Optional<Last> last, Instant at) {}

    /** The newest comment by a person, cut short. */
    record Last(String by, String text) {}

    /**
     * @param mergeable whether the provider can merge it without a conflict
     * @param mergeBlocked whether the provider blocks merging it for now, such as for a missing approval or a failing required check
     * @param queued whether it waits in the merge queue, which merges it without the user
     * @param since when it came to the step it waits on: when its checks came to their result or, once approved, the host's last change
     * @param feedback someone else's newest review or comment that neither the user's words nor a push answered
     */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    record Mine(String ref, String title, boolean draft, Review review, Optional<String> ci, List<String> failingChecks, Optional<Boolean> mergeable,
            boolean mergeBlocked, boolean queued, Optional<Instant> since, Optional<String> task, int lines, Optional<Feedback> feedback) {}

    /** The newest review or comment on the user's own pull request that waits on them: who left it, when, and who else waits for an answer. */
    record Feedback(String from, Instant at, List<String> others) {}

    /**
     * The reviewers' say on the user's own pull request.
     *
     * @param answered the user, or their task, replied to or pushed after every review that asked for changes, so the reviewers are next
     */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    record Review(Optional<String> decision, List<String> by, List<String> pending, boolean answered) {}

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    record Task(String ref, String kind, String title, String state, Optional<String> waitingFor, Optional<String> question, Optional<String> lastTurn,
            Optional<Instant> idleSince, Optional<String> pr, Optional<String> work, Optional<Findings> findings) {}

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    record Findings(int open, int unanswered, Optional<String> highest) {}

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    record Ask(String ref, String why, String title, Optional<String> from, boolean circle, Optional<Instant> since, Optional<Integer> lines, Optional<String> ci,
            Optional<Integer> commitsAfterYourReview, Optional<String> status) {}

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    record EpicEntry(String ref, String title, int done, int total, int blocked, int proposals, int newChildren, List<Working> working, List<Ready> ready) {}

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    record Working(String ref, String title, Optional<String> pr, int unblocks) {}

    record Ready(String ref, String title, String priority, int unblocks) {}

    record HistoryDay(String day, List<HistoryItem> items) {}

    record HistoryItem(String ref, String action, String outcome) {}

    /**
     * An open pull request or issue of a watched repository that nobody asked the user about, for a focus or explore pick when it falls
     * in one of their areas. No page lists it: the Assistant reads what waits on the user, not the whole repository.
     *
     * @param lines a pull request's changed lines; an issue has none
     * @param labels an issue's labels, which may place it in an area; a pull request is placed by its stored row
     */
    record Other(String ref, AgendaTarget target, String title, Optional<String> author, Optional<Integer> lines, Optional<Instant> at, List<String> labels)
    {
        Other
        {
            labels = ImmutableList.copyOf(labels);
        }

        String repo()
        {
            return target.repo().orElseThrow();
        }
    }
}
