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
package io.github.shiftinglabs.shifting.agent.core.impl;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.codej.Tool;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.BuildCacheRoots;
import io.github.shiftinglabs.shifting.agent.core.CherryPickCommands;
import io.github.shiftinglabs.shifting.agent.core.CodeQueryService;
import io.github.shiftinglabs.shifting.agent.core.SessionRefs;
import io.github.shiftinglabs.shifting.agent.core.TaskToolCatalog;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TemporaryRoots;
import io.github.shiftinglabs.shifting.agent.spi.AgentApprovalHandler;
import io.github.shiftinglabs.shifting.agent.spi.AgentCommandPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionScope;
import io.github.shiftinglabs.shifting.agent.spi.CodeQuery;
import io.github.shiftinglabs.shifting.agent.spi.CodeQueryBridge;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalDecision;
import io.github.shiftinglabs.shifting.agent.spi.ReviewBridge;
import io.github.shiftinglabs.shifting.agent.spi.SessionAccess;
import io.github.shiftinglabs.shifting.agent.spi.SessionTools;

import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/** Builds a session's permissions, tools and instructions without owning its turn lifecycle. */
final class AgentSessionPolicy
{
    static final String CODE_QUERY_INSTRUCTIONS = """
            Shifting provides code_query for Java, Go and Rust in this task's own working copy. \
            It shares the IDE's language services. Use SYMBOLS for a name search, DOCUMENT_SYMBOLS \
            for an outline, or DEFINITIONS, REFERENCES, IMPLEMENTATIONS, INCOMING_CALLS and \
            OUTGOING_CALLS at a source position. DIAGNOSTICS reads currently published diagnostics; \
            no diagnostics is not proof of a successful build or test. Always name a repository-relative \
            source path to activate its language. Positions and ranges use one-based lines and UTF-16 \
            columns. Read current source before choosing a position. Supply a limit from 1 to 200. \
            SYMBOLS also requires query; positional operations require line and column. \
            Results include task, revision and working-copy fingerprint. They cover imported projects \
            and can be partial while indexing. Check status and truncation, inspect the actual source, \
            and use compiler/test/runtime evidence for correctness. Stale or unsaved results must be \
            retried after the source is reconciled. If unavailable or unsupported, continue with normal \
            source and text search; do not install or start another index. This is not natural-language \
            architecture search or a repository dependency graph. Use ordinary source search for those \
            questions and never describe text matches as semantic callers.""";

    private static final List<String> UNSANDBOXED_MAVEN = ImmutableList.of("mvn *", "./mvnw *", "mvnd *");
    private static final List<String> DOCKER_SOCKETS = ImmutableList.of("/var/run/docker.sock", "~/.docker/run/docker.sock", "~/.orbstack/run/docker.sock");

    private final CodeQueryService codeQueries;
    private final Function<AgentTask, String> managedInstructions;
    private final TaskToolCatalog taskTools;
    private final Map<String, String> environment;

    AgentSessionPolicy(CodeQueryService codeQueries, Function<AgentTask, String> managedInstructions, TaskToolCatalog taskTools, Map<String, String> environment)
    {
        this.codeQueries = requireNonNull(codeQueries, "codeQueries is null");
        this.managedInstructions = requireNonNull(managedInstructions, "managedInstructions is null");
        this.taskTools = requireNonNull(taskTools, "taskTools is null");
        this.environment = ImmutableMap.copyOf(environment);
    }

    static SessionAccess access(AgentTask task, AgentPermissionPolicy policy)
    {
        // A CI repair writes its development task's checkout; branch admission keeps the two from writing at once.
        return task.taskWorktree().isPresent() && !task.ownsWorktree() && policy != AgentPermissionPolicy.CI_AUTOFIX
                ? SessionAccess.REVIEW_READ_ONLY : SessionAccess.FULL;
    }

