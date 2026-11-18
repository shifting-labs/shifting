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
package com.bytequay.app.companion;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.google.common.collect.ImmutableList;

import java.util.List;
import java.util.Optional;

/** Bounded current task facts. Decision text is complete authorization context or is omitted entirely. */
public final class CompanionTaskContract
{
    private CompanionTaskContract() {}

    public record Detail(int version, long generatedAt, @JsonProperty("workspaceID") String workspaceId, @JsonProperty("taskID") String taskId,
            String title, String repository, String agent, String state, long taskVersion, boolean interactive, String followUpAvailability,
            long updatedAt, Optional<OriginalRequest> originalRequest,
            Optional<CurrentTurn> currentTurn, Optional<Result> latestResult, List<QueuedInput> queuedInputs, boolean queueTruncated,
            List<Subagent> subagents, boolean subagentsTruncated, List<Decision> decisions, boolean decisionsUnavailable, boolean truncated,
            List<RelatedPullRequest> relatedPullRequests)
    {
        public Detail
        {
            queuedInputs = ImmutableList.copyOf(queuedInputs);
            subagents = ImmutableList.copyOf(subagents);
            decisions = ImmutableList.copyOf(decisions);
            relatedPullRequests = ImmutableList.copyOf(relatedPullRequests);
        }
    }

    /**
     * A pull request around the task, as the Mac's task panel switcher lists it.
     *
     * @param number absent for a started task that has not opened one yet
     * @param title the pull request's, else the related task's
     * @param state open, closed, merged or unknown; absent without a pull request
     */
    public record RelatedPullRequest(String relation, String repository, Optional<Integer> number, String title, Optional<String> state, boolean draft,
            @JsonProperty("taskID") Optional<String> taskId, @JsonProperty("taskWorkspaceID") Optional<String> taskWorkspaceId, Optional<String> taskState) {}

    /**
     * The running turn.
     *
     * @param activity its newest steps, newest first, as one-line titles
     * @param activityCount how many steps it has taken in the log page read
     */
    public record CurrentTurn(@JsonProperty("turnID") String turnId, String state, long createdAt, Optional<Long> startedAt,
            long elapsedMilliseconds, boolean cancellationRequested, Optional<CurrentRequest> request, Optional<List<PlanStep>> plan, boolean planTruncated,
            Optional<List<CurrentSubagent>> subagents, boolean subagentsTruncated, List<ActivityStep> activity, int activityCount)
    {
        public CurrentTurn
        {
            plan = plan.map(ImmutableList::copyOf);
            subagents = subagents.map(ImmutableList::copyOf);
            activity = ImmutableList.copyOf(activity);
        }
    }

    /**
     * A step of the running turn as its title: what the agent read, searched, edited or ran, never output or a diff.
     *
     * @param kind read, list, search, edit, add, delete, rename, run or tool
     * @param target the file, search or command it acted on
     * @param state running, done or failed
     * @param at when it started
     */
    public record ActivityStep(String kind, String target, String state, long at) {}

    public record CurrentSubagent(String id, @JsonProperty("parentID") Optional<String> parentId, String label, String state, long observedAt) {}

    public record PlanStep(String text, String state) {}

    /**
     * The task's first request.
     *
     * @param label how the Mac names a request it generated, such as a review or a conflict fix; absent for the user's own words
     */
    public record OriginalRequest(@JsonProperty("turnID") String turnId, String text, boolean truncated, Optional<RequestLabel> label) {}

    /** A generated request as the Mac's request cards name it: {@code Fix conflicts} on {@code owner/name#12 · onto main}. */
    public record RequestLabel(String action, String topic) {}

    public record CurrentRequest(String kind, String text, boolean truncated) {}

    /**
     * The latest result, with the proof its card shows.
     *
     * @param checks the linked pull request's checks; lines and commits are the task's own changes since it started
     */
    /**
     * A task's latest result, with the facts the phone's result card shows instead of its text.
     *
     * @param pullRequest the pull request the task opened, or the one a review task reviewed
     * @param turns the turns someone asked for, not the Mac's own follow-up passes
     * @param findings a review task's standing findings
     * @param summary the Assistant's sentence on what the turn delivered or why it stopped, or the question the turn ended on
     * @param suggestions what the user could send the task next, the recommendation first; for a question, its answers
     */
    public record Result(@JsonProperty("turnID") Optional<String> turnId, String text, Optional<Boolean> readyForDelivery, long updatedAt, long expiresAt, boolean truncated,
            Optional<Checks> checks, Optional<Lines> lines, Optional<Integer> commits, Optional<PullRequestRef> pullRequest, int turns, Optional<Findings> findings,
            Optional<String> summary, List<String> suggestions)
    {
        public Result
        {
            suggestions = ImmutableList.copyOf(suggestions);
        }
    }

    public record PullRequestRef(String repository, int number, String title) {}

    /** Findings that stand, by severity; unrated ones count only in the total. */
    public record Findings(int total, int critical, int high, int medium, int low) {}

    /**
     * The linked pull request's checks of its current head.
     *
     * @param passed successful, neutral or skipped; failed counts cancelled too, and the rest are still running
     */
    public record Checks(int passed, int failed, int total) {}

    public record Lines(int added, int removed) {}

    public record QueuedInput(String id, String state, long createdAt, long updatedAt) {}

    public record Subagent(String id, String label, String state, Optional<Long> startedAt, Optional<Long> endedAt) {}

    public record Decision(@JsonProperty("decisionID") String decisionId, @JsonProperty("taskID") String taskId, @JsonProperty("turnID") String turnId,
            String kind, String title, String detail, List<String> requestedPermissions, Optional<Scope> scope, boolean sandboxed,
            Optional<String> command, List<String> availableDecisions, long sourceDeadline, List<Question> questions)
    {
        public Decision
        {
            requestedPermissions = ImmutableList.copyOf(requestedPermissions);
            availableDecisions = ImmutableList.copyOf(availableDecisions);
            questions = ImmutableList.copyOf(questions);
        }
    }

    public record Scope(String operation, List<String> hosts, Optional<String> repository)
    {
        public Scope
        {
            hosts = ImmutableList.copyOf(hosts);
        }
    }

    public record Question(String id, String text, String header, boolean multiSelect, boolean required, List<Option> options)
    {
        public Question
        {
            options = ImmutableList.copyOf(options);
        }
    }

    public record Option(String label, String description) {}
}
