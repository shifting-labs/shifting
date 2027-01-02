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
package io.github.shiftinglabs.shifting.app.items;

import com.google.common.base.Strings;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Streams;
import io.github.shiftinglabs.shifting.agent.core.AgentStorageException;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.SentWords;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.app.access.RepositoryAccess;
import io.github.shiftinglabs.shifting.app.access.WorkspaceAccessControl.Action;
import io.github.shiftinglabs.shifting.app.agenda.AgendaRefs;
import io.github.shiftinglabs.shifting.app.agent.RelatedWorkspaceWork;
import io.github.shiftinglabs.shifting.app.agent.runtime.TaskRequests;
import io.github.shiftinglabs.shifting.app.composer.ComposerItems;
import io.github.shiftinglabs.shifting.app.jira.JiraTicketReference;
import io.github.shiftinglabs.shifting.app.memory.MemoryAccess;
import io.github.shiftinglabs.shifting.app.service.epic.EpicSources;
import io.github.shiftinglabs.shifting.app.service.settings.SourceAccess;
import io.github.shiftinglabs.shifting.app.slack.SlackAddress;
import io.github.shiftinglabs.shifting.app.slack.SlackGroup;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspacePaths;
import io.github.shiftinglabs.shifting.core.backport.EarlyBackport;
import io.github.shiftinglabs.shifting.core.backport.EarlyBackportStore;
import io.github.shiftinglabs.shifting.core.domain.GoalItemKind;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssue;
import io.github.shiftinglabs.shifting.core.domain.TaskPullRequestLink;
import io.github.shiftinglabs.shifting.core.domain.UserWords;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.WorkLink;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingInstance;
import io.github.shiftinglabs.shifting.core.hosting.HostingRepository;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.hosting.WorkspaceHostingBinding;
import io.github.shiftinglabs.shifting.core.memory.Memory;
import io.github.shiftinglabs.shifting.core.memory.MemoryReport;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.store.HostingIdentityStore;
import io.github.shiftinglabs.shifting.core.store.RepositoryIssueStore;
import io.github.shiftinglabs.shifting.core.store.TaskPullRequestLinkStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkLinkStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import io.github.shiftinglabs.shifting.integration.jira.JiraClient;
import io.github.shiftinglabs.shifting.integration.jira.JiraConnections;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.app.service.settings.SourceAccess.NOT_ALLOWED;
import static io.github.shiftinglabs.shifting.core.domain.WorkLink.Kind.CAME_FROM;
import static io.github.shiftinglabs.shifting.core.domain.WorkLink.Kind.READ;
import static io.github.shiftinglabs.shifting.core.domain.WorkLink.Kind.WORKS_ON;
import static io.github.shiftinglabs.shifting.core.hosting.HostingProvider.GITLAB;
import static io.github.shiftinglabs.shifting.core.hosting.RepositoryVisibility.PUBLIC;
import static io.github.shiftinglabs.shifting.core.hosting.RepositoryVisibility.UNKNOWN;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.toCollection;

/**
 * What may reach a task whose repository is public. A ticket, a page, a message, a local work item or a private repository gets there only when
 * the user named it or the work came from it; a name in anybody else's text brings nothing. The turn that gets one starts without the host's
 * command line and without push, so a turn that started without one gets none and leaves it for the user's next message.
 */
