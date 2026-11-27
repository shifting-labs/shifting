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
package io.github.shiftinglabs.shifting.app.companion;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.companion.CompanionTaskContract.RequestLabel;

import java.util.List;
import java.util.Optional;

/** A task as the phone's conversation shows it: its turns, and one step's details when tapped. */
public final class CompanionTaskTurnContract
{
    private CompanionTaskTurnContract() {}

    /**
     * A page of a task's turns, oldest first, ending at the newest or just before the one the phone asked from.
     *
     * @param earlier older turns come before the first
     * @param truncated something in a turn was shortened, or older turns were left out to fit
     */
    public record Turns(int version, long generatedAt, @JsonProperty("workspaceID") String workspaceId, @JsonProperty("taskID") String taskId, List<Turn> turns,
            boolean earlier, boolean truncated)
    {
        public Turns
        {
            turns = ImmutableList.copyOf(turns);
        }
    }

    /**
     * One turn: what was asked, the steps taken, the final message and the files it changed.
     *
     * @param state running, completed, failed or stopped
     * @param steps its newest steps, oldest first; {@code stepCount} counts them all
     * @param answer the agent's final message, as Markdown
     * @param files the files its edits changed, with lines added and removed; {@code fileCount} counts them all
     * @param truncated its request or answer was shortened
     * @param stoppedByYou someone stopped it, on the Mac or the phone, rather than the Mac ending it
     */
    public record Turn(@JsonProperty("turnID") String turnId, String state, long startedAt, Optional<Long> endedAt, Optional<Request> request, List<Step> steps,
            int stepCount, Optional<String> answer, List<FileChange> files, int fileCount, boolean truncated, boolean stoppedByYou)
    {
        public Turn
        {
            steps = ImmutableList.copyOf(steps);
            files = ImmutableList.copyOf(files);
        }
    }

    /**
     * What started the turn.
     *
     * @param label how the Mac names a request it generated, such as a review or a conflict fix; absent for the user's own words
     */
    public record Request(String text, Optional<RequestLabel> label) {}

    /**
     * A step as one row: what the agent ran, edited, read or searched, never its output.
     *
     * @param id the sequence of its first event in the task's log, which a details read names
     * @param kind run, edit, create, delete, rename, read, list, search, fetch, subagent, tool or retry
     * @param tool a tool step's own name
     * @param state running, done, failed, rejected or waiting
     * @param added lines an edit added, when its diff is known
     */
    public record Step(long id, String kind, Optional<String> tool, String target, String state, long at, Optional<Long> durationMs, Optional<Integer> added,
            Optional<Integer> removed) {}

    public record FileChange(String path, int added, int removed) {}

    /**
     * One step's details, bounded as the phone shows them before its cut.
     *
     * @param head the command, path, query or address
     * @param lines a command's output tail, a diff's first lines, the lines read, or the first matches
     * @param numbered the lines carry their file line numbers
     * @param earlier lines before the first shown
     * @param later lines after the last shown
     * @param deniedAt when the user refused it
     * @param rows a subagent's own steps, its newest; {@code rowCount} counts them all
     * @param attempt a retry's attempt, of {@code attempts} when the Mac knows how many
     * @param nextAt when a retry's next attempt starts
     */
    public record StepDetail(int version, long generatedAt, @JsonProperty("workspaceID") String workspaceId, @JsonProperty("taskID") String taskId,
            @JsonProperty("turnID") String turnId, long step, String kind, String state, String head, List<Line> lines, boolean numbered, int earlier, int later,
            Optional<Integer> exitCode, Optional<Long> durationMs, Optional<Integer> added, Optional<Integer> removed, Optional<Long> deniedAt, List<Step> rows,
            int rowCount, Optional<Integer> attempt, Optional<Integer> attempts, Optional<Long> nextAt)
    {
        public StepDetail
        {
            lines = ImmutableList.copyOf(lines);
            rows = ImmutableList.copyOf(rows);
        }
    }

    /**
     * One file's diff over a turn, from the turn's snapshots of the task's files.
     *
     * @param lines its first diff lines, numbered in the file
     * @param later diff lines after the last shown
     */
    public record TurnFile(int version, long generatedAt, @JsonProperty("workspaceID") String workspaceId, @JsonProperty("taskID") String taskId,
            @JsonProperty("turnID") String turnId, String path, int added, int removed, List<Line> lines, int later)
    {
        public TurnFile
        {
            lines = ImmutableList.copyOf(lines);
        }
    }

    /**
     * One line of a detail.
     *
     * @param kind out, err, add, del, ctx or hunk
     * @param number its line in the file, for lines read and diff lines
     */
    public record Line(String kind, Optional<Integer> number, String text) {}
}
