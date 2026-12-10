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
package io.github.shiftinglabs.shifting.app.cherrypick;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.core.cherrypick.CherryPickExecution;
import io.github.shiftinglabs.shifting.core.cherrypick.CherryPickExecution.PullRequestDraft;
import io.github.shiftinglabs.shifting.core.cherrypick.CherryPickItem;

import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;

/**
 * Confirmation: the exact commits the user chose to skip, against the exact
 * object IDs they were looking at.
 *
 * <p>Group checkbox state is never sent. If any expected ID has moved the
 * preview is stale, and the user reviews a fresh one rather than a plan they
 * did not see.
 *
 * <p>{@code delivers} is the user's one authorization for the execution to push
 * its work branch, open its draft pull request, let CI Autofix push repairs, and
 * force-push rebases onto a moved target. Folding fixups and merging keep their
 * own clicks. A backport chain starts executions that leave delivery to it.
 */
public record StartCherryPickExecutionCommand(
        String previewId,
        String expectedSourceBaseSha,
        String expectedSourceTipSha,
        String expectedTargetSha,
        List<String> userSkippedSourceShas,
        String laneId,
        Optional<String> model,
        Optional<String> effort,
        String idempotencyKey,
        PullRequestDraft pullRequestDraft,
        boolean delivers)
{
    private static final int MAX_SKIPPED = 5000;

    public StartCherryPickExecutionCommand
    {
        requireNonNull(previewId, "previewId is null");
        requireNonNull(expectedSourceBaseSha, "expectedSourceBaseSha is null");
        requireNonNull(expectedSourceTipSha, "expectedSourceTipSha is null");
        requireNonNull(expectedTargetSha, "expectedTargetSha is null");
        userSkippedSourceShas = ImmutableList.copyOf(userSkippedSourceShas);
        checkArgument(userSkippedSourceShas.size() <= MAX_SKIPPED, "userSkippedSourceShas exceeds " + MAX_SKIPPED + " values");
        requireNonNull(laneId, "laneId is null");
        requireNonNull(model, "model is null");
        requireNonNull(effort, "effort is null");
        checkArgument(effort.isEmpty() || model.isPresent(), "effort requires a model");
        requireNonNull(idempotencyKey, "idempotencyKey is null");
        requireNonNull(pullRequestDraft, "pullRequestDraft is null");
        checkArgument(!idempotencyKey.isBlank() && idempotencyKey.length() <= 200, "idempotencyKey must contain between 1 and 200 characters");
    }

    boolean matchesRange(String base, String tip, String target)
    {
        return expectedSourceBaseSha.equals(base) && expectedSourceTipSha.equals(tip) && expectedTargetSha.equals(target);
    }

    boolean matchesPlan(CherryPickExecution execution)
    {
        var range = execution.range();
        var workspace = execution.workspace();
        return matchesRange(range.sourceBaseSha(), range.sourceTipSha(), range.initialTargetSha())
                && laneId.equals(workspace.laneId()) && model.equals(workspace.model()) && effort.equals(workspace.effort())
                && execution.pullRequestDraft().filter(pullRequestDraft::equals).isPresent()
                && delivers == execution.lifecycle().delivers()
                && ImmutableSet.copyOf(userSkippedSourceShas).equals(execution.items().stream()
                        .filter(item -> item.disposition() == CherryPickItem.Disposition.USER_SKIPPED)
                        .map(CherryPickItem::sourceSha)
                        .collect(toImmutableSet()));
    }
}
