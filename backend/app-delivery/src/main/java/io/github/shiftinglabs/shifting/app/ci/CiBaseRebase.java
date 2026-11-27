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
package io.github.shiftinglabs.shifting.app.ci;

import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.WorktreeSnapshot;
import io.github.shiftinglabs.shifting.app.rebase.BranchRebaseService;
import io.github.shiftinglabs.shifting.app.rebase.StartBranchRebaseCommand;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryContext;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixConflictException;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun.PauseReason;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixStore;
import io.github.shiftinglabs.shifting.core.ci.CiHeadSnapshot;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.rebase.BranchRebase;
import io.github.shiftinglabs.shifting.core.rebase.BranchRebaseId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.app.utils.ContextText.ellipsize;
import static java.util.Objects.requireNonNull;

/** Prepares and reconciles the program-owned target rebase before a CI repair. */
final class CiBaseRebase
{
    private static final Logger log = LoggerFactory.getLogger(CiBaseRebase.class);

    private final CiAutofixStore store;
    private final CiGitService gitService;
    private final BranchRebaseService rebaseService;
    private final DevelopmentCiOwnership ownership;
    private final CiRepairWorkspace repairWorkspace;
    private final Clock clock;

    CiBaseRebase(CiAutofixStore store, CiGitService gitService, BranchRebaseService rebaseService, DevelopmentCiOwnership ownership,
            CiRepairWorkspace repairWorkspace, Clock clock)
    {
        this.store = requireNonNull(store, "store is null");
        this.gitService = requireNonNull(gitService, "gitService is null");
        this.rebaseService = requireNonNull(rebaseService, "rebaseService is null");
        this.ownership = requireNonNull(ownership, "ownership is null");
        this.repairWorkspace = requireNonNull(repairWorkspace, "repairWorkspace is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    boolean acceptsMessage(CiAutofixRun run)
    {
        return run.currentRebaseId().map(value -> rebaseService.get(BranchRebaseId.valueOf(value)))
                .filter(value -> value.status() == BranchRebase.Status.PAUSED
                        && value.pauseReason().filter(reason -> reason == BranchRebase.PauseReason.UNSAFE_GIT_STATE
                                || reason == BranchRebase.PauseReason.RECONCILIATION_MISMATCH).isPresent()).isPresent();
    }

    void stopForLostOwner(CiAutofixRun run)
    {
        run.currentRebaseId().ifPresent(value -> rebaseService.stopForLostOwner(BranchRebaseId.valueOf(value)));
    }

    Result ensure(CiAutofixRun run, AgentTask task, CiHeadSnapshot snapshot, Instant now)
    {
        SynchronizeCiBaseCommand syncCommand = synchronizeBaseCommand(run, snapshot.baseSha());
        ownership.require(run);
        CiBaseSynchronization synchronization = gitService.synchronizeBase(syncCommand);
        if (synchronization.outcome() != CiBaseSynchronization.Outcome.READY) {
            return Result.waiting(store.update(run.pause(
                    PauseReason.REBASE_PAUSED,
                    message("The pull request base could not be synchronized", synchronization.diagnostics()),
                    now)));
        }
        WorktreeSnapshot workspace = repairWorkspace.inspectWorktree(task, run);
        if (workspace.uncommitted() || workspace.gitOperationInProgress()) {
            return Result.waiting(store.update(run.pause(PauseReason.REBASE_PAUSED, "The worktree is dirty or another Git operation is open before the target rebase", now)));
        }
        try {
            ownership.require(run);
            // Source work admitted after this step sees the linked rebase; source work already running makes the rebase wait.
            return ownership.whileParentIdle(run, () -> {
                BranchRebase rebase = rebaseService.start(new StartBranchRebaseCommand(
                        task.id(),
                        workspace.worktree(),
                        synchronization.localBaseBranch().orElseThrow(),
                        rebaseKey(run, workspace.head(), snapshot.baseSha())));
                verifyBranchRebaseScope(run, rebase, snapshot.baseSha());
                if (rebase.status() == BranchRebase.Status.FINISHED) {
                    return finishedBranchRebase(run, rebase, now);
                }
                return Result.waiting(store.update(run.linkBranchRebase(rebase.id().toString(), now)));
            }).orElseGet(() -> Result.waiting(run));
        }
        catch (RuntimeException failure) {
            String detail = Optional.ofNullable(failure.getMessage()).filter(value -> !value.isBlank()).orElse(failure.getClass().getSimpleName());
            return Result.waiting(store.update(run.pause(PauseReason.REBASE_PAUSED, message("The target rebase could not start", detail), now)));
        }
    }

    Result advance(CiAutofixRun run, CiHeadSnapshot snapshot, Instant now)
    {
        BranchRebase rebase = rebaseService.get(BranchRebaseId.valueOf(run.currentRebaseId().orElseThrow()));
        verifyBranchRebaseScope(run, rebase, rebase.baseSha());
        if (!rebase.baseSha().equals(snapshot.baseSha())) {
            // Finish the already-started exact rebase. A newer base is handled before the next fix action.
            log.debug("CI Autofix run {} is finishing rebase {} before observing newer base {}", run.id(), rebase.id(), snapshot.baseSha());
        }
        if (rebase.status() == BranchRebase.Status.RUNNING) {
            ownership.require(run);
            rebase = rebaseService.advance(rebase.id());
        }
        if (rebase.status() == BranchRebase.Status.FINISHED) {
            Result finished = finishedBranchRebase(run, rebase, now);
            return rebase.baseSha().equals(snapshot.baseSha()) ? finished : Result.waiting(finished.run());
        }
        return switch (rebase.status()) {
            case RUNNING -> Result.waiting(run);
            case PAUSED -> Result.waiting(store.update(run.pause(
                    PauseReason.REBASE_PAUSED,
                    message("The target rebase is paused", rebase.summary().orElse("Inspect the worktree")),
                    now)));
            case FINISHED -> throw new AssertionError("finished rebase was handled above");
        };
    }

    private Result finishedBranchRebase(CiAutofixRun run, BranchRebase rebase, Instant now)
    {
        if (rebase.finishReason().filter(BranchRebase.FinishReason.COMPLETED::equals).isEmpty()) {
            CiAutofixRun cleared = run.currentRebaseId().isPresent() ? run.clearBranchRebase(rebase.id().toString(), now) : run;
            return Result.waiting(store.update(cleared.pause(PauseReason.REBASE_PAUSED, "The program-owned target rebase was cancelled", now)));
        }
        CiAutofixRun prepared = run.currentRebaseId().isPresent()
                ? run.completeBranchRebase(rebase.id().toString(), rebase.baseSha(), now)
                : run.observeBase(run.expectedRemoteHead(), rebase.baseSha(), now);
        return Result.ready(store.update(prepared));
    }

    CiAutofixRun resume(CiAutofixRun run, String message)
    {
        BranchRebase rebase = rebaseService.get(BranchRebaseId.valueOf(run.currentRebaseId().orElseThrow()));
        verifyBranchRebaseScope(run, rebase, rebase.baseSha());
        if (rebase.status() == BranchRebase.Status.PAUSED) {
            ownership.require(run);
            rebase = rebaseService.sendMessage(rebase.id(), message.strip());
        }
        if (rebase.status() == BranchRebase.Status.PAUSED) {
            return run;
        }
        Instant now = Instant.now(clock);
        CiAutofixRun resumed = run.resume(now);
        if (rebase.status() == BranchRebase.Status.FINISHED) {
            return finishedBranchRebase(resumed, rebase, now).run();
        }
        return store.update(resumed);
    }

    void cancel(CiAutofixRun run)
    {
        ownership.require(run);
        run.currentRebaseId().ifPresent(value -> rebaseService.cancel(BranchRebaseId.valueOf(value)));
    }

    void cleanup(CiAutofixRun run)
    {
        if (!gitService.removeSynchronizedBase(
                synchronizeBaseCommand(run, run.latestObservedBaseSha()))) {
            log.debug("Private CI base branch remains for run {}", run.id());
        }
    }

    private void verifyBranchRebaseScope(CiAutofixRun run, BranchRebase rebase, String baseSha)
    {
        TaskWorktree worktree = repairWorkspace.worktree(run);
        if (!rebase.agentTaskId().equals(run.agentTaskId().orElseThrow())
                || !rebase.repository().equals(RepoRef.of(
                        worktree.physicalRepository().owner(), worktree.physicalRepository().name()))
                || !rebase.worktree().equals(worktree.canonicalWorktree())
                || !rebase.workBranch().equals(worktree.generatedBranch())
                || !rebase.baseBranch().equals(localBaseBranch(run))
                || !rebase.baseSha().equals(baseSha)) {
            throw new CiAutofixConflictException("Branch rebase is outside the CI Autofix scope");
        }
    }

    private static String rebaseKey(CiAutofixRun run, String localHead, String baseSha)
    {
        return "ci-rebase:" + run.id() + ":" + localHead + ":" + baseSha;
    }

    private static String localBaseBranch(CiAutofixRun run)
    {
        return "shifting/ci-base/" + run.id();
    }

    private SynchronizeCiBaseCommand synchronizeBaseCommand(CiAutofixRun run, String baseSha)
    {
        WorktreeSnapshot worktree = repairWorkspace.inspectWorktree(run);
        WorkspaceRepositoryContext workspace = repairWorkspace.requireWorkspace(run);
        return new SynchronizeCiBaseCommand(
                workspace.workspaceId(),
                worktree.worktree().canonicalWorktree(),
                worktree.worktree().physicalRepository(),
                worktree.worktree().generatedBranch(),
                workspace.sourceRemote(),
                new RepositoryIdentity(run.scope().pullRequest().owner(), run.scope().pullRequest().repo()),
                repairWorkspace.webBaseUrl(run),
                run.scope().baseRef(),
                baseSha,
                localBaseBranch(run));
    }

    private static String message(String prefix, String detail)
    {
        return detail.isBlank() ? prefix : ellipsize(prefix + ": " + detail, 8 * 1024);
    }

    record Result(CiAutofixRun run, boolean ready)
    {
        private static Result ready(CiAutofixRun run)
        {
            return new Result(run, true);
        }

        private static Result waiting(CiAutofixRun run)
        {
            return new Result(run, false);
        }
    }
}
