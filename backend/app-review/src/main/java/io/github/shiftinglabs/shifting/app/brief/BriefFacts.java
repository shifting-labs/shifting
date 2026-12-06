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
package io.github.shiftinglabs.shifting.app.brief;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.app.agent.runtime.TaskRequests;
import io.github.shiftinglabs.shifting.core.domain.Checks;
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import io.github.shiftinglabs.shifting.core.domain.PrTimelinePayload;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.review.LocalRun;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;

import static com.google.common.base.Strings.nullToEmpty;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.ellipsize;
import static java.util.stream.Collectors.joining;

/**
 * What a brief's writer is told about one piece of work, a pull request or an agent task's or both: what it says, what was asked of the
 * agent, what happened on it and what it changes, each within a bound.
 */
final class BriefFacts
{
    private static final int BODY = 8_000;
    private static final int EVENTS = 120;
    private static final int EVENT_TEXT = 1_200;
    private static final int CHECKS = 40;
    private static final int FINDINGS = 20;
    private static final int REQUESTS = 40;
    private static final int COMMITS = 60;
    private static final int PATHS = 40;
    // Patches go last and take what is left of a model's window; work larger than this is named file by file past it.
    private static final int PATCHES = 150_000;
    private static final int PATCH = 12_000;
    private static final int UNSHOWN = 200;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH);

    private BriefFacts() {}

    /**
     * The facts as the model reads them. The work has a pull request, a task, or both.
     *
     * @param files the pull request's stored changes, else the task's working copy against its base
     * @param gaps what those changes leave out
     * @param findings the open findings of Shifting's own review, which only the user has seen: empty while no round has finished and
     *         nothing is found yet, and an empty list once a round finished with none
     * @param rules the user's rules, each in their own words
     */
    static String prompt(Optional<PullRequestDetail> pullRequest, Optional<BriefTasks.Work> task, List<DiffFile> files, List<String> gaps,
            Optional<List<ReviewFinding>> findings, List<String> rules, Instant now, ZoneId zone)
    {
        StringBuilder prompt = new StringBuilder().append("Today is ").append(day(now, zone)).append(".\n");
        pullRequest.ifPresent(detail -> header(prompt, detail, zone));
        task.ifPresent(work -> header(prompt, work, pullRequest.isPresent(), zone));

        if (rules.isEmpty()) {
            prompt.append("\nThe user gave no rules, so the page gives no verdict.\n");
        }
        else {
            prompt.append("\nThe user's rules, each to judge:\n");
            for (int index = 0; index < rules.size(); index++) {
                prompt.append(index + 1).append(". ").append(rules.get(index)).append('\n');
            }
        }

        pullRequest.ifPresent(detail -> story(prompt, detail, zone));
        task.ifPresent(work -> story(prompt, work, zone));

        findings.ifPresent(open -> {
            prompt.append("\nShifting's own agent review of this work, which only the user has seen:\n");
            if (open.isEmpty()) {
                prompt.append("It finished with no open findings.\n");
            }
            else {
                prompt.append("Open findings:\n");
                open.stream().limit(FINDINGS).forEach(finding -> prompt.append("- ").append(finding.severity().map(severity -> "[" + severity + "] ").orElse(""))
                        .append(finding.title()).append(finding.anchor().map(anchor -> " (" + anchor.path() + ":" + anchor.startLine() + ")").orElse("")).append('\n'));
            }
        });

        prompt.append("\nChanged files:\n");
        int used = 0;
        int shown = 0;
        for (DiffFile file : files) {
            String patch = nullToEmpty(file.patch());
            if (used + Math.min(patch.length(), PATCH) > PATCHES) {
                break;
            }
            prompt.append("--- ").append(file.filename()).append(" (").append(nullToEmpty(file.status())).append(", +").append(file.additions())
                    .append(" -").append(file.deletions()).append(")\n");
            if (patch.isEmpty()) {
                prompt.append("(no patch stored: a binary, renamed or very large file)\n");
            }
            else {
                prompt.append(patch.length() <= PATCH ? patch : patch.substring(0, PATCH) + "\n(the rest of this patch is cut)").append('\n');
            }
            used += Math.min(patch.length(), PATCH);
            shown++;
        }
        if (shown < files.size()) {
            prompt.append("Patches not shown for ").append(files.size() - shown).append(" more files: ").append(files.subList(shown, files.size()).stream().limit(UNSHOWN)
                    .map(file -> file.filename() + " (+" + file.additions() + " -" + file.deletions() + ")").collect(joining(", "))).append('\n');
        }
        if (files.isEmpty()) {
            prompt.append(pullRequest.isPresent() ? "(no changed files are stored)\n" : "(the working copy has no changes against its base)\n");
        }
        gaps.forEach(gap -> prompt.append("Missing from the stored changes: ").append(gap).append('\n'));
        return prompt.toString();
    }

    private static void header(StringBuilder prompt, PullRequestDetail detail, ZoneId zone)
    {
        prompt.append("Pull request ").append(detail.repo()).append('#').append(detail.number()).append(": ").append(nullToEmpty(detail.title())).append('\n')
                .append("State: ").append(state(detail, zone)).append(". By ").append(Optional.ofNullable(detail.author()).orElse("an unknown author"));
        Optional.ofNullable(detail.createdAt()).ifPresent(at -> prompt.append(", opened ").append(day(at, zone)));
        Optional.ofNullable(detail.updatedAt()).ifPresent(at -> prompt.append(", last updated ").append(day(at, zone)));
        prompt.append(".\nBranches: ").append(nullToEmpty(detail.baseRef())).append(" <- ").append(nullToEmpty(detail.headRef()))
                .append(" at ").append(shortSha(detail.headSha())).append(".\n")
                .append("Size: +").append(detail.additions()).append(" -").append(detail.deletions()).append(" in ").append(detail.changedFiles()).append(" files.\n");
        if (!detail.labels().isEmpty()) {
            prompt.append("Labels: ").append(detail.labels().stream().map(PullRequestDetail.Label::name).collect(joining(", "))).append('\n');
        }
        prompt.append("Checks overall: ").append(Optional.ofNullable(detail.ciStatus()).map(status -> status.name().toLowerCase(Locale.ROOT)).orElse("none"))
                .append(". Approvals: ").append(detail.approvalCount()).append('.');
        Optional.ofNullable(detail.mergeableState()).filter(text -> !text.isBlank()).ifPresent(text -> prompt.append(" Mergeable state: ").append(text).append('.'));
        prompt.append('\n');
        if (!detail.reviewers().isEmpty()) {
            prompt.append("Reviewers: ").append(detail.reviewers().stream()
                    .map(reviewer -> reviewer.login() + " (" + Optional.ofNullable(reviewer.state()).map(BriefFacts::words).orElse("asked") + ")")
                    .collect(joining(", "))).append('\n');
        }
    }

    /** The task that did the work; where the work has no pull request yet, the task stands for it. */
    private static void header(StringBuilder prompt, BriefTasks.Work work, boolean hasPullRequest, ZoneId zone)
    {
        AgentTask task = work.task();
        String state = switch (task.state()) {
            case OPEN -> work.working() ? "open, and the agent is working now" : "open, and the agent is idle";
            case COMPLETED -> "completed";
            case FAILED -> "failed";
        };
        if (hasPullRequest) {
            prompt.append("An agent task developed it: \"").append(task.title()).append("\". The task is ").append(state).append(".\n");
            return;
        }
        prompt.append("Agent task in ").append(work.repository()).append(": ").append(task.title()).append('\n')
                .append("State: ").append(state).append(". Started ").append(day(task.createdAt(), zone)).append(", last updated ").append(day(task.updatedAt(), zone))
                .append(". It has no pull request yet.\n");
        work.changes().ifPresent(changes -> prompt.append("Branch: ").append(changes.branch()).append(" at ").append(shortSha(changes.headSha()))
                .append(", compared with ").append(changes.baseLabel()).append(" (").append(shortSha(changes.baseSha())).append(").\n"));
    }

    private static void story(StringBuilder prompt, PullRequestDetail detail, ZoneId zone)
    {
        prompt.append("\nDescription:\n").append(Optional.ofNullable(detail.body()).map(String::strip).filter(text -> !text.isEmpty())
                .map(text -> ellipsize(text, BODY)).orElse("(none)")).append('\n');

        List<PullRequestDetail.ActivityItem> events = detail.recentActivity();
        prompt.append("\nWhat happened, oldest first:\n");
        if (events.size() > EVENTS) {
            prompt.append("(").append(events.size() - EVENTS).append(" earlier events are not shown.)\n");
        }
        events.subList(Math.max(0, events.size() - EVENTS), events.size()).forEach(event -> prompt.append(event(event, zone)));
        if (events.isEmpty()) {
            prompt.append("(nothing recorded)\n");
        }
        if (!detail.unavailableSections().isEmpty()) {
            prompt.append("Not read from the hosting service: ").append(String.join(", ", detail.unavailableSections())).append(".\n");
        }

        if (!detail.checkRuns().isEmpty()) {
            prompt.append("\nChecks:\n");
            detail.checkRuns().stream().limit(CHECKS).forEach(check -> prompt.append("- ").append(nullToEmpty(check.name())).append(": ")
                    .append(Optional.ofNullable(check.conclusion()).orElse(nullToEmpty(check.status())).toLowerCase(Locale.ROOT)).append('\n'));
            if (detail.checkRuns().size() > CHECKS) {
                prompt.append("(").append(detail.checkRuns().size() - CHECKS).append(" more checks are not shown.)\n");
            }
        }
    }

    /** What the user asked of the agent, and for a task without a pull request what its working copy holds; what was run there in both. */
    private static void story(StringBuilder prompt, BriefTasks.Work work, ZoneId zone)
    {
        List<TaskRequests.Request> requests = work.requests();
        prompt.append("\nWhat the user asked the agent, oldest first, each with the agent's final answer:\n");
        if (requests.size() > REQUESTS) {
            prompt.append("(").append(requests.size() - REQUESTS).append(" earlier requests are not shown.)\n");
        }
        requests.subList(Math.max(0, requests.size() - REQUESTS), requests.size()).forEach(request -> {
            prompt.append("- ").append(day(request.at(), zone)).append(": ").append(ellipsize(request.words(), EVENT_TEXT)).append('\n');
            request.answer().map(String::strip).filter(answer -> !answer.isEmpty())
                    .ifPresent(answer -> prompt.append("    The agent answered: ").append(ellipsize(answer, EVENT_TEXT)).append('\n'));
        });
        if (requests.isEmpty()) {
            prompt.append("(none is kept: the task's conversation is no longer stored, or the user has not written yet)\n");
        }

        work.changes().ifPresent(changes -> {
            prompt.append("\nCommits on the branch:\n");
            changes.commits().stream().limit(COMMITS).forEach(commit -> prompt.append("- ")
                    .append(Optional.ofNullable(commit.authoredAt()).map(at -> day(at, zone) + ", ").orElse("")).append(shortSha(commit.sha())).append(": ")
                    .append(nullToEmpty(commit.message()).strip().lines().findFirst().orElse("")).append('\n'));
            if (changes.commits().size() > COMMITS) {
                prompt.append("(").append(changes.commits().size() - COMMITS).append(" more commits are not shown.)\n");
            }
            if (changes.commits().isEmpty()) {
                prompt.append("(none yet)\n");
            }
            String uncommitted = Stream.of(paths("staged", changes.staged()), paths("changed", changes.unstaged()), paths("new", changes.untracked()))
                    .filter(part -> !part.isEmpty()).collect(joining(", "));
            prompt.append("Not committed: ").append(uncommitted.isEmpty() ? "nothing" : uncommitted).append(".\n");
        });

        if (!work.runs().isEmpty()) {
            prompt.append("\nRuns in the working copy, newest first:\n");
            work.runs().forEach(run -> prompt.append("- by ").append(run.initiator() == LocalRun.Initiator.USER ? "the user" : "an agent").append(": ").append(run.command())
                    .append(": ").append(words(run.status().name()))
                    .append(run.counts().map(counts -> " (" + counts.tests() + " tests, " + counts.failures() + " failures, " + counts.errors() + " errors)").orElse(""))
                    .append('\n'));
        }
    }

    private static String paths(String kind, List<String> paths)
    {
        return paths.isEmpty() ? "" : paths.size() + " " + kind + " (" + paths.stream().limit(PATHS).collect(joining(", ")) + (paths.size() > PATHS ? ", and more" : "") + ")";
    }

    private static String state(PullRequestDetail detail, ZoneId zone)
    {
        if (detail.mergedAt() != null) {
            return "merged " + day(detail.mergedAt(), zone);
        }
        return nullToEmpty(detail.state()).toLowerCase(Locale.ROOT) + (detail.draft() ? ", draft" : "");
    }

    /** One line for an event, and the words said in it below. */
    private static String event(PullRequestDetail.ActivityItem item, ZoneId zone)
    {
        Optional<PrTimelinePayload> payload = Optional.ofNullable(item.payload());
        StringBuilder line = new StringBuilder("- ");
        Optional.ofNullable(item.timestamp()).ifPresent(at -> line.append(day(at, zone)).append(": "));
        line.append(Optional.ofNullable(item.actor()).orElse("someone")).append(' ');
        String type = nullToEmpty(item.eventType());
        switch (type) {
            case "committed" -> line.append("committed ").append(payload.map(PrTimelinePayload::commitSha).map(BriefFacts::shortSha).orElse("")).append(": ")
                    .append(payload.map(PrTimelinePayload::commitMessage).map(message -> message.strip().lines().findFirst().orElse("")).orElse(""));
            case "reviewed" -> line.append("reviewed")
                    .append(payload.map(PrTimelinePayload::state).filter(state -> !state.isBlank()).map(state -> " (" + words(state) + ")").orElse(""));
            case "review_thread" -> line.append("started a review thread")
                    .append(payload.map(PrTimelinePayload::path)
                            .map(path -> " on " + path + payload.map(PrTimelinePayload::line).map(number -> ":" + number).orElse("")).orElse(""))
                    .append(payload.map(value -> value.resolved() ? ", resolved" : value.outdated() ? ", outdated" : ", still open").orElse(""));
            default -> line.append(words(type)).append(payload.flatMap(BriefFacts::subject).map(subject -> " " + subject).orElse(""));
        }
        Optional.ofNullable(item.body()).map(String::strip).filter(text -> !text.isEmpty()).ifPresent(text -> line.append(": ").append(ellipsize(text, EVENT_TEXT)));
        line.append('\n');
        payload.map(PrTimelinePayload::comments).orElse(ImmutableList.of()).forEach(comment -> line.append("    ").append(Optional.ofNullable(comment.actor()).orElse("someone"))
                .append(": ").append(ellipsize(nullToEmpty(comment.body()).strip(), EVENT_TEXT)).append('\n'));
        return line.toString();
    }

    /** Whom or what a plain event names, such as the label added or the reviewer asked. */
    private static Optional<String> subject(PrTimelinePayload payload)
    {
        return Optional.ofNullable(payload.label()).or(() -> Optional.ofNullable(payload.requestedReviewer())).or(() -> Optional.ofNullable(payload.assignee()))
                .or(() -> Optional.ofNullable(payload.milestoneTitle())).or(() -> Optional.ofNullable(payload.renameTo()).map(title -> "to \"" + title + "\""))
                .or(() -> Optional.ofNullable(payload.sourceTitle())).filter(text -> !text.isBlank());
    }

    private static String words(String name)
    {
        return name.toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    private static String shortSha(String sha)
    {
        return sha == null ? "an unknown commit" : Checks.abbreviate(sha);
    }

    private static String day(Instant at, ZoneId zone)
    {
        return DAY.format(at.atZone(zone));
    }
}
