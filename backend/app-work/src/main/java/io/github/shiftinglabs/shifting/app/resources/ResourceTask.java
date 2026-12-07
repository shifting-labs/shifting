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
package io.github.shiftinglabs.shifting.app.resources;

import io.github.shiftinglabs.shifting.app.agent.RunningTask;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * One task on the Resources page. Time, tokens and cost cover the period asked for.
 *
 * @param worktree its own worktree, while it is on disk
 * @param worktreeOwnerId the task whose worktree it borrows, as a review of a development task does
 * @param workedMillis time its agent spent on turns, a running turn's time so far included
 * @param cost what the provider priced its turns at; empty when none reported a price
 * @param unpriced whether some of its turns reported tokens but no price
 * @param uncommitted for a finished task's worktree: whether it holds files not committed
 * @param unpushed for a finished task's worktree: commits since the task started that are on no remote
 */
public record ResourceTask(String id, String workspaceId, String title, String repository, String agent, RunningTask.Kind kind, State state, Optional<String> worktree,
        Optional<String> worktreeOwnerId, Optional<Instant> finishedAt, Optional<Instant> deleteAfter, long workedMillis, long inputTokens, long cachedInputTokens,
        long outputTokens, Optional<BigDecimal> cost, boolean unpriced, long pageSeconds, long editorSeconds, long terminalSeconds, boolean uncommitted, long unpushed)
{
    public ResourceTask
    {
        requireNonNull(id, "id is null");
        requireNonNull(workspaceId, "workspaceId is null");
        requireNonNull(title, "title is null");
        requireNonNull(repository, "repository is null");
        requireNonNull(agent, "agent is null");
        requireNonNull(kind, "kind is null");
        requireNonNull(state, "state is null");
        requireNonNull(worktree, "worktree is null");
        requireNonNull(worktreeOwnerId, "worktreeOwnerId is null");
        requireNonNull(finishedAt, "finishedAt is null");
        requireNonNull(deleteAfter, "deleteAfter is null");
        requireNonNull(cost, "cost is null");
    }

    public enum State
    {
        RUNNING,
        WAITING,
        BLOCKED,
        OPEN,
        FINISHED,
    }
}
