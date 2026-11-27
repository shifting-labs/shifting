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

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.ci.CiAutofixService.Remote;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixAttempt;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixAttempt.CiResult;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun.Warning;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRunId;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixStore;
import io.github.shiftinglabs.shifting.core.ci.CiHeadSnapshot;
import io.github.shiftinglabs.shifting.core.ci.CiJob;
import io.github.shiftinglabs.shifting.core.ci.CiRun;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Function;

import static com.google.common.base.Ascii.truncate;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;

/** Tracks the failed jobs a run's base branch also fails, per run and head, until the run finishes. */
final class CiInheritedFailures
{
    // The service's logger, so logging settings that name the service still cover these lines.
    private static final Logger log = LoggerFactory.getLogger(CiAutofixService.class);

    private final CiAutofixStore store;
    private final Function<CiAutofixRun, Remote> remotes;
    private final ConcurrentMap<CiAutofixRunId, InheritedFailures> inheritedFailures = new ConcurrentHashMap<>();

    CiInheritedFailures(CiAutofixStore store, Function<CiAutofixRun, Remote> remotes)
    {
        this.store = requireNonNull(store, "store is null");
        this.remotes = requireNonNull(remotes, "remotes is null");
    }

    void remove(CiAutofixRunId runId)
    {
        inheritedFailures.remove(runId);
    }

    /**
     * Leaves failures that the base branch's latest run also has to whoever broke the base. When nothing else fails, the run
     * waits for the next push; otherwise it repairs the rest. The first sighting at a head records the warning the user is
     * notified with and ends this step.
     */
    Optional<CiAutofixRun> leave(CiAutofixRun run, CiHeadSnapshot snapshot, Instant now)
    {
        if (!repairDue(run, snapshot)) {
            return Optional.empty();
        }
        Map<Long, String> inherited;
        try {
            inherited = inheritedFailures(run, snapshot);
        }
        catch (RuntimeException failure) {
            log.warn("Cannot compare CI Autofix run {} with its base branch; retrying on the next check", run.id(), failure);
            return Optional.of(run);
        }
        if (inherited.isEmpty()) {
            return Optional.empty();
        }
        boolean only = snapshot.actionableFailures().stream().allMatch(job -> inherited.containsKey(job.id()));
        String code = (only ? CiAutofixRun.BASE_ONLY_WARNING : CiAutofixRun.BASE_ALSO_WARNING) + snapshot.headSha();
        if (run.warnings().stream().noneMatch(warning -> warning.code().equals(code))) {
            String message = truncate("Already failing on " + run.scope().baseRef() + (only ? ", so CI Autofix waits for the next push: " : ", so CI Autofix fixes only the rest: ")
                    + String.join(", ", inherited.values()) + ".", 2000, "…");
            return Optional.of(store.update(run.addWarning(new Warning(code, message, now), now)));
        }
        return only ? Optional.of(run) : Optional.empty();
    }

    /** Whether the current failures are ones the run would start repairing now, rather than the result of a repair in progress. */
    private static boolean repairDue(CiAutofixRun run, CiHeadSnapshot snapshot)
    {
        if (snapshot.actionableFailures().isEmpty()) {
            return false;
        }
        if (run.attempts().isEmpty()) {
            return true;
        }
        CiAutofixAttempt attempt = run.attempts().getLast();
        return attempt.pushedSha().isPresent() && attempt.observedCiResult() == CiResult.FAILED;
    }

    /** Failed jobs, by ID, that also failed in the latest completed run of the same definition on the base branch. */
    private Map<Long, String> inheritedFailures(CiAutofixRun run, CiHeadSnapshot snapshot)
    {
        Set<Long> failing = snapshot.actionableFailures().stream().map(CiJob::id).collect(toImmutableSet());
        InheritedFailures known = inheritedFailures.get(run.id());
        if (known != null && known.headSha().equals(snapshot.headSha()) && known.failingJobs().equals(failing)) {
            return known.inherited();
        }
        Remote remote = remotes.apply(run);
        ImmutableMap.Builder<Long, String> inherited = ImmutableMap.builder();
        for (CiRun workflow : snapshot.runs()) {
            List<CiJob> failed = workflow.jobs().stream().filter(CiJob::actionableFailure).collect(toImmutableList());
            if (failed.isEmpty()) {
                continue;
            }
            Set<String> onBase = remote.integration().ci().failedJobsOnBranch(remote.target(), workflow.definitionId(), run.scope().baseRef());
            failed.stream().filter(job -> onBase.contains(job.name())).forEach(job -> inherited.put(job.id(), workflow.name() + " / " + job.name()));
        }
        Map<Long, String> result = inherited.buildOrThrow();
        inheritedFailures.put(run.id(), new InheritedFailures(snapshot.headSha(), failing, result));
        return result;
    }

    List<String> forPrompt(CiAutofixRun run, CiHeadSnapshot snapshot)
    {
        try {
            return ImmutableList.copyOf(inheritedFailures(run, snapshot).values());
        }
        catch (RuntimeException failure) {
            log.warn("Cannot compare CI Autofix run {} with its base branch before a repair", run.id(), failure);
            return ImmutableList.of();
        }
    }

    private record InheritedFailures(String headSha, Set<Long> failingJobs, Map<Long, String> inherited) {}
}
