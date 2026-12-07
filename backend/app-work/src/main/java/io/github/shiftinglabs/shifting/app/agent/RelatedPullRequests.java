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

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Iterables;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskService;
import io.github.shiftinglabs.shifting.agent.core.LogMark;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.TaskLogStore;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.TaskPullRequestLink;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.TaskPullRequestLinkStore;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static java.util.Objects.requireNonNull;

/**
 * The pull requests around one task, in the order the related-PR list shows them: the task's own, those of the tasks it
 * started in related repositories, the one of the task that started it, the stored pull requests the user's messages name, and
 * those the user linked by hand. Links live only in Shifting.
 */
@Service
public class RelatedPullRequests
{
    private static final Pattern URL = Pattern.compile("https?://github\\.com/([\\w.-]+)/([\\w.-]+)/pull/(\\d+)");
    private static final Pattern QUALIFIED = Pattern.compile("(?<![\\w./-])([\\w.-]+)/([\\w.-]+)#(\\d+)\\b");
    private static final Pattern BARE = Pattern.compile("(?<![\\w/#])#(\\d+)\\b");
    private static final int MENTION_LIMIT = 30;

    private final AgentTaskService tasks;
    private final RelatedWorkspaceWork work;
    private final TaskPullRequestOwnership ownership;
    private final PullRequestStore store;
    private final PullRequestService pullRequests;
    private final TaskLogStore logs;
    private final TaskPullRequestLinkStore links;
    private final Clock clock;
    // ponytail: in-memory per task, read forward from the last scanned event; a restart rescans each task once.
    private final Map<String, Mentions> mentions = new ConcurrentHashMap<>();

