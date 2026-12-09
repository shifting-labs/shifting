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
package io.github.shiftinglabs.shifting.app.activity;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentAttention;
import io.github.shiftinglabs.shifting.agent.core.store.AgentAttentionStore;
import io.github.shiftinglabs.shifting.app.config.WriteVersion;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.done.DoneService;
import io.github.shiftinglabs.shifting.core.domain.Activity;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.DoneActivity;
import io.github.shiftinglabs.shifting.core.domain.DoneItem;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.RecentReason;
import io.github.shiftinglabs.shifting.core.domain.RecentTouch;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.memory.Memory;
import io.github.shiftinglabs.shifting.core.memory.MemoryStore;
import io.github.shiftinglabs.shifting.core.store.ActivityStore;
import io.github.shiftinglabs.shifting.core.store.CommitDayStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.RecentStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.util.Objects.requireNonNull;

/**
 * Keeps the activity ledger: one row per thing the user did, collected from what Shifting already stores and from the finished-work
 * summary Home already reads, once a day.
 */
@Component
public class ActivityCollector
{
    public static final Duration KEPT = Duration.ofDays(90);

    private static final Logger log = LoggerFactory.getLogger(ActivityCollector.class);
    private static final List<String> SOURCES = ImmutableList.of("recent_touch", "repository_memory", "pull_requests", "agent_approval");
    private static final Duration RETRY = Duration.ofHours(1);

    private final RecentStore recent;
    private final MemoryStore memories;
    private final PullRequestStore pullRequests;
    private final WorkspaceStore workspaces;
    private final DoneService done;
    private final AgentAttentionStore agents;
    private final CredentialService credentials;
    private final ActivityStore activities;
    private final CommitDayStore commits;
    private final WriteVersion writes;
    private final Clock clock;
    // The local sources' write version and the local day the last pass saw; those sources are read again only when either moved.
    private volatile String seen = "";
    private volatile boolean filled;
    // The finished-work summary asks the host, so it is read once a day, and again an hour after a read that came back incomplete.
    private volatile Optional<LocalDate> finishedThrough = Optional.empty();
    private volatile Instant finishedTried = Instant.MIN;