    AgentSessionContext context(AgentTask task, AgentTurn turn, AgentApprovalHandler approvals)
    {
        AgentTurnSettings settings = turn.settings().orElseThrow();
        SessionAccess access = access(task, settings.permissionPolicy());
        String taskId = task.id().toString();
        boolean full = access == SessionAccess.FULL;
        boolean antigravity = task.laneId().usesAntigravity();
        boolean cherryPick = settings.permissionPolicy() == AgentPermissionPolicy.CHERRY_PICK;
        boolean network = full && !cherryPick;
        boolean review = taskTools.review(taskId);
        // Asked of every session, for a yes is also kept for the other agents on the same change. A repair, a cherry-pick or a review in the
        // developer's checkout has no command line of the host and no push anyway, and keeps its own orders.
        boolean given = taskTools.privateGiven(task) && full && settings.permissionPolicy() == AgentPermissionPolicy.AUTO;
        // Work held for the user has no command line of the host and no push either, so only their click sends it.
        boolean held = full && turn.publicationHeld();
        // Neither side of an early backport may write to the other or read it there, so Shifting publishes for both.
        boolean hostClosed = taskTools.hostClosed(task);
        AgentPermissionScope base = new AgentPermissionScope(settings.permissionPolicy(), access, review, given || held || full && (hostClosed || taskTools.issueBound(taskId)))
                .withReviewSandboxedCommands(given)
                .withHostClosed(hostClosed)
                .withClosedFolders(taskTools.closedFolders(task));
        // Shifting's command rules lead the agent's instructions and tell Claude's own reviewer what to refuse.
        AgentPermissionScope scope = AgentCommandPolicy.apply(base
                // Development and CI repair download dependencies while they build; a cherry-pick never needs the network.
                .withNetwork(network)
                // Maven's resolver cannot log in to Claude's sandbox proxy, so a build runs Maven outside it; code under review stays in.
                .withUnsandboxedCommands(network && !review ? UNSANDBOXED_MAVEN : ImmutableList.of())
                // Build tools such as Testcontainers connect directly to Docker, without invoking its CLI.
                .withUnixSockets(network ? DOCKER_SOCKETS : ImmutableList.of())
                // A session that downloads dependencies fills the user's build caches; an attended one may also use the
                // host's temporary folders, which an unattended one could leave scripts in for later builds.
                .withWritableRoots(ImmutableList.<Path>builder()
                        // A review's Maven fills a repository of its own, so nothing the code under review builds lies where later builds look.
                        .addAll(network ? BuildCacheRoots.writableRoots(environment).stream().filter(root -> !review || !root.getParent().endsWith(".m2")).iterator()
                                : Collections.emptyIterator())
                        .addAll(full && !settings.permissionPolicy().unattended() ? TemporaryRoots.temporary(environment) : ImmutableList.of())
                        .build())
                // Antigravity has sandboxed commands but no native web tools.
                .withWebSearch(full && !settings.permissionPolicy().unattended() && !antigravity)
                // An unattended repair or cherry-pick works alone, so one agent answers for every change it makes. A review starts
                // helpers only when it is attended in its own checkout; any other review works alone too.
                .withNoSubagents(antigravity || settings.permissionPolicy().unattended() || review && (!full || !taskTools.reviewChildContext(taskId)))
                // A private review's helpers only read, so every finding it reports is the reviewer's own.
                .withReadOnlySubagents(review)
                // Antigravity delegates command approval to Shifting for attended turns.
                .withApproveEveryCommand(cherryPick || antigravity && full && !settings.permissionPolicy().unattended())
                // A repair's automatic approval reviewer must not widen an unattended sandbox, so it is fixed at launch.
                .withFixedSandbox(settings.permissionPolicy() == AgentPermissionPolicy.CI_AUTOFIX)
                // A private review's experiments stay uncommitted; every other task that writes its checkout may commit there.
                .withCommits(full && !review)
                // A private review's experiments each ask before they change the checkout.
                .withApproveEveryEdit(review && (full || !antigravity)));
        // Shifting's own follow-up turns get the same tools and servers, so they keep the user's session; each agent's own reviewer
        // decides calls to the servers' tools.
        SessionTools offered = taskTools.forSession(task, scope, approvals);
        // App Server cannot add a root-only tool to a Codex conversation that started without one; it waits for the next conversation.
        // A session whose subagents only read resumes such a conversation alone instead, so its root-only tools stay.
        boolean rootTools = scope.readOnlySubagents()
                || task.sessionReference().stream().noneMatch(SessionRefs::usesLegacyCodexTools);
        List<Tool> tools = rootTools ? offered.tools() : offered.tools().stream().filter(Tool::subagents).collect(toImmutableList());
        String instructions = managedInstructions.apply(task) + developmentInstructions(settings);
        return new AgentSessionContext(
                task.worktree(),
                scope,
                // A cherry-pick runs unattended: its rule answers the agent's requests, and none becomes a card.
                cherryPick ? CherryPickCommands::decide : review ? reviewApprovals(approvals) : approvals,
                settings.model(),
                settings.effort(),
                codeQueriesBridge(task, review),
                offered.instructions().isEmpty() ? instructions : instructions + "\n\n" + offered.instructions(),
                tools,
                // A review or an unattended turn has nobody to answer a question, and held work asks on its own card.
                access == SessionAccess.FULL && !scope.review() && !scope.unattended() && !held,
                // A connected server can write to places outside this Mac, which held work never does.
                held ? ImmutableList.of() : taskTools.mcpServers(task, scope));
    }