    public RelatedPullRequests(AgentTaskService tasks, RelatedWorkspaceWork work, TaskPullRequestOwnership ownership, PullRequestStore store,
            PullRequestService pullRequests, TaskLogStore logs, TaskPullRequestLinkStore links, Clock clock)
    {
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.work = requireNonNull(work, "work is null");
        this.ownership = requireNonNull(ownership, "ownership is null");
        this.store = requireNonNull(store, "store is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.logs = requireNonNull(logs, "logs is null");
        this.links = requireNonNull(links, "links is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public enum Relation { THIS, STARTED_FROM_HERE, STARTED_THIS, MENTIONED, LINKED }

    /** A linked task named in place of a pull request it has not opened yet. */
    public record TaskRef(String workspaceId, String taskId, String title, String state) {}

    public record Item(Relation relation, Optional<String> direction, String repo, Optional<RelatedWorkspaceWork.LinkedPullRequest> pullRequest, Optional<TaskRef> task) {}

    record Ref(String repo, int number)
    {
        String key()
        {
            return repo.toLowerCase() + "#" + number;
        }
    }

    private record Mentions(long sequence, Set<Ref> refs) {}

    public List<Item> list(String workspaceId, String taskId)
    {
        AgentTask task = tasks.getInteractive(workspaceId, TaskId.valueOf(taskId));
        String repository = ownership.repository(workspaceId).fullName();
        ImmutableList.Builder<Item> items = ImmutableList.builder();
        Set<String> listed = new LinkedHashSet<>();
        ownership.linkedPullRequest(task).ifPresent(pr -> {
            listed.add(new Ref(pr.repo(), pr.number()).key());
            items.add(new Item(Relation.THIS, Optional.empty(), pr.repo(), Optional.of(summary(pr)), Optional.empty()));
        });
        for (RelatedWorkspaceWork.View view : work.list(workspaceId)) {
            // A suggestion nobody started has no task or pull request to list yet.
            if (!view.sourceTaskId().equals(taskId) || view.state().equals("SUGGESTED") || view.state().equals("DECLINED")) {
                continue;
            }
            view.pullRequest().ifPresent(pr -> listed.add(new Ref(view.repository(), pr.number()).key()));
            Optional<TaskRef> target = Optional.ofNullable(view.targetTaskId())
                    .map(id -> new TaskRef(view.targetWorkspaceId(), id, view.targetTitle(), view.state()));
            items.add(new Item(Relation.STARTED_FROM_HERE, view.direction(), view.repository(), view.pullRequest(), target));
        }
        work.incoming(workspaceId, taskId).ifPresent(view -> {
            view.sourcePullRequest().ifPresent(pr -> listed.add(new Ref(view.sourceRepository(), pr.number()).key()));
            items.add(new Item(Relation.STARTED_THIS, view.direction().map(RelatedPullRequests::inverse), view.sourceRepository(), view.sourcePullRequest(),
                    Optional.of(new TaskRef(view.sourceWorkspaceId(), view.sourceTaskId(), view.sourceTitle(), "OPEN"))));
        });
        // A pull request the user linked is listed there, so it can be unlinked, rather than among the mentions.
        List<Ref> linked = links.list(taskId).stream().map(link -> new Ref(link.repo(), link.number())).filter(ref -> listed.add(ref.key())).toList();
        for (Ref ref : mentioned(task, repository)) {
            if (!listed.add(ref.key())) {
                continue;
            }
            stored(ref).ifPresent(pr -> items.add(new Item(Relation.MENTIONED, Optional.empty(), pr.repo(), Optional.of(summary(pr)), Optional.empty())));
        }
        for (Ref ref : linked) {
            // ponytail: a pull request Shifting has not stored yet shows by its number; it fills in once a list or detail read stores it.
            RelatedWorkspaceWork.LinkedPullRequest pullRequest = stored(ref).map(this::summary)
                    .orElseGet(() -> new RelatedWorkspaceWork.LinkedPullRequest(ref.number(), ref.repo() + "#" + ref.number(), "unknown", false,
                            Optional.empty(), Optional.empty()));
            items.add(new Item(Relation.LINKED, Optional.empty(), stored(ref).map(PullRequest::repo).orElse(ref.repo()), Optional.of(pullRequest), Optional.empty()));
        }
        return items.build();
    }

    /** Links a pull request to the task in Shifting only; nothing is written to GitHub. */
    public List<Item> link(String workspaceId, String taskId, String repo, int number)
    {
        tasks.getInteractive(workspaceId, TaskId.valueOf(taskId));
        links.add(new TaskPullRequestLink(taskId, repo, number, clock.instant()));
        return list(workspaceId, taskId);
    }

    public List<Item> unlink(String workspaceId, String taskId, String repo, int number)
    {
        tasks.getInteractive(workspaceId, TaskId.valueOf(taskId));
        links.remove(taskId, repo, number);
        return list(workspaceId, taskId);
    }

    private Optional<PullRequest> stored(Ref ref)
    {
        return store.findIdByRepoAndNumber(ref.repo(), ref.number()).flatMap(store::findById);
    }

    private RelatedWorkspaceWork.LinkedPullRequest summary(PullRequest pr)
    {
        return RelatedWorkspaceWork.summary(pr, pullRequests.findPullRequestDetail(pr.repo(), pr.number()));
    }

    private Set<Ref> mentioned(AgentTask task, String repository)
    {
        String key = task.id().toString();
        Mentions known = mentions.getOrDefault(key, new Mentions(0, ImmutableSet.of()));
        long last = logs.lastSequence(task.id());
        if (last <= known.sequence()) {
            return known.refs();
        }
        Set<Ref> refs = new LinkedHashSet<>(known.refs());
        for (AgentEventEnvelope event : logs.readMarked(task.id(), EnumSet.of(LogMark.USER))) {
            if (event.sequence() > known.sequence() && event.sequence() <= last) {
                text(event).ifPresent(text -> refs.addAll(references(text, repository)));
            }
        }
        Mentions next = new Mentions(last, ImmutableSet.copyOf(Iterables.limit(refs, MENTION_LIMIT)));
        mentions.put(key, next);
        return next.refs();
    }

    // Only the user's messages: the agent's answers also name pull requests it looked at and set aside.
    private static Optional<String> text(AgentEventEnvelope event)
    {
        return event.payload() instanceof AgentEventPayload.UserMessage message ? Optional.of(message.words()) : Optional.empty();
    }

    /** Pull request references in one message: GitHub URLs, owner/repo#n, and #n in the task workspace's repository. */
    static Set<Ref> references(String text, String repository)
    {
        Set<Ref> refs = new LinkedHashSet<>();
        Matcher url = URL.matcher(text);
        while (url.find()) {
            refs.add(new Ref(url.group(1) + "/" + url.group(2), Integer.parseInt(url.group(3))));
        }
        Matcher qualified = QUALIFIED.matcher(text);
        while (qualified.find()) {
            refs.add(new Ref(qualified.group(1) + "/" + qualified.group(2), Integer.parseInt(qualified.group(3))));
        }
        Matcher bare = BARE.matcher(text);
        while (bare.find()) {
            refs.add(new Ref(repository, Integer.parseInt(bare.group(1))));
        }
        return refs;
    }

    private static String inverse(String direction)
    {
        return switch (direction) {
            case "UPSTREAM" -> "DOWNSTREAM";
            case "DOWNSTREAM" -> "UPSTREAM";
            case "DEPENDENCY" -> "DEPENDENT";
            case "DEPENDENT" -> "DEPENDENCY";
            default -> direction;
        };
    }
}