    public ActivityCollector(RecentStore recent, MemoryStore memories, PullRequestStore pullRequests, WorkspaceStore workspaces, DoneService done,
            AgentAttentionStore agents, CredentialService credentials, ActivityStore activities, CommitDayStore commits, WriteVersion writes, Clock clock)
    {
        this.recent = requireNonNull(recent, "recent is null");
        this.memories = requireNonNull(memories, "memories is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.done = requireNonNull(done, "done is null");
        this.agents = requireNonNull(agents, "agents is null");
        this.credentials = requireNonNull(credentials, "credentials is null");
        this.activities = requireNonNull(activities, "activities is null");
        this.commits = requireNonNull(commits, "commits is null");
        this.writes = requireNonNull(writes, "writes is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT1M", scheduler = "backgroundJobScheduler")
    public void check()
    {
        try {
            collect();
        }
        catch (RuntimeException failure) {
            log.warn("The activity ledger could not be collected", failure);
        }
    }

    void collect()
    {
        Instant now = clock.instant();
        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = LocalDate.ofInstant(now, zone);
        LocalDate first = LocalDate.ofInstant(now.minus(KEPT), zone);
        Map<String, String> repositories = workspaces.findAll().stream()
                .collect(toImmutableMap(Workspace::id, workspace -> workspace.monitoredRepository().fullName(), (kept, ignored) -> kept));
        List<Activity> found = new ArrayList<>();
        List<String> weaker = new ArrayList<>();
        String version = writes.current(SOURCES) + "@" + today;
        boolean changed = !version.equals(seen);
        if (changed) {
            // The first pass after a start fills the whole window; later ones reread yesterday and today, where touches still change.
            recent.findTouches(filled ? today.minusDays(1) : first, today).forEach(touch -> {
                found.add(touched(touch));
                weaker.addAll(weaker(touch));
            });
            repositories.forEach((workspaceId, repository) -> memories.list(workspaceId).stream()
                    .filter(memory -> memory.origin().user() && !memory.updatedAt().isBefore(now.minus(KEPT)))
                    .forEach(memory -> found.add(kept(memory, repository, zone))));
            List<PullRequest> visible = pullRequests.findDashboardVisible();
            visible.stream()
                    .filter(pr -> pr.origin() == PullRequest.Origin.AUTHORED && pr.createdAt() != null && !pr.createdAt().isBefore(now.minus(KEPT)))
                    .forEach(pr -> found.add(opened(pr, zone)));
            // A request shows while it waits, so asks are recorded from the first pass that sees them on.
            Optional<String> viewer = credentials.cachedLogin();
            visible.stream()
                    .filter(pr -> pr.reviewRequestedAt() != null && !pr.reviewRequestedAt().isBefore(now.minus(KEPT)) && !pr.mine(viewer))
                    .filter(pr -> viewer.filter(login -> pr.requestedReviewers().stream().anyMatch(login::equalsIgnoreCase)).isPresent())
                    .forEach(pr -> found.add(asked(pr, zone)));
            agents.answered(repositories.keySet(), filled ? today.minusDays(1).atStartOfDay(zone).toInstant() : now.minus(KEPT))
                    .forEach(answer -> found.add(answered(answer, repositories, zone)));
        }
        if (!finishedThrough.equals(Optional.of(today)) && now.isAfter(finishedTried.plus(RETRY))) {
            finishedTried = now;
            finished(finishedThrough.orElse(first), today, repositories, zone, found);
        }
        activities.delete(weaker);
        activities.saveAll(found);
        activities.deleteBefore(now.minus(KEPT));
        commits.deleteBefore(first);
        if (changed) {
            filled = true;
            seen = version;
        }
    }

    private void finished(LocalDate from, LocalDate to, Map<String, String> repositories, ZoneId zone, List<Activity> found)
    {
        boolean complete = true;
        try {
            for (LocalDate end = to; !end.isBefore(from); end = end.minusDays(DoneService.MAXIMUM_DAYS)) {
                LocalDate start = end.minusDays(DoneService.MAXIMUM_DAYS - 1);
                DoneActivity read = done.done(start.isBefore(from) ? from : start, end);
                complete &= read.complete();
                read.items().forEach(item -> found.add(finished(item, repositories, zone)));
                // Commit counts are kept apart from the ledger, whose readers weigh every row as one action.
                commits.saveAll(read.commits());
            }
        }
        catch (RuntimeException failure) {
            log.info("The finished-work summary could not be read for the activity ledger: {}", failure.getMessage());
            return;
        }
        if (complete) {
            finishedThrough = Optional.of(to);
        }
    }

    /** A pull request of the user's own, opened on its creation day; the dashboard's rows hold the ones in the window. */
    static Activity opened(PullRequest pr, ZoneId zone)
    {
        return activity(Activity.Verb.OPENED, pr.createdAt(), LocalDate.ofInstant(pr.createdAt(), zone), Optional.of(pr.repo()), pr.repo() + "#" + pr.number(), pr.title());
    }

    /** Someone else asked the user to review their pull request, on the day they asked. */
    static Activity asked(PullRequest pr, ZoneId zone)
    {
        return activity(Activity.Verb.ASKED, pr.reviewRequestedAt(), LocalDate.ofInstant(pr.reviewRequestedAt(), zone), Optional.of(pr.repo()), pr.repo() + "#" + pr.number(),
                pr.title());
    }

    /** One of the day's picks, finished or opened, as an action on its item, so it counts where the item's other actions count. */
    public static Activity pick(Activity.Verb verb, AgendaItem item, Instant at, ZoneId zone)
    {
        Optional<String> repository = item.target().repo();
        String subject = repository.flatMap(repo -> item.target().number().map(number -> repo + "#" + number)).orElse(item.ref());
        return activity(verb, at, LocalDate.ofInstant(at, zone), repository, subject, item.title());
    }

    /** The user let one of their agents go on: allowed what it asked to do, or answered its question. */
    static Activity answered(AgentAttention answer, Map<String, String> repositories, ZoneId zone)
    {
        Instant at = answer.resolvedAt().orElseThrow();
        return activity(Activity.Verb.ANSWERED, at, LocalDate.ofInstant(at, zone), Optional.ofNullable(repositories.get(answer.workspaceId())), "task:" + answer.taskId(),
                answer.title());
    }

    /**
     * The keys of the weaker in-app actions on the touch's item and day, saved by a pass before the day's touch grew stronger, such as a
     * read before an approval: the ledger keeps only the strongest.
     */
    static List<String> weaker(RecentTouch touch)
    {
        String subject = touched(touch).subject();
        return Arrays.stream(RecentReason.values()).filter(touch.reason()::strongerThan)
                .map(reason -> key(Activity.Verb.valueOf(reason.name()), subject, touch.day())).collect(toImmutableList());
    }

    /** An in-app action: the day's strongest reason for one item, so a weaker action on the same item and day is not kept. */
    static Activity touched(RecentTouch touch)
    {
        Optional<String> repository = Optional.ofNullable(touch.repo()).filter(repo -> !repo.isBlank());
        String subject = repository.flatMap(repo -> Optional.ofNullable(touch.number()).map(number -> repo + "#" + number)).orElse(touch.itemKey());
        return activity(Activity.Verb.valueOf(touch.reason().name()), touch.touchedAt(), touch.day(), repository, subject, touch.title());
    }

    public static Activity finished(DoneItem item, Map<String, String> repositories, ZoneId zone)
    {
        Optional<String> repository = item.repo().or(() -> item.workspaceId().map(repositories::get));
        String subject = item.repo().flatMap(repo -> item.number().map(number -> repo + "#" + number))
                .orElseGet(() -> (item.kind() == DoneItem.Kind.TASK_DONE ? "task:" : "work:") + item.id().orElseThrow());
        return activity(verb(item.kind()), item.at(), LocalDate.ofInstant(item.at(), zone), repository, subject, item.title());
    }

    static Activity kept(Memory memory, String repository, ZoneId zone)
    {
        return activity(Activity.Verb.LESSON_KEPT, memory.updatedAt(), LocalDate.ofInstant(memory.updatedAt(), zone), Optional.of(repository), "memory:" + memory.id(),
                memory.title());
    }

    private static Activity activity(Activity.Verb verb, Instant at, LocalDate day, Optional<String> repository, String subject, String title)
    {
        // One action on one item on one day is one row, whichever source saw it: an approval made here and read back from the host counts once.
        return new Activity(key(verb, subject, day), at, verb, repository, subject, title);
    }

    private static String key(Activity.Verb verb, String subject, LocalDate day)
    {
        return verb + ":" + subject + "@" + day;
    }

    private static Activity.Verb verb(DoneItem.Kind kind)
    {
        return switch (kind) {
            case MERGED -> Activity.Verb.SHIPPED;
            case MERGED_BY_YOU -> Activity.Verb.MERGED;
            case APPROVED -> Activity.Verb.APPROVED;
            case CHANGES_REQUESTED -> Activity.Verb.CHANGES_REQUESTED;
            case REVIEWED -> Activity.Verb.REVIEWED;
            case ISSUE_CLOSED -> Activity.Verb.CLOSED;
            case TASK_DONE -> Activity.Verb.TASK_DONE;
            case WORK_DONE -> Activity.Verb.WORK_DONE;
        };
    }
}