    /** A review's remote and history writes are refused before any card: review authority is never extended by an approval. */
    private static AgentApprovalHandler reviewApprovals(AgentApprovalHandler approvals)
    {
        return (request, timeout) -> request.command().flatMap(ReviewBridge::deniedReason)
                .<CompletionStage<ProviderApprovalDecision>>map(reason -> CompletableFuture.completedFuture(ProviderApprovalDecision.deny(reason)))
                .orElseGet(() -> approvals.request(request, timeout));
    }

    private Optional<CodeQueryBridge> codeQueriesBridge(AgentTask task, boolean review)
    {
        return task.taskWorktree()
                .filter(worktree -> !task.laneId().usesDeepSeekKey())
                .map(worktree -> new CodeQueryBridge(query -> queryForAgent(worktree, query, !review), CODE_QUERY_INSTRUCTIONS));
    }

    private String queryForAgent(TaskWorktree worktree, CodeQuery query, boolean mayOpenEditor)
    {
        try {
            return codeQueries.query(worktree, query, mayOpenEditor);
        }
        catch (RuntimeException failure) {
            return "Code query unavailable. Continue with normal source and search tools. " + failure.getMessage();
        }
    }

    private static String developmentInstructions(AgentTurnSettings settings)
    {
        return settings.developmentAutomation().map(automation -> {
            if (!automation.enabled()) {
                return """

                        No automatic delivery is enabled for this turn. Keep investigation and experiments local
                        unless the user explicitly requests a commit, push, or PR update; those requests follow
                        the shared development authorization rules. This does not change the task's development scope.
                        """;
            }
            return """

                    Accepted development delivery for this turn:
                    Commit finished development work: %s. Auto draft PR: %s. Auto CI fix: %s. Auto-Review fix: %s. Auto-merge: %s.
                    Merging is Shifting's own step after its delay; never merge, enqueue or enable auto-merge on the pull request yourself.
                    Normal development commits finished task work in focused commits using the repository's commit
                    conventions, after resolving user decisions. No commit message carries an attribution,
                    co-authorship, or generated-with trailer. A publication-only assignment must not create commits.
                    Shifting requests push and draft creation in a separate scoped follow-up. Do not publish during
                    this development turn unless the user's request explicitly asks you to. Auto CI fix selects the
                    later bounded CI service; it does not authorize an agent to start its own unattended loop.
                    The accepted settings alone control subsequent delivery, including ready promotion after Auto CI fix.
                    If an explicit user request conflicts with delivery, report readyForDelivery=false and explain
                    the conflict. Preserve unfinished work and wait for the user's decision; do not execute the conflicting step.
                    A review-before-publication hold does not prohibit authorized local commits. Reviewers share
                    this task's working copy and can review uncommitted changes. Do not commit solely to enable review.
                    Keep readyForDelivery=false until the publication hold is lifted.
                    A generated request to create a draft is one step, not a user instruction to skip later enabled steps.
                    """.formatted(automation.autoCommit(), automation.autoDraftPr(), automation.autoCiFix(), automation.reviewFix(), automation.autoMerge());
        }).orElse("");
    }
}
