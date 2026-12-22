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
package io.github.shiftinglabs.shifting.app.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskState;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.BridgeResolver;
import io.github.shiftinglabs.shifting.agent.spi.CiDescriptionProposal;
import io.github.shiftinglabs.shifting.agent.spi.PullRequestCiBridge;
import io.github.shiftinglabs.shifting.app.ci.CiAutofixService;
import io.github.shiftinglabs.shifting.app.service.ci.CiLogExcerpt;
import io.github.shiftinglabs.shifting.app.service.ci.CiLogReader;
import io.github.shiftinglabs.shifting.app.service.ci.CiRawLogPage;
import io.github.shiftinglabs.shifting.app.service.ci.CiRawLogStore;
import io.github.shiftinglabs.shifting.app.service.ci.ReadCiLogQuery;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingIntegrations;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.workspace.ManagedWorktreeService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixStore;
import io.github.shiftinglabs.shifting.core.ci.CiHeadSnapshot;
import io.github.shiftinglabs.shifting.core.ci.CiJob;
import io.github.shiftinglabs.shifting.core.ci.CiRun;
import io.github.shiftinglabs.shifting.core.domain.PrCheckRunState;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.hosting.HostingIntegration;
import io.github.shiftinglabs.shifting.core.hosting.HostingTarget;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestTaskStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkState;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/** Reads CI evidence through the task's existing worktree, upstream PR association and workspace hosting route. */
@Component
public class PullRequestCiBridgeResolverImpl
        implements BridgeResolver<PullRequestCiBridge>
{
    private static final Logger log = LoggerFactory.getLogger(PullRequestCiBridgeResolverImpl.class);
    private static final int MAXIMUM_CANDIDATES = 20;
    private static final int MAXIMUM_LOG_BYTES = 1024 * 1024;
    private static final int SUMMARY_BUDGET = 30_000;

    private final AgentTaskStore tasks;
    private final WorkspaceStore workspaces;
    private final ManagedWorktreeService worktrees;
    private final PullRequestStore pullRequests;
    private final PullRequestTaskStore assignments;
    private final PullRequestService pullRequestCatalog;
    private final PrDetailStore details;
    private final WorkspaceHostingService hosting;
    private final HostingIntegrations integrations;
    private final ObjectMapper objectMapper;
    private final CiRawLogStore rawLogs;
    private final CiAutofixStore ciRuns;
    private final AgentTurnStore turns;
    private final ObjectProvider<CiAutofixService> ciAutofix;

    public PullRequestCiBridgeResolverImpl(
            AgentTaskStore tasks, WorkspaceStore workspaces, ManagedWorktreeService worktrees,
            PullRequestStore pullRequests, PullRequestService pullRequestCatalog, PrDetailStore details, WorkspaceHostingService hosting,
            HostingIntegrations integrations, ObjectMapper objectMapper, CiRawLogStore rawLogs, CiAutofixStore ciRuns,
            AgentTurnStore turns, ObjectProvider<CiAutofixService> ciAutofix, PullRequestTaskStore assignments)
    {
        this.assignments = requireNonNull(assignments, "assignments is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.worktrees = requireNonNull(worktrees, "worktrees is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.pullRequestCatalog = requireNonNull(pullRequestCatalog, "pullRequestCatalog is null");
        this.details = requireNonNull(details, "details is null");
        this.hosting = requireNonNull(hosting, "hosting is null");
        this.integrations = requireNonNull(integrations, "integrations is null");
        this.objectMapper = requireNonNull(objectMapper, "objectMapper is null");
        this.rawLogs = requireNonNull(rawLogs, "rawLogs is null");
        this.ciRuns = requireNonNull(ciRuns, "ciRuns is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.ciAutofix = requireNonNull(ciAutofix, "ciAutofix is null");
    }

    @Override
    public Optional<PullRequestCiBridge> resolve(String taskId)
    {
        TaskId id = TaskId.valueOf(taskId);
        return eligibleTask(id).map(task -> {
            Optional<Function<CiDescriptionProposal, String>> propose = task.permissionPolicy() == AgentPermissionPolicy.CI_AUTOFIX
                    ? turns.findActive(id).map(turn -> proposal -> {
                        ciAutofix.getObject().proposeDescription(id, turn.id(), proposal);
                        return "Description proposal saved. Shifting will apply and verify it after this turn completes; this tool has not changed the pull request.";
                    }) : Optional.empty();
            return new PullRequestCiBridge(jobId -> read(id, jobId), (logId, offset) -> readRaw(id, logId, offset), PullRequestCiBridge.INSTRUCTION, propose,
                    task.permissionPolicy() == AgentPermissionPolicy.CI_AUTOFIX ? turns.findActive(id).map(turn -> (jobId, reason) -> {
                        ciAutofix.getObject().requestRerun(id, turn.id(), jobId, reason);
                        return "Rerun assessment saved. Shifting will consider one failed-job rerun after this turn; this tool has not rerun CI.";
                    }) : Optional.empty());
        });
    }

    private Optional<AgentTask> eligibleTask(TaskId taskId)
    {
        return tasks.find(taskId)
                .filter(task -> task.state() == TaskState.OPEN)
                .filter(task -> task.workspaceId().flatMap(workspaces::findById).isPresent())
                .filter(task -> (task.interactive() && !task.permissionPolicy().unattended()) || task.permissionPolicy() == AgentPermissionPolicy.CI_AUTOFIX)
                .filter(task -> task.taskWorktree().isPresent() && task.worktreeRemovedAt().isEmpty());
    }

    private Optional<Scope> scope(TaskId taskId)
    {
        return eligibleTask(taskId).flatMap(task -> {
            TaskWorktree worktree = task.taskWorktree().orElseThrow();
            if (task.permissionPolicy() == AgentPermissionPolicy.CI_AUTOFIX) {
                return ciRuns.findByAgentTaskId(taskId.toString())
                        .filter(run -> run.status() != CiAutofixRun.Status.FINISHED && run.scope().workspaceId().equals(worktree.workspaceId()))
                        .filter(run -> run.scope().physicalRepository().equals(physicalRepository(worktree)))
                        .map(run -> new Scope(worktree, RepoRef.of(run.scope().pullRequest().owner(), run.scope().pullRequest().repo()), run.scope().headRepository(),
                                ImmutableList.of(run.scope().headRef()), Optional.of(run.scope().pullRequest()), Optional.of(run.expectedRemoteHead())));
            }
            return workspaces.findById(worktree.workspaceId())
                    .filter(workspace -> workspace.selectedRepository().fullName().equalsIgnoreCase(physicalRepository(worktree).fullName()))
                    .map(workspace -> {
                        Optional<PullRequestRef> assigned = assignments.findByTaskId(taskId.toString())
                                .filter(link -> link.taskId().equals(taskId.toString()) && link.workspaceId().equals(worktree.workspaceId())
                                        && link.repo().equalsIgnoreCase(workspace.monitoredRepository().fullName()))
                                .map(link -> PullRequestRef.of(workspace.monitoredRepository().owner(), workspace.monitoredRepository().repo(), link.number()));
                        return new Scope(worktree, workspace.monitoredRepository(), physicalRepository(worktree),
                                Stream.concat(Stream.of(worktree.generatedBranch()), worktrees.currentBranch(worktree).stream())
                                        .distinct().collect(toImmutableList()), assigned, Optional.empty());
                    });
        });
    }

    private String read(TaskId taskId, Optional<Long> jobId)
    {
        requireNonNull(jobId, "jobId is null");
        try {
            Optional<Scope> resolved = scope(taskId);
            if (resolved.isEmpty()) {
                return message("unavailable", "The task is no longer open with an available worktree.");
            }
            Scope scope = resolved.orElseThrow();
            Remote remote = remote(scope.worktree().workspaceId());
            List<Candidate> candidates;
            if (scope.pullRequest().isPresent()) {
                CiHeadSnapshot head = remote.inspect(scope.pullRequest().orElseThrow().number());
                if (!head.pullRequest().equals(scope.pullRequest().orElseThrow()) || !matches(scope, head)) {
                    return message("stale", "The pull request no longer matches this task's authorized scope.");
                }
                long rowId = scope.expectedHead().isPresent() ? -1 : pullRequests.findIdByRepoAndNumber(head.pullRequest().repoFullName(), head.pullRequest().number()).orElse(-1L);
                candidates = ImmutableList.of(new Candidate(rowId, head));
            }
            else {
                // A cached match cannot rule out another matching PR created since the panel refreshed.
                for (String branch : scope.branches()) {
                    pullRequestCatalog.syncRepositoryBranch(scope.worktree().workspaceId(), scope.worktree().physicalRepository().owner(), branch);
                }
                candidates = candidates(remote, scope);
            }
            if (!scope(taskId).filter(scope::equals).isPresent()) {
                return message("unavailable", "The task or worktree changed while reading its pull request.");
            }
            if (candidates.isEmpty()) {
                return message("no_pull_request", "No open pull request is associated with this task's current or generated branch.");
            }
            if (candidates.size() != 1) {
                return message("ambiguous_pull_request", "More than one open pull request matches this task's branches.");
            }
            Candidate candidate = candidates.getFirst();
            return jobId.isPresent() ? readLog(taskId, remote, scope, candidate.head(), jobId.orElseThrow()) : overview(taskId, remote, scope, candidate);
        }
        catch (RuntimeException failure) {
            // Provider exceptions can contain authenticated URLs or response bodies; never pass them to the model.
            log.warn("Cannot read pull request CI evidence for task {}: {}", taskId, failure.toString());
            return message("unavailable", "Shifting could not verify the current pull request or read its CI evidence. Try again later.");
        }
    }

    private Remote remote(String workspaceId)
    {
        HostingTarget target = hosting.storedRead(workspaceId).target();
        return new Remote(integrations.of(target), target);
    }

    private List<Candidate> candidates(Remote remote, Scope scope)
    {
        List<PullRequest> rows = scope.branches().stream()
                .flatMap(branch -> pullRequests.findByHeadRef(scope.repository().fullName(), branch).stream())
                .filter(row -> row.repo().equalsIgnoreCase(scope.repository().fullName()) && scope.branches().contains(row.headRef()))
                .filter(row -> "open".equalsIgnoreCase(row.state()))
                .distinct().limit(MAXIMUM_CANDIDATES + 1).collect(toImmutableList());
        checkState(rows.size() <= MAXIMUM_CANDIDATES, "Too many task pull request candidates");
        ImmutableList.Builder<Candidate> matches = ImmutableList.builder();
        for (PullRequest row : rows) {
            PullRequestRef ref = PullRequestRef.of(scope.repository().owner(), scope.repository().repo(), row.number());
            CiHeadSnapshot head = remote.inspect(row.number());
            if (head.pullRequest().equals(ref) && matches(scope, head)) {
                matches.add(new Candidate(row.id(), head));
            }
        }
        return matches.build();
    }

    private static boolean matches(Scope scope, CiHeadSnapshot head)
    {
        return head.open()
                && head.pullRequest().repoFullName().equalsIgnoreCase(scope.repository().fullName())
                // Imported PR tasks have a generated local branch independent of the remote PR branch.
                && (scope.pullRequest().isPresent() && scope.expectedHead().isEmpty()
                || head.headRepository().fullName().equalsIgnoreCase(scope.headRepository().fullName())
                        && scope.branches().contains(head.headRef())
                        && scope.expectedHead().map(head.headSha()::equals).orElse(true));
    }

    private String overview(TaskId taskId, Remote remote, Scope scope, Candidate candidate)
    {
        CiHeadSnapshot head = candidate.head();
        ObjectNode result = anchor(head);
        ObjectNode ci = result.putObject("ci")
                .put("green", head.green()).put("pending", head.pending()).put("requiredChecksVerified", false)
                .put("runsOmitted", head.runs().size()).put("jobsOmitted", head.jobs().size());
        ArrayNode runs = ci.putArray("runs");
        int includedJobs = 0;
        for (CiRun run : head.runs().stream()
                .sorted(Comparator.comparing((CiRun each) -> each.jobs().stream().anyMatch(CiJob::actionableFailure)).reversed()).toList()) {
            ObjectNode value = run(run);
            ArrayNode jobs = value.putArray("jobs");
            runs.add(value);
            if (json(result).length() > SUMMARY_BUDGET) {
                runs.remove(runs.size() - 1);
                break;
            }
            for (CiJob job : run.jobs().stream().sorted(Comparator.comparing(CiJob::actionableFailure).reversed()).toList()) {
                jobs.add(job(job));
                if (json(result).length() > SUMMARY_BUDGET) {
                    jobs.remove(jobs.size() - 1);
                    break;
                }
                includedJobs++;
            }
        }
        ci.put("runsOmitted", head.runs().size() - runs.size());
        ci.put("jobsOmitted", head.jobs().size() - includedJobs);
        cachedChecks(result, candidate);
        if (scope.expectedHead().isPresent()) {
            String description = remote.integration().contents().description(remote.target(), head.pullRequest().number());
            text(result, "description", description, 60_000);
        }
        if (!scope(taskId).filter(scope::equals).isPresent()) {
            return message("unavailable", "The task or worktree changed while reading its CI evidence.");
        }
        return json(result);
    }

    private void cachedChecks(ObjectNode result, Candidate candidate)
    {
        CiHeadSnapshot head = candidate.head();
        ObjectNode cached = result.putObject("cachedChecks").put("available", false).put("cached", true).put("checksComplete", false);
        if (candidate.rowId() < 0) {
            return;
        }
        Optional<StoredPrDetail> stored = details.find(candidate.rowId()).filter(value -> head.headSha().equals(value.raw().headSha()));
        if (stored.isEmpty()) {
            return;
        }
        StoredPrDetail detail = stored.orElseThrow();
        cached.put("available", true).put("checksComplete", detail.checkRunsComplete());
        cached.put("syncedAt", details.findSyncedAt(head.pullRequest().repoFullName(), head.pullRequest().number()).map(Instant::toString).orElse(null));
        cached.put("headSha", head.headSha()).put("checksOmitted", detail.checkRuns().size());
        ArrayNode checks = cached.putArray("checks");
        for (PrCheckRunState check : detail.checkRuns().stream()
                .sorted(Comparator.comparing((PrCheckRunState value) -> "success".equals(value.conclusion()))).toList()) {
            ObjectNode value = objectMapper.createObjectNode().put("id", check.remoteId());
            text(value, "name", check.name(), 500);
            text(value, "status", check.status(), 100);
            text(value, "conclusion", check.conclusion(), 100);
            text(value, "source", check.source(), 100);
            text(value, "detailsUrl", check.detailsUrl(), 1000);
            checks.add(value);
            cached.put("checksOmitted", detail.checkRuns().size() - checks.size());
            if (json(result).length() > PullRequestCiBridge.MAXIMUM_OUTPUT_LENGTH - 1000) {
                checks.remove(checks.size() - 1);
                cached.put("checksOmitted", detail.checkRuns().size() - checks.size());
                break;
            }
        }
    }

    private String readLog(TaskId taskId, Remote remote, Scope scope, CiHeadSnapshot head, long jobId)
    {
        // A partial rerun retains the latest result of jobs that were not rerun, including earlier-attempt failures.
        Optional<CiRun> found = head.runs().stream()
                .filter(run -> run.jobs().stream().anyMatch(job -> job.id() == jobId && job.actionableFailure()))
                .findFirst();
        if (found.isEmpty()) {
            return message("unknown_job", "No current failed CI job in this task's pull request matches that jobId.");
        }
        CiRun run = found.orElseThrow();
        CiJob job = run.jobs().stream().filter(value -> value.id() == jobId).findFirst().orElseThrow();
        ReadCiLogQuery query = new ReadCiLogQuery(taskId, head.pullRequest(), run, job, MAXIMUM_LOG_BYTES);
        Optional<String> unavailable = rawLogs.cache(remote.target(), remote.integration().ci(), query);
        List<String> annotations = remote.integration().ci().failureNotes(remote.target(), head.pullRequest().number(), job.id());
        Optional<String> logId = unavailable.isEmpty() ? Optional.of(CiRawLogStore.id(query)) : Optional.empty();
        String contents = logId.map(id -> rawLogs.read(taskId, id)).orElse("");
        CiHeadSnapshot after = remote.inspect(head.pullRequest().number());
        if (!scope(taskId).filter(scope::equals).isPresent()) {
            return message("unavailable", "The task or worktree changed while reading the CI log.");
        }
        if (!matches(scope, after) || !head.pullRequest().equals(after.pullRequest())
                || !head.headSha().equals(after.headSha()) || !head.headRef().equals(after.headRef())
                || !head.baseRef().equals(after.baseRef())
                || !head.baseSha().equals(after.baseSha())
                || after.runs().stream().noneMatch(value -> value.id() == run.id() && value.attempt() == run.attempt()
                        && value.jobs().stream().anyMatch(current -> current.id() == job.id() && current.attempt() == job.attempt() && current.actionableFailure()))) {
            return message("stale", "The pull request head or CI run attempt changed while reading the log. Read the current CI summary again.");
        }
        List<String> terminalErrors = CiLogReader.terminalErrors(contents);
        ObjectNode result = anchor(head);
        ObjectNode log = result.putObject("log").put("jobId", job.id()).put("runId", run.id()).put("attempt", job.attempt())
                .put("unavailableReason", unavailable.orElse(null)).put("rawLogId", logId.orElse(null));
        annotations.forEach(log.putArray("failureNotes")::add);
        ArrayNode errors = log.putArray("terminalErrorLines");
        log.put("terminalErrorLinesOmitted", terminalErrors.size());
        for (String error : terminalErrors) {
            errors.add(error);
            if (json(result).length() > SUMMARY_BUDGET) {
                errors.remove(errors.size() - 1);
                break;
            }
        }
        log.put("terminalErrorLinesOmitted", terminalErrors.size() - errors.size());
        int excerptBudget = PullRequestCiBridge.MAXIMUM_OUTPUT_LENGTH - json(result).length() - 1024;
        while (true) {
            CiLogExcerpt excerpt = CiLogExcerpt.from(contents, Math.min(32 * 1024, excerptBudget), excerptBudget);
            log.put("excerpt", excerpt.text()).put("diagnosticsMatched", excerpt.diagnosticsMatched())
                    .put("excerptCompacted", excerpt.compacted())
                    .put("truncated", excerpt.compacted() || errors.size() < terminalErrors.size())
                    .put("message", unavailable.orElseGet(() -> excerpt.diagnosticsMatched()
                            ? "Error blocks selected from the cached raw log. Use read_ci_raw_log with logId set to rawLogId for complete evidence."
                            : "No diagnostic keywords or stack trace matched. Only the log tail (at most 32 KiB) is shown. "
                                    + "Call read_ci_raw_log with logId set to rawLogId for the full cached log."));
            if (json(result).length() <= PullRequestCiBridge.MAXIMUM_OUTPUT_LENGTH) {
                return json(result);
            }
            excerptBudget = Math.max(1, excerptBudget / 2);
        }
    }

    private String readRaw(TaskId taskId, String logId, long offset)
    {
        try {
            Optional<Scope> before = scope(taskId);
            if (before.isEmpty()) {
                return message("unavailable", "The task worktree is no longer available.");
            }
            int budget = 32 * 1024;
            while (true) {
                CiRawLogPage page = rawLogs.page(taskId, logId, offset, budget);
                if (!scope(taskId).equals(before)) {
                    return message("unavailable", "The task worktree changed while reading its cached raw log.");
                }
                boolean complete = page.nextOffset() == page.totalBytes();
                ObjectNode result = objectMapper.createObjectNode().put("status", "available").put("untrusted", true)
                        .put("logId", logId).put("offset", offset).put("totalBytes", page.totalBytes()).put("complete", complete).put("text", page.text());
                if (complete) {
                    result.putNull("nextOffset");
                }
                else {
                    result.put("nextOffset", page.nextOffset());
                }
                String json = json(result);
                if (json.length() <= PullRequestCiBridge.MAXIMUM_OUTPUT_LENGTH) {
                    return json;
                }
                budget = Math.max(4, budget / 2);
            }
        }
        catch (RuntimeException failure) {
            return message("unavailable", "No readable cached raw log at this offset. Request the error log first, then use its logId and returned nextOffset.");
        }
    }

    private ObjectNode anchor(CiHeadSnapshot head)
    {
        ObjectNode result = objectMapper.createObjectNode().put("status", "available").put("untrusted", true).put("observedAt", Instant.now().toString());
        ObjectNode pr = result.putObject("pullRequest").put("number", head.pullRequest().number());
        text(pr, "repository", head.pullRequest().repoFullName(), 500);
        text(pr, "url", head.url(), 1000);
        text(pr, "headRepository", head.headRepository().fullName(), 500);
        text(pr, "headRef", head.headRef(), 500);
        pr.put("headSha", head.headSha()).put("baseSha", head.baseSha());
        text(pr, "baseRef", head.baseRef(), 500);
        return result;
    }

    private ObjectNode run(CiRun run)
    {
        ObjectNode result = objectMapper.createObjectNode().put("id", run.id()).put("attempt", run.attempt())
                .put("status", run.status()).put("conclusion", run.conclusion().orElse(null));
        text(result, "name", run.name(), 500);
        return result;
    }

    private ObjectNode job(CiJob job)
    {
        ObjectNode result = objectMapper.createObjectNode().put("id", job.id()).put("attempt", job.attempt())
                .put("status", job.status()).put("conclusion", job.conclusion().orElse(null));
        text(result, "name", job.name(), 500);
        ArrayNode steps = result.putArray("failedSteps");
        job.failedSteps().stream().limit(5).forEach(step -> steps.add(step.name()));
        result.put("failedStepsOmitted", Math.max(0, job.failedSteps().size() - steps.size()));
        return result;
    }

    private String message(String status, String message)
    {
        return json(objectMapper.createObjectNode().put("status", status).put("untrusted", true).put("message", message));
    }

    private static void text(ObjectNode node, String field, String value, int maximum)
    {
        if (value == null) {
            node.putNull(field);
            return;
        }
        int end = Math.min(value.length(), maximum);
        if (end < value.length() && end > 0 && Character.isHighSurrogate(value.charAt(end - 1))) {
            end--;
        }
        node.put(field, value.substring(0, end));
        node.put(field + "Truncated", end < value.length());
    }

    private String json(ObjectNode value)
    {
        try {
            return objectMapper.writeValueAsString(value);
        }
        catch (JsonProcessingException failure) {
            throw new IllegalStateException("Unable to encode pull request CI evidence", failure);
        }
    }

    private static RepoRef physicalRepository(TaskWorktree worktree)
    {
        return RepoRef.of(worktree.physicalRepository().owner(), worktree.physicalRepository().name());
    }

    private record Scope(
            TaskWorktree worktree, RepoRef repository, RepoRef headRepository, List<String> branches,
            Optional<PullRequestRef> pullRequest, Optional<String> expectedHead) {}

    private record Candidate(long rowId, CiHeadSnapshot head) {}

    private record Remote(HostingIntegration integration, HostingTarget target)
    {
        private CiHeadSnapshot inspect(int number)
        {
            return integration.ci().inspect(target, number);
        }
    }
}