@Component
public class PrivateItems
        implements MemoryAccess
{
    private static final Pattern PAGES = Pattern.compile("(?m)^(?:(?:Text|Picture) of “|Added here: “What I marked on the page”)");
    private static final Pattern LINKS = Pattern.compile("(?m)^Added here: “\\d+ links? on ");
    // Only an explicit request can select an unlisted fork. Never substitute the default for a named destination.
    private static final Pattern BACKPORT = Pattern.compile(
            "(?:(?:can|could|would) you )?(?:please )?@?backport(?: (?:this|that|the|it))?(?: (?:change|fix|commit|pr|pull request))?" +
                    "(?: (?:https?://\\S+/(?:pull|merge_requests)/|[\\w./-]*[#!])?\\d+)?(?: (?:to|into|onto) (?<destination>.+?))?[.!?]?");
    private static final int ADDRESS = 2000;
    /** More pull requests than any real chain of rounds has; it only bounds the reads. */
    private static final int ROUNDS = 20;
    /** A pull request that was picked or typed. On GitLab the issue with its number is another thing, and there, too, a pick writes # for both. */
    private static final Pattern REQUEST = Pattern.compile("(?i)(\\b(?:pr|mr|(?:pull|merge)[ -]request)s?[:\\s]\\s*[^\\s#]*)#(?=\\d)");
    // No task starts from an event any more, but one that did is still told by it.
    private static final Pattern GOOGLE = Pattern.compile("\\((?:Gmail message|Google Calendar event) \\S+\\)");
    /** What the pull request's own side hears when it asks for the fork that copies it early. It asks nothing of the user, for no answer opens it. */
    static final String WALLED = "Nothing of that repository is open here: this pull request is copied there before it merges, and what that finds stays there. Go on without it.";
    /** What was still open on the pull request that the user went on from: its findings, and its threads. */
    private static final Pattern OPEN_POINTS = Pattern.compile("Added here: “\\d+ open (?:finding|thread)s?”");
    // What everyone sees of a public repository. Its settings, security advisories and draft releases are not among it, and a GitLab issue may be
    // confidential. Each folder matches in one way only: other people write what stands here, and a turn waits for the answer.
    private static final Pattern REPOSITORY_PAGE = Pattern.compile("/(\\w[\\w.-]*+(?:/(?=[.-]*+\\w)[\\w.-]++)+?)/?"
            + "(?:/(?:issues|pulls?|discussions|wiki|labels|milestones?|blob|blame|tree|commits?|compare|branches|tags|releases/tag|actions)\\b.*"
            + "|/-/(?:merge_requests|blob|blame|tree|commits?|compare|branches|tags|releases)\\b.*|[?#].*)?");

    private final AgentTaskStore tasks;
    private final AgentReviewStore reviews;
    private final AgentApprovalStore approvals;
    private final TaskRequests requests;
    private final WorkOrigins origins;
    private final WorkItemStore workItems;
    private final RelatedWorkspaceWork splits;
    private final TaskPullRequestOwnership ownership;
    private final TaskPullRequestLinkStore linked;
    private final WorkLinkStore links;
    private final WorkspaceStore workspaces;
    private final RepositoryAccess repositories;
    private final WorkspaceHostingService hosting;
    private final HostingIdentityStore identities;
    private final RepositoryIssueStore issues;
    private final JiraConnections connections;
    private final JiraClient jira;
    private final SlackGroup slack;
    private final SourceAccess access;
    private final HeldSources held;
    private final EarlyBackportStore early;
    private final WorkspacePaths paths;
    private final ConversationFiles conversations;
    /** Tasks whose latest turn started with something private, so it cannot publish by itself. */
    private final Set<TaskId> guarded = ConcurrentHashMap.newKeySet();
    /** What a task's agent was told to ask the user for, each by all its names, so the turn that brings the answer starts with it. */
    private final Map<TaskId, Set<List<String>>> asked = new ConcurrentHashMap<>();

    public PrivateItems(AgentTaskStore tasks, AgentReviewStore reviews, AgentApprovalStore approvals, TaskRequests requests, WorkOrigins origins, WorkItemStore workItems,
            RelatedWorkspaceWork splits, TaskPullRequestOwnership ownership, TaskPullRequestLinkStore linked, WorkLinkStore links, WorkspaceStore workspaces,
            RepositoryAccess repositories, WorkspaceHostingService hosting, HostingIdentityStore identities, RepositoryIssueStore issues, JiraConnections connections,
            JiraClient jira, SlackGroup slack, SourceAccess access, HeldSources held, EarlyBackportStore early, WorkspacePaths paths, ConversationFiles conversations)
    {
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.approvals = requireNonNull(approvals, "approvals is null");
        this.requests = requireNonNull(requests, "requests is null");
        this.origins = requireNonNull(origins, "origins is null");
        this.workItems = requireNonNull(workItems, "workItems is null");
        this.splits = requireNonNull(splits, "splits is null");
        this.ownership = requireNonNull(ownership, "ownership is null");
        this.linked = requireNonNull(linked, "linked is null");
        this.links = requireNonNull(links, "links is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.repositories = requireNonNull(repositories, "repositories is null");
        this.hosting = requireNonNull(hosting, "hosting is null");
        this.identities = requireNonNull(identities, "identities is null");
        this.issues = requireNonNull(issues, "issues is null");
        this.connections = requireNonNull(connections, "connections is null");
        this.jira = requireNonNull(jira, "jira is null");
        this.slack = requireNonNull(slack, "slack is null");
        this.access = requireNonNull(access, "access is null");
        this.held = requireNonNull(held, "held is null");
        this.early = requireNonNull(early, "early is null");
        this.paths = requireNonNull(paths, "paths is null");
        this.conversations = requireNonNull(conversations, "conversations is null");
    }

    /** Whether anyone can read what this task publishes. */
    public boolean publicTask(AgentTask task)
    {
        return task.workspaceId().filter(hosting::publishesPublicly).isPresent();
    }

    /** Whether the task holds something private while its repository is public. Asked at each turn's start, which decides what that turn may do. */
    public boolean given(AgentTask task)
    {
        Set<List<String>> waiting = asked.getOrDefault(task.id(), ImmutableSet.of());
        boolean given = holds(task) || !waiting.isEmpty() && waiting.stream().anyMatch(brought(task));
        if (given) {
            // What the conversation was told stays in it, also once a sign-in ends or the thing it came from is deleted.
            tasks.markPrivate(task.id());
            guarded.add(task.id());
            asked.remove(task.id());
        }
        else {
            guarded.remove(task.id());
        }
        return given;
    }

    /** Whether the task works on one side of a backport from a public repository into one that is not, so it gets no login to their host. */
    public boolean hostClosed(AgentTask task)
    {
        String id = task.id().toString();
        return walls().anyMatch(each -> each.targetTaskId().equals(id)) || !copiesOf(task).isEmpty();
    }

    /** Keep other private checkouts and the conversations of agents there out of a public task, with those of an early backport it may not hear of. */
    public List<Path> closedFolders(AgentTask task)
    {
        if (!publicTask(task)) {
            return ImmutableList.of();
        }
        Predicate<String> tellable = tellable(task);
        List<Path> closed = workspaces.findAllRetained().stream().map(Workspace::id).filter(id -> !task.workspaceId().equals(Optional.of(id)) && !tellable.test(id))
                .map(paths::workspace).collect(toImmutableList());
        return Streams.concat(closed.stream(), conversations.in(closed, task).stream(),
                copiesOf(task).stream().flatMap(each -> tasks.find(TaskId.valueOf(each.targetTaskId())).stream()).flatMap(other -> conversations.of(other).stream()))
                .distinct().collect(toImmutableList());
    }

    /** Why a task of a fork that copies a public pull request may not start work there, or anywhere public; empty when it may. */
    public Optional<String> outward(AgentTask task, String workspaceId)
    {
        return walls().anyMatch(each -> each.targetTaskId().equals(task.id().toString())) && hosting.publishesPublicly(workspaceId)
                ? Optional.of("This task's repository is not public, so nothing goes from here to a public one. "
                        + "Report what the pull request breaks with report_backport_check; the user decides what is asked there.")
                : Optional.empty();
    }

    /** Whether what is written in that workspace stays out of this task, whatever the user named: everyone reads the task's repository, and not that one. */
    public boolean keptFrom(AgentTask task, String workspaceId)
    {
        return !repositories.allows(repositories.actor(task), workspaceId, Action.READ) || publicTask(task) && hosting.visibility(workspaceId) != PUBLIC;
    }

    /** The early backports that have something to keep: out of a repository everyone reads, into one they do not. */
    private Stream<EarlyBackport> walls()
    {
        return early.list().stream().filter(each -> hosting.publishesPublicly(each.sourceWorkspaceId()) && hosting.visibility(each.targetWorkspaceId()) != PUBLIC);
    }

    /** Those that copy the pull request this task develops or reviews. */
    private List<EarlyBackport> copiesOf(AgentTask task)
    {
        List<EarlyBackport> here = walls().filter(each -> task.workspaceId().equals(Optional.of(each.sourceWorkspaceId()))).collect(toImmutableList());
        if (here.isEmpty()) {
            return here;
        }
        Optional<AgentReview> review = reviews.findReviewByTask(task.id().toString());
        Set<String> ids = Stream.concat(Stream.of(task.id().toString()), review.flatMap(AgentReview::sourceTaskId).stream()).collect(toImmutableSet());
        Set<Integer> numbers = Stream.concat(task.interactive() ? ownership.linkedPullRequest(task).stream().map(PullRequest::number) : Stream.empty(),
                review.stream().flatMapToInt(each -> each.number().stream()).boxed()).collect(toImmutableSet());
        return here.stream().filter(each -> each.sourceTaskId().filter(ids::contains).isPresent() || numbers.contains(each.number())).collect(toImmutableList());
    }

    private boolean walled(AgentTask task, String workspaceId)
    {
        return copiesOf(task).stream().anyMatch(each -> each.targetWorkspaceId().equals(workspaceId));
    }

    /** Whether what was brought may be given to the running turn. */
    public boolean closed(AgentTask task)
    {
        return !publicTask(task) || guarded.contains(task.id());
    }

    /**
     * Why the task may not get this private thing now; empty when it may.
     *
     * @param name what the user calls it
     * @param names everything it goes by: that name, its ref, its key
     */
    public Optional<String> refusal(AgentTask task, String name, Collection<String> names)
    {
        return refusal(task, name, names, brought(task));
    }

    /**
     * The same, for a tool that knows more of what was brought.
     *
     * @param brought whether something that goes by these names was
     */
    Optional<String> refusal(AgentTask task, String name, Collection<String> names, Predicate<Collection<String>> brought)
    {
        if (!brought.test(names)) {
            asked.computeIfAbsent(task.id(), _ -> ConcurrentHashMap.newKeySet()).add(ImmutableList.copyOf(names));
            return Optional.of(name + " is private and this repository is public, so only the user can bring it in. If you need it, end the turn with a question "
                    + "that offers “Open " + name + "” and “Go on without it”.");
        }
        if (closed(task)) {
            return Optional.empty();
        }
        tasks.markPrivate(task.id());
        return Optional.of(name + " is private and opens with the user's next message: this turn started without anything private, so it can still publish by itself. "
                + "End the turn and say that you need it.");
    }

    /** Why the task may not read this repository of its own host now; empty when it may. */
    public Optional<String> refusal(AgentTask task, HostingRepository repository)
    {
        if (!repositories.allows(repositories.actor(task), repository, identities.visibility(repository.id()), Action.READ)) {
            return Optional.of(RepositoryAccess.DENIED);
        }
        if (identities.visibility(repository.id()) == PUBLIC) {
            return Optional.empty();
        }
        return copiesOf(task).stream().anyMatch(each -> repository(each.targetWorkspaceId()).equalsIgnoreCase(repository.fullPath())) ? Optional.of(WALLED)
                : refusal(task, repository.fullPath(), ImmutableList.of(repository.fullPath()));
    }

    /**
     * Why the task may not read what another workspace holds; empty when it may.
     *
     * @param workspace its id, or the name of its repository
     */
    @Override
    public Optional<String> refusal(AgentTask task, String workspace)
    {
        String workspaceId = workspaces.findAll().stream().filter(each -> each.monitoredRepository().fullName().equalsIgnoreCase(workspace)).map(Workspace::id).findFirst()
                .orElse(workspace);
        if (!repositories.allows(repositories.actor(task), workspaceId, Action.READ)) {
            return Optional.of(RepositoryAccess.DENIED);
        }
        if (hosting.visibility(workspaceId) == PUBLIC) {
            return Optional.empty();
        }
        return walled(task, workspaceId) ? Optional.of(WALLED) : refusal(task, repository(workspaceId), ImmutableList.of(repository(workspaceId)));
    }

    /** One of the user's own is theirs to keep there. */
    @Override
    public Optional<Memory> seen(String workspaceId, Memory memory)
    {
        if (!access.limited(workspaceId)) {
            return Optional.of(memory);
        }
        return held.refusal(workspaceId, memory).isPresent() ? Optional.empty()
                : Optional.of(memory.withReports(memory.reports().stream().map(report -> seen(workspaceId, report)).collect(toImmutableList())));
    }

    /** That somebody reported the memory wrong is told in any case. Of a task that was deleted since, nobody knows any more what it had. */
    private MemoryReport seen(String workspaceId, MemoryReport report)
    {
        boolean open = tasks.find(TaskId.valueOf(report.taskId())).filter(reporter -> held.refusal(workspaceId, reporter).isEmpty()).isPresent();
        return open ? report : new MemoryReport("the reason is " + NOT_ALLOWED, "", report.taskId(), report.at());
    }

    @Override
    public void told(TaskId task, String workspaceId, Memory memory)
    {
        held.tell(task, workspaceId, held.sources(memory));
        listed(task, workspaceId, memory);
    }

    @Override
    public void listed(TaskId task, String workspaceId, Memory memory)
    {
        memory.reports().stream().map(report -> held.sources(AgendaRefs.task(report.taskId())))
                // The words of one that had something closed were left out.
                .filter(sources -> held.refusal(workspaceId, sources).isEmpty()).forEach(sources -> held.tell(task, workspaceId, sources));
    }

    /** Whether an issue, named as owner/repo#12, is not for everyone to read: its repository is not public, or its host shows it to members only. */
    public boolean privateIssue(AgentTask task, String issue)
    {
        String path = issue.substring(0, issue.lastIndexOf('#'));
        int number = Integer.parseInt(issue.substring(issue.lastIndexOf('#') + 1));
        // A closed issue is no longer stored, and on GitLab it may have been for members only.
        return !isPublic(task, path) || identities.listInstances().stream().anyMatch(host -> named(host, path).stream()
                .anyMatch(repository -> issues.find(repository.id(), number).map(RepositoryIssue::confidential).orElse(host.provider() == GITLAB)));
    }

    /** What everyone reads of a saved timeline: no note for members only, and nothing of another repository that is not public. */
    List<PrTimelineEvent> everyones(List<PrTimelineEvent> timeline)
    {
        return timeline.stream().filter(event -> !event.payload().internal())
                .filter(event -> Strings.isNullOrEmpty(event.payload().sourceUrl()) || publicPage(event.payload().sourceUrl(), Instant.MAX))
                .collect(toImmutableList());
    }

    /**
     * Why the running turn may not hear now what the other agents on the same change say: one of them was given something private after this
     * turn started. Empty when it may, and then the task counts as told what they had.
     */
    public Optional<String> hearAlongside(String taskId)
    {
        AgentTask task = tasks.find(TaskId.valueOf(taskId)).orElseThrow();
        if (!closed(task) && alongside(task).anyMatch(other -> wasGiven(task, other))) {
            return Optional.of("The reviewer of this change was given something private, so what it says opens with the user's next message: this turn can still publish by "
                    + "itself. End the turn and say that you need it.");
        }
        alongside(task).forEach(other -> held.tell(task, held.sources(AgendaRefs.task(other.toString()))));
        return Optional.empty();
    }

    /** Why the task may not read what another task answered; empty when it may. */
    public Optional<String> refusal(AgentTask task, AgentTask other)
    {
        if (other.workspaceId().filter(workspaceId -> walled(task, workspaceId)).isPresent()) {
            return Optional.of(WALLED);
        }
        String key = WorkLink.task(other.id().toString());
        return task.workspaceId().flatMap(workspaceId -> held.refusal(workspaceId, other))
                .or(() -> other.workspaceId().filter(workspaceId -> !task.workspaceId().equals(Optional.of(workspaceId))).flatMap(workspaceId -> refusal(task, workspaceId)))
                .or(() -> publicTask(task) && holds(other) ? refusal(task, AgendaRefs.task(other.id().toString()), ImmutableList.of(AgendaRefs.task(other.id().toString()), key))
                        : Optional.empty());
    }

    /**
     * Whether something private that goes by any of these names was brought to the task: the user named it there or in a task this one came from,
     * the work came from it, or the task's agent opened the ticket or the thread before. What they quote or pasted names nothing for them. Always
     * true for a task whose repository is not public.
     */
    public Predicate<Collection<String>> brought(AgentTask task)
    {
        if (!publicTask(task)) {
            return _ -> true;
        }
        Line line = line(task);
        List<AgentTask> started = splits.started(task);
        List<String> words = line.tasks().stream().flatMap(each -> own(each).stream()).collect(toImmutableList());
        Set<String> known = Stream.of(line.from().stream().flatMap(PrivateItems::names),
                        // Anything else may have been open to everyone when it was read, and private since.
                        read(task.id().toString()).filter(link -> neverPublic(link.to())).flatMap(PrivateItems::names),
                        Stream.concat(line.tasks().stream(), started.stream()).filter(each -> !each.id().equals(task.id()))
                                .flatMap(each -> Stream.concat(Stream.of(WorkLink.task(each.id().toString())), each.workspaceId().stream().map(this::repository))),
                        linked.list(task.id().toString()).stream().map(TaskPullRequestLink::repo))
                .flatMap(names -> names)
                .map(name -> name.toLowerCase(Locale.ROOT))
                .collect(toImmutableSet());
        // A fork that copies this pull request early stays closed, also when the user names it here.
        Set<String> walled = copiesOf(task).stream().flatMap(each -> Stream.of(repository(each.targetWorkspaceId()), WorkLink.task(each.targetTaskId())))
                .map(name -> name.toLowerCase(Locale.ROOT)).collect(toImmutableSet());
        return names -> names.stream().map(name -> name.toLowerCase(Locale.ROOT))
                        .noneMatch(name -> walled.stream().anyMatch(wall -> name.equals(wall) || name.startsWith(wall + "#")))
                && names.stream().anyMatch(name -> known.contains(name.toLowerCase(Locale.ROOT)) || words.stream().anyMatch(said -> UserWords.brings(said, name)));
    }

    /** Whether the user named it in a message of this very task, and not only in what they quote or pasted there, or in an answer on one of its cards. */
    boolean named(AgentTask task, String name)
    {
        return own(task).stream().anyMatch(said -> UserWords.brings(said, name));
    }

    /** Resolve a user-supplied destination locally. A handoff does not put the destination in the agent's readable catalogue. */
    public Optional<String> requestedHandoff(AgentTask task, String turn, String selector, boolean backport, Optional<String> defaultFork)
    {
        boolean useDefault = backport && selector.equals("@default");
        boolean requested = messages(task).stream().flatMap(List::stream)
                .filter(request -> request.turnId().equals(turn) && request.message().typed().isPresent())
                .map(request -> UserWords.own(request.message().words()))
                .anyMatch(words -> backport ? requestsBackport(words, selector) : UserWords.brings(words, selector));
        if (!requested || publicTask(task) != backport) {
            return Optional.empty();
        }
        List<Workspace> matches = workspaces.findAll().stream()
                .filter(workspace -> useDefault ? defaultFork.equals(Optional.of(workspace.id()))
                        : workspace.id().equals(selector) || workspace.name().equalsIgnoreCase(selector)
                        || workspace.monitoredRepository().fullName().equalsIgnoreCase(selector) || workspace.monitoredRepository().repo().equalsIgnoreCase(selector))
                .collect(toImmutableList());
        if (matches.size() != 1) {
            return Optional.empty();
        }
        String destination = matches.getFirst().id();
        if (task.workspaceId().equals(Optional.of(destination)) || hosting.publishesPublicly(destination) || walled(task, destination)) {
            return Optional.empty();
        }
        var actor = repositories.actor(task);
        if (repositories.allows(actor, destination, Action.READ)) {
            return Optional.empty();
        }
        var recipient = repositories.actor(destination, Optional.empty());
        if (!repositories.allows(actor, task.workspaceId().orElseThrow(), Action.READ) || !repositories.allows(actor, destination, Action.SHARE)
                || !repositories.allows(recipient, destination, Action.READ) || backport && !repositories.allows(recipient, task.workspaceId().orElseThrow(), Action.READ)) {
            return Optional.empty();
        }
        return Optional.of(destination);
    }

    private static boolean requestsBackport(String words, String selector)
    {
        Matcher request = BACKPORT.matcher(UserWords.normal(words));
        return request.matches() && (selector.equals("@default") ? request.group("destination") == null : selector.equalsIgnoreCase(request.group("destination")));
    }

    /** The other workspaces a task's message may tell about: in a public repository only public ones, and those that were brought in. */
    public Predicate<String> tellable(AgentTask task)
    {
        Predicate<Collection<String>> brought = brought(task);
        var actor = repositories.actor(task);
        return workspaceId -> repositories.allows(actor, workspaceId, Action.READ)
                && (hosting.visibility(workspaceId) == PUBLIC || brought.test(ImmutableList.of(repository(workspaceId))));
    }

    /**
     * Keeps something private out of a running turn that started without anything private.
     *
     * @throws IllegalArgumentException when the words bring it along
     */
    public void checkSteer(AgentTask task, SentWords words)
    {
        if (!closed(task) && (attached(task, words, Instant.MAX) || picksPrivate(task, words.words()))) {
            // It would let the private thing into a turn that can publish by itself. The phone takes 100 characters.
            throw new IllegalArgumentException("This is private and the repository is public. Let it run next instead.");
        }
    }

    /**
     * Whether the task, one it came from, or another agent on the same change was given something private, while its repository is public. A
     * review is told what the tasks whose change it reads were asked to do, so it holds what they hold.
     */
    boolean holds(AgentTask task)
    {
        return publicTask(task) && Stream.concat(Stream.of(task), reviewed(task)).anyMatch(this::holdsItself);
    }

    private boolean holdsItself(AgentTask task)
    {
        if (tasks.markedPrivate(task.id())) {
            return true;
        }
        Line line = line(task);
        List<AgentTask> all = line.tasks();
        // Nobody has read an unknown repository as public yet; only the task's own counts as public until then, which is the careful side there.
        return line.from().stream().anyMatch(link -> fromPrivate(task, link))
                || all.stream().anyMatch(each -> tasks.markedPrivate(each.id()) || workHolds(each))
                || Stream.concat(all.stream(), all.stream().flatMap(each -> splits.started(each).stream())).flatMap(each -> each.workspaceId().stream())
                        .anyMatch(workspaceId -> !task.workspaceId().equals(Optional.of(workspaceId)) && hosting.visibility(workspaceId) != PUBLIC)
                || line.ids().stream().flatMap(id -> linked.list(id).stream()).anyMatch(link -> knownPrivate(link.repo()))
                || all.stream().anyMatch(this::told)
                || line.ids().stream().flatMap(this::read).anyMatch(link -> readPrivate(task, link))
                || Stream.concat(alongside(task), line.rounds().stream().flatMap(number -> workers(task, number))).distinct()
                        .filter(other -> !line.ids().contains(other.toString())).anyMatch(other -> wasGiven(task, other));
    }

    /** Whether another agent was given something private, also while the repository was private and nothing was marked. */
    private boolean wasGiven(AgentTask task, TaskId other)
    {
        return tasks.markedPrivate(other) || tasks.find(other).filter(this::told).isPresent() || read(other.toString()).anyMatch(link -> readPrivate(task, link));
    }

    /** What the other thing of a saved link goes by: its own key, and its name. */
    private static Stream<String> names(WorkLink link)
    {
        return Stream.concat(Stream.of(link.to()), LookUp.name(link.to(), link.title()).map(name -> WorkRefs.request(name, link)).stream());
    }

    private Stream<WorkLink> read(String taskId)
    {
        return links.from(WorkLink.task(taskId)).stream().filter(link -> link.kind() == READ);
    }

    /** A ticket, something in Slack or an email, which was never open to everyone. */
    private static boolean neverPublic(String key)
    {
        return key.startsWith("JIRA:") || WorkLink.isSlack(key) || key.startsWith("MAIL:");
    }

    /** Whether not everyone reads what the agent opened. While the repository was private it could walk to any ticket, issue or pull request. */
    private boolean readPrivate(AgentTask task, WorkLink link)
    {
        String key = link.to();
        return neverPublic(key) || WorkLink.repositoryId(key).isPresent() && privateKey(task, key)
                || key.startsWith("ISSUE:") && (privateKey(task, key)
                        || LookUp.name(key, link.title()).filter(name -> isPublic(task, HostedItems.Named.of(name).path())).isEmpty());
    }

    /** What the task came from, and what every task before it did, back to the first round. */
    List<WorkLink> cameFrom(AgentTask task)
    {
        return line(task).from();
    }

    private List<WorkLink> from(String taskId)
    {
        return origins.of(WorkLink.task(taskId), Optional.empty());
    }

    /**
     * Whose words and sources count for a task: its own, those of the one whose work it reviews, of the one whose request it carries out, of every
     * task it came from, and of those that made a pull request which one of these went on from, back to the first round. The user started the next
     * round from all of the last one.
     *
     * @param ids all of them, with those that were deleted since
     * @param tasks those that are still there
     * @param from what all of them came from
     * @param rounds the numbers of the pull requests they went on from, with the ones too far back to follow
     */
    private record Line(Set<String> ids, List<AgentTask> tasks, List<WorkLink> from, Set<Integer> rounds) {}

    private Line line(AgentTask task)
    {
        List<WorkLink> from = new ArrayList<>(from(task.id().toString()));
        Set<String> ids = Stream.of(Stream.of(task.id().toString()), splits.requester(task).stream().map(other -> other.id().toString()),
                        reviews.findReviewByTask(task.id().toString()).flatMap(AgentReview::sourceTaskId).stream(), taskIds(from)).flatMap(each -> each)
                .collect(toCollection(LinkedHashSet::new));
        Set<Integer> rounds = new LinkedHashSet<>();
        Queue<Integer> open = new ArrayDeque<>();
        ids.stream().flatMap(id -> lastRounds(task, id)).filter(rounds::add).forEach(open::add);
        for (int round = 0; round < ROUNDS && !open.isEmpty(); round++) {
            for (String maker : ownership.makers(task.workspaceId().orElseThrow(), open.remove())) {
                if (ids.add(maker)) {
                    List<WorkLink> before = from(maker);
                    from.addAll(before);
                    Stream.concat(Stream.of(maker), taskIds(before).filter(ids::add)).flatMap(id -> lastRounds(task, id)).filter(rounds::add).forEach(open::add);
                }
            }
        }
        return new Line(ids, ids.stream().flatMap(id -> tasks.find(TaskId.valueOf(id)).stream()).collect(toImmutableList()), from, rounds);
    }

    private static Stream<String> taskIds(List<WorkLink> from)
    {
        return from.stream().flatMap(link -> WorkLink.taskId(link.to()).stream());
    }

    /** The user's tasks whose change this one reviews. */
    private Stream<AgentTask> reviewed(AgentTask task)
    {
        return reviews.findReviewByTask(task.id().toString()).stream()
                .flatMap(review -> Stream.concat(review.sourceTaskId().stream(), review.number().stream().boxed()
                        .flatMap(number -> ownership.taskIds(review.workspaceId(), number).stream())))
                .flatMap(id -> tasks.find(TaskId.valueOf(id)).stream()).filter(AgentTask::interactive);
    }

    /** The other agents on the same change. What one of them learned reaches the others in findings and in talks the user shares. */
    private Stream<TaskId> alongside(AgentTask task)
    {
        String id = task.id().toString();
        String workspaceId = task.workspaceId().orElseThrow();
        Optional<AgentReview> review = reviews.findReviewByTask(id);
        if (review.isPresent()) {
            return review.orElseThrow().number().stream().boxed().flatMap(number -> ownership.taskIds(workspaceId, number).stream()).map(TaskId::valueOf);
        }
        // Read from stored rows only: every turn waits for the answer, so it must not run Git or wait on the workspace.
        Optional<Integer> number = ownership.linkedPullRequest(task).map(PullRequest::number);
        return reviews.listReviews(workspaceId).stream()
                .filter(each -> each.sourceTaskId().filter(id::equals).isPresent() || number.filter(value -> each.number().equals(OptionalInt.of(value))).isPresent())
                .map(each -> TaskId.valueOf(each.taskId()));
    }

    /**
     * The tasks and the reviewers of a pull request that the user went on from, whose findings and answers come along with the work. Read from
     * stored rows only, as {@link #alongside} is.
     */
    private Stream<TaskId> workers(AgentTask task, int number)
    {
        return held.workers(task.workspaceId().orElseThrow(), number).map(TaskId::valueOf);
    }

    /** The pull requests in the task's own repository that the user went on from with one of its line, by their numbers. */
    private Stream<Integer> lastRounds(AgentTask task, String id)
    {
        Optional<Long> repository = workspaces.findHostingRepositoryId(task.workspaceId().orElseThrow());
        return wentOnFrom(id).filter(link -> WorkLink.repositoryId(link.to()).equals(repository)).flatMap(link -> WorkLink.pullRequestNumber(link.to()).stream());
    }

    /** A task that was started on a pull request works on that one, also when its start was saved like this as it was deleted. */
    private Stream<WorkLink> wentOnFrom(String taskId)
    {
        List<WorkLink> saved = links.from(WorkLink.task(taskId));
        Set<String> worksOn = saved.stream().filter(link -> link.kind() == WORKS_ON).map(WorkLink::to).collect(toImmutableSet());
        return saved.stream().filter(link -> link.kind() == CAME_FROM && WorkLink.repositoryId(link.to()).isPresent() && !worksOn.contains(link.to()));
    }

    /** The task's messages; empty once its log is gone. */
    private Optional<List<TaskRequests.Request>> messages(AgentTask task)
    {
        try {
            return Optional.of(requests.read(task.id()));
        }
        catch (AgentStorageException e) {
            return Optional.empty();
        }
    }

    /** What the user typed in these messages, and what they answered on the task's cards. The Assistant allows cards for them, but answers none. */
    private List<String> words(AgentTask task, List<TaskRequests.Request> messages)
    {
        return Stream.concat(messages.stream().map(message -> message.message().words()),
                approvals.listResolved(task.id()).stream().flatMap(approval -> approval.decision().stream()).flatMap(decision -> decision.answers().values().stream()))
                .map(SlackAddress::toThreads).collect(toImmutableList());
    }

    /** All of the task's words without what the user quotes there or may have pasted, so that nobody else's text names anything for them. */
    private List<String> own(AgentTask task)
    {
        return words(task, messages(task).orElse(ImmutableList.of())).stream().map(UserWords::own).map(own -> REQUEST.matcher(own).replaceAll("$1!"))
                .collect(toImmutableList());
    }

    /** Whether the task's messages bring something private. What a task without a log was told can no longer be known. */
    private boolean told(AgentTask task)
    {
        return messages(task).map(messages -> {
            List<String> words = words(task, messages);
            Stream<String> beside = messages.stream().flatMap(sent -> AttachedPage.attached(sent.message()).stream().flatMap(page -> named(page.address(), sent.at())));
            return messages.stream().anyMatch(sent -> attached(task, sent.message(), sent.at()) || picksPrivate(task, sent.message().words()))
                    || namesPrivate(task, Stream.concat(words.stream(), beside).collect(toImmutableList()));
        }).orElse(true);
    }

    /**
     * What an address beside the words names, as a typed name does: a ticket, which can also stand there by its key, a thread in Slack, or the repository
     * that the page is of. What else it holds, such as a ticket's key in the name of a branch, is no name.
     */
    private Stream<String> named(String address, Instant at)
    {
        if (!address.startsWith("http") || SlackAddress.of(address).isPresent() || !JiraTicketReference.linked(connections, address).isEmpty()
                || onJira(address) && address.contains("selectedIssue=")) {
            return Stream.of(SlackAddress.toThreads(address));
        }
        return publicPage(address, at) ? Stream.of() : identities.listInstances().stream().filter(host -> address.startsWith(host.webBaseUrl() + "/")).map(host -> {
            String path = address.substring(host.webBaseUrl().toString().length() + 1).replaceFirst("[?#].*$", "");
            return host.provider() == GITLAB ? path.replaceFirst("/-/.*$", "") : path.replaceFirst("^([^/]*/[^/]*)/.*$", "$1");
        });
    }

    /** What Shifting keeps about a task's work is the user's alone: a ticket, their text, an Epic with its order, and links to such things. */
    private boolean workHolds(AgentTask task)
    {
        return workItems.findByIdentity(WorkLink.task(task.id().toString()))
                .filter(item -> !open(task, item) || item.epicId().isPresent() || !item.contextLinks().stream().allMatch(link -> open(task, link.targetId()))).isPresent();
    }

    /** Whether nothing in the item is the user's alone: the task made it, or it is an issue everyone reads with no text of theirs beside it. */
    boolean open(AgentTask task, WorkItem item)
    {
        return made(task, item) || item.links().stream().noneMatch(link -> link.reference().kind() == GoalItemKind.JIRA)
                && item.links().stream().flatMap(link -> link.issueSource().stream()).anyMatch(issue -> !privateIssue(task, issue.repo() + "#" + issue.number())
                        // Work that was published as an issue has its title and text there.
                        && item.title().strip().equals(issue.title().strip())
                        && (item.acceptanceCriteria().isBlank() || item.acceptanceCriteria().strip().equals(issue.body().strip())));
    }

    private boolean open(AgentTask task, String target)
    {
        return target.startsWith("ISSUE:") ? !privateKey(task, target) : workItems.findByIdentity(target).or(() -> workItems.find(target))
                .filter(item -> open(task, item)).isPresent();
    }

    /** Whether the task's agent wrote the item and the user has not changed it since. */
    public boolean made(AgentTask task, WorkItem item)
    {
        return links.from(WorkLink.work(item.id())).stream().anyMatch(link -> link.to().equals(WorkLink.task(task.id().toString())))
                && item.history().stream().noneMatch(event -> event.action().equals("EDIT"));
    }

    /** Whether what the task came from is private: a page as it was when the task got it, anything else as it is now. */
    private boolean fromPrivate(AgentTask task, WorkLink link)
    {
        return WorkLink.isPage(link.to()) ? LookUp.name(link.to(), "").filter(address -> publicPage(address, link.at())).isEmpty()
                // The user may have been on an issue of another repository.
                : link.to().startsWith("ISSUE:") ? readPrivate(task, link) || membersOnly(link) : privateKey(task, link.to());
    }

    /** Whether an issue is known to be one that only the members of its project see, whichever project that is. */
    private boolean membersOnly(WorkLink link)
    {
        return LookUp.name(link.to(), link.title()).map(name -> HostedItems.Named.of(name).path()).stream()
                .flatMap(path -> identities.listInstances().stream().flatMap(host -> named(host, path).stream()))
                .anyMatch(repository -> issues.findByRemoteId(repository.id(), EpicSources.issueId(link.to())).filter(RepositoryIssue::confidential).isPresent());
    }

    /** A task in the line is judged by its own repository and messages, and an issue here only by whether its own project keeps it to its members. */
    private boolean privateKey(AgentTask task, String key)
    {
        if (key.startsWith("TASK:")) {
            return false;
        }
        Optional<WorkspaceHostingBinding> own = task.workspaceId().flatMap(workspaces::findHostingBinding);
        if (key.startsWith("ISSUE:")) {
            return own.flatMap(binding -> issues.findByRemoteId(binding.monitoredRepositoryId(), EpicSources.issueId(key))).filter(RepositoryIssue::confidential).isPresent();
        }
        return WorkLink.repositoryId(key).map(id -> own.filter(binding -> binding.monitoredRepositoryId() == id).isEmpty() && identities.visibility(id) != PUBLIC).orElse(true);
    }

    /** Whether something private stands beside the user's words: a page, what Ask answered, a mail, a Slack message or the Assistant's notes. */
    private boolean attached(AgentTask task, SentWords message, Instant at)
    {
        // A message from before messages said what was typed is one text.
        String beside = message.typed().isPresent() ? message.beside() : message.text();
        List<String> pages = AttachedPage.addresses(beside);
        // Ask looks at tickets, tasks and other repositories for its answer, wherever it was asked.
        return message.hasNotes() || beside.contains("Added here: “What Ask answered”") || beside.contains("<slack-messages>") || GOOGLE.matcher(beside).find()
                || pages.size() < PAGES.matcher(beside).results().count() || !pages.stream().allMatch(page -> publicPage(page, at))
                // Links whose page was taken out.
                || AttachedPage.in(message.text()).stream().filter(page -> page.linkCount() > 0).count() < LINKS.matcher(beside).results().count()
                // Without the pull request beside them, nobody can tell whose they are and what their reviewer was given.
                || OPEN_POINTS.matcher(beside).find() && wentOnFrom(task.id().toString()).findAny().isEmpty();
    }

    /**
     * Whether the page is one of a repository that anyone can read, such as an issue there, or of a domain that the user opened to every repository.
     *
     * @param at when the address was saved. A repository that had the name in it then counts, too. One that had lost it by then does not: the
     *         page may be a new repository's that nobody told Shifting about. At {@link Instant#MAX}, only the names of today count
     */
    boolean publicPage(String address, Instant at)
    {
        // What is on a Jira site stays private, also when the website above it is open to all.
        if (access.openToAll(address) && !onJira(address)) {
            return true;
        }
        for (HostingInstance instance : identities.listInstances()) {
            String base = instance.webBaseUrl().toString();
            // The pattern goes one level deeper for each folder, and no real address is that long.
            Matcher page = REPOSITORY_PAGE.matcher(address.startsWith(base + "/") && address.length() <= ADDRESS ? address.substring(base.length()) : "");
            if (page.matches()) {
                List<HostingRepository> now = repositories(instance, page.group(1));
                List<HostingRepository> then = identities.findFormerRepositories(server(instance), page.group(1)).entrySet().stream()
                        .filter(former -> at.isBefore(former.getValue())).map(Map.Entry::getKey).collect(toImmutableList());
                // Shifting may hear late that a repository was renamed which it does not watch, and the page may be from after that.
                return allPublic(ImmutableList.<HostingRepository>builder().addAll(now).addAll(then).build()) && (!now.isEmpty() || then.stream().allMatch(this::watched));
            }
        }
        return false;
    }

    private boolean watched(HostingRepository repository)
    {
        return workspaces.findByHostingRepositoryId(repository.id()).filter(workspace -> workspaces.isWatched(workspace.id())).isPresent();
    }

    private boolean onJira(String address)
    {
        Optional<String> host = SourceAccess.host(address);
        return connections.list().stream().flatMap(connection -> connection.sites().stream()).anyMatch(site -> SourceAccess.host(site.url()).equals(host));
    }

    /** A picked item and a linked ticket put their title and text beside the words, whatever the sentence says of them. */
    private boolean picksPrivate(AgentTask task, String words)
    {
        return ComposerItems.picked(words).stream().anyMatch(ref -> switch (AgendaRefs.kind(ref)) {
            case PR -> AgendaRefs.numbered(ref).filter(numbered -> isPublic(task, numbered.repo())).isEmpty();
            case ISSUE -> AgendaRefs.numbered(ref).filter(numbered -> !privateIssue(task, numbered.repo() + "#" + numbered.number())).isEmpty();
            default -> true;
        });
    }

    /** Whether the user's words name something private, as far as what is stored can tell; a tool finds out about the rest. */
    private boolean namesPrivate(AgentTask task, List<String> messages)
    {
        String said = UserWords.withoutTitles(String.join("\n", messages));
        Predicate<String> named = name -> messages.stream().anyMatch(words -> UserWords.brings(words, name));
        // Only of the few that are named it matters whether they are public.
        return !JiraTicketReference.linked(connections, said).isEmpty() || JiraTicketReference.named(connections, jira, said).stream().anyMatch(named)
                // Nothing opens in a workspace that no page is signed in to, such as one that a public project invites everybody to.
                || SlackAddress.in(said).stream().filter(address -> slack.at(address.host()).isPresent()).map(SlackAddress::link).anyMatch(named)
                || workspaces.findAll().stream().filter(other -> named.test(other.monitoredRepository().fullName()) && !own(task, other.monitoredRepository().fullName()))
                        .anyMatch(other -> hosting.visibility(other.id()) != PUBLIC);
    }

    /** A pull request the user linked puts only its name into the message, so an unknown repository waits for the tool that reads it. */
    private boolean knownPrivate(String repository)
    {
        return identities.listInstances().stream().flatMap(instance -> repositories(instance, repository).stream()).map(found -> identities.visibility(found.id()))
                .anyMatch(visibility -> visibility != PUBLIC && visibility != UNKNOWN);
    }

    /** The task's own repository counts as public here: its own visibility decides about the task as a whole. */
    private boolean isPublic(AgentTask task, String repository)
    {
        if (own(task, repository)) {
            return true;
        }
        List<HostingRepository> named = identities.listInstances().stream().flatMap(host -> named(host, repository).stream()).collect(toImmutableList());
        return own(task, named) || allPublic(named);
    }

    private boolean own(AgentTask task, String repository)
    {
        return task.workspaceId().map(this::repository).filter(repository::equalsIgnoreCase).isPresent();
    }

    /** Whether it is the task's own and no other, as a name from before a rename can say. */
    private boolean own(AgentTask task, List<HostingRepository> named)
    {
        return !named.isEmpty() && named.stream()
                .allMatch(repository -> task.workspaceId().flatMap(workspaces::findHostingRepositoryId).filter(id -> id == repository.id()).isPresent());
    }

    /**
     * What a name on this host means that Shifting saved itself, such as a pick's: the repositories that have it or, when none does, those that
     * had it before. Shifting knew the one that was meant, so it is among them unless another one took the name.
     */
    private List<HostingRepository> named(HostingInstance host, String path)
    {
        List<HostingRepository> now = repositories(host, path);
        return now.isEmpty() ? ImmutableList.copyOf(identities.findFormerRepositories(server(host), path).keySet()) : now;
    }

    private List<HostingRepository> repositories(HostingInstance instance, String path)
    {
        return identities.findRepositories(server(instance), path);
    }

    private static HostingServer server(HostingInstance instance)
    {
        return new HostingServer(instance.provider(), instance.webBaseUrl(), instance.apiBaseUrl());
    }

    private boolean allPublic(List<HostingRepository> repositories)
    {
        return !repositories.isEmpty() && repositories.stream().allMatch(repository -> identities.visibility(repository.id()) == PUBLIC);
    }

    private String repository(String workspaceId)
    {
        return workspaces.findById(workspaceId).map(workspace -> workspace.monitoredRepository().fullName()).orElse(workspaceId);
    }
}
