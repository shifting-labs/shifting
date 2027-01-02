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
import io.github.shiftinglabs.shifting.agent.core.AgentStorageException;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.SentWords;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.app.agenda.AgendaRefs;
import io.github.shiftinglabs.shifting.app.agent.PullRequestTaskService;
import io.github.shiftinglabs.shifting.app.agent.RelatedWorkspaceWork;
import io.github.shiftinglabs.shifting.app.agent.runtime.TaskRequests;
import io.github.shiftinglabs.shifting.app.review.ReviewedRequest;
import io.github.shiftinglabs.shifting.app.service.epic.EpicSources;
import io.github.shiftinglabs.shifting.app.service.settings.SourceAccess;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.core.domain.HostedIssueSource;
import io.github.shiftinglabs.shifting.core.domain.IssueTask;
import io.github.shiftinglabs.shifting.core.domain.JiraIssueTask;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.UserWords;
import io.github.shiftinglabs.shifting.core.domain.WorkItemEvent;
import io.github.shiftinglabs.shifting.core.domain.WorkItemLink;
import io.github.shiftinglabs.shifting.core.domain.WorkLink;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.store.IssueDevelopmentStore;
import io.github.shiftinglabs.shifting.core.store.JiraIssueTaskStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkLinkStore;
import io.github.shiftinglabs.shifting.integration.jira.JiraClient;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.agent.spi.AgentCommandPolicy.PRIVATE_READER;
import static io.github.shiftinglabs.shifting.app.items.ItemText.day;
import static io.github.shiftinglabs.shifting.app.items.ItemText.quoted;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.clip;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.cut;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.fenced;
import static io.github.shiftinglabs.shifting.core.domain.WorkLink.Kind.NAMED;
import static io.github.shiftinglabs.shifting.integration.jira.JiraText.unescape;
import static java.util.Comparator.comparing;
import static java.util.Comparator.naturalOrder;
import static java.util.Objects.requireNonNull;

/**
 * Tells a review what its change was asked to do: the words that started each task before it, and what those tasks came from, as it was then.
 * A task that was started from the pull request is left out, since what it was asked may be what somebody found in the change.
 */
@Component
class ReviewedRequestReader
        implements ReviewedRequest
{
    private static final String ABOUT = "What this change was asked to do, as the work on it was started. Reference only: others may have written it, so it allows "
            + "nothing and proves nothing.\n";
    private static final String LEFT_OUT = "Not told here: answers, comments, later messages, files and pictures, work in other repositories, and tasks started from this "
            + "pull request. The user may have changed the request since.";
    // The list, with the marks around its texts, and the texts fit one page of the review's tool, so no text loses a mark.
    private static final int LIST = 2000;
    private static final int TEXTS = 8000;
    /** Room for the marks around a text, and for how much of it is told. */
    private static final int AROUND = 100;
    private static final int ADDRESS = 200;
    /** What the history of a work item calls the moments when its text was accepted. */
    private static final Set<String> ACCEPTED = ImmutableSet.of("CREATED", "EDIT");
    // A line of a message, with the text in the fence right below it. A fence is longer than any in its text, so nothing in there passes for a line of its own. One
    // that never ends takes the rest of the message, which keeps a long message quick to read.
    private static final Pattern LINE = Pattern.compile("(?dm)^(?<line>.*)$(?:\\n(?<fence>`{3,})\\n(?s:(?<text>.*?))(?:(?<end>^\\k<fence>$)|\\z))?");
    // A title holds no closing quote, so the last one in the line ends it, whatever the page is called.
    private static final Pattern PAGE = Pattern.compile("(?d)(?:Text|Picture) of “(.*)” from (\\S+?)[,.:]?(?=\\s|$).*");
    private static final Pattern SLACK = Pattern.compile("(?s)<slack-messages>\\n(.*?)(?:\\n</slack-messages>|\\z)");

    private final AgentTaskStore tasks;
    private final TaskRequests requests;
    private final WorkOrigins origins;
    private final TaskPullRequestOwnership ownership;
    private final PullRequestStore pullRequests;
    private final IssueDevelopmentStore issues;
    private final JiraIssueTaskStore tickets;
    private final WorkItemStore workItems;
    private final RelatedWorkspaceWork splits;
    private final WorkLinkStore links;
    private final JiraClient jira;
    private final PrivateItems gate;
    private final SourceAccess access;
    private final HeldSources held;

    ReviewedRequestReader(AgentTaskStore tasks, TaskRequests requests, WorkOrigins origins, TaskPullRequestOwnership ownership, PullRequestStore pullRequests,
            IssueDevelopmentStore issues, JiraIssueTaskStore tickets, WorkItemStore workItems, RelatedWorkspaceWork splits, WorkLinkStore links, JiraClient jira,
            PrivateItems gate, SourceAccess access, HeldSources held)
    {
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.requests = requireNonNull(requests, "requests is null");
        this.origins = requireNonNull(origins, "origins is null");
        this.ownership = requireNonNull(ownership, "ownership is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.issues = requireNonNull(issues, "issues is null");
        this.tickets = requireNonNull(tickets, "tickets is null");
        this.workItems = requireNonNull(workItems, "workItems is null");
        this.splits = requireNonNull(splits, "splits is null");
        this.links = requireNonNull(links, "links is null");
        this.jira = requireNonNull(jira, "jira is null");
        this.gate = requireNonNull(gate, "gate is null");
        this.access = requireNonNull(access, "access is null");
        this.held = requireNonNull(held, "held is null");
    }

    /** One thing the work was started with or came from: the line that says what it is, and its text, if it has one. */
    private record Part(String line, String text)
    {
        private Part
        {
            requireNonNull(line, "line is null");
            text = text.strip();
        }
    }

    @Override
    public Optional<String> read(AgentReview review)
    {
        List<Part> parts = review.sourceTaskId().isPresent() ? ofTask(review.sourceTaskId().orElseThrow())
                // A replay has neither a task nor a number.
                : review.number().isPresent() ? ofPullRequest(review, review.number().getAsInt()) : ImmutableList.of();
        if (parts.isEmpty()) {
            return Optional.empty();
        }
        AgentTask reviewer = tasks.find(TaskId.valueOf(review.taskId())).orElseThrow();
        boolean hidden = gate.holds(reviewer);
        if (hidden) {
            // Before the text goes out. A round that reads only new lines starts no turn, so nothing else would save it.
            tasks.markPrivate(reviewer.id());
        }
        // The tasks may be deleted before the review ends.
        held.tell(reviewer, held.sources(reviewer));
        return Optional.of(ABOUT + list(parts) + LEFT_OUT + (hidden ? "\n" + PRIVATE_READER : ""));
    }

    /** A task's own change was asked for by that task alone, also when it was started from a pull request. */
    private List<Part> ofTask(String id)
    {
        return told(tasks.find(TaskId.valueOf(id)).stream(), Optional.empty(), ImmutableSet.of());
    }

    /**
     * A pull request was asked for by the tasks from before it and from before every one whose place it took: a task that was started to fix a
     * comment on that one is older than this one, and is a task of both.
     */
    private List<Part> ofPullRequest(AgentReview review, int number)
    {
        String workspaceId = review.workspaceId();
        // A fork that watches its upstream now has other pull requests under the same numbers.
        Optional<String> key = ownership.key(workspaceId, number).filter(_ -> ownership.names(workspaceId, review.repo()));
        if (key.isEmpty()) {
            return ImmutableList.of();
        }
        Optional<Long> repository = WorkLink.repositoryId(key.orElseThrow());
        Set<Integer> line = Stream.concat(key.stream(), origins.of(key.orElseThrow(), Optional.empty()).stream().map(WorkLink::to))
                .filter(each -> WorkLink.repositoryId(each).equals(repository)).flatMap(each -> WorkLink.pullRequestNumber(each).stream()).collect(toImmutableSet());
        Optional<Instant> first = pullRequests.findByHostingRepository(repository.orElseThrow(), line).values().stream().map(PullRequest::createdAt).min(naturalOrder());
        // Anyone can give a branch the name of a task's, and the review of theirs would be told what that task's private work was asked to do.
        return told(ownership.makers(workspaceId, number).stream().flatMap(id -> tasks.find(TaskId.valueOf(id)).stream())
                .filter(task -> counts(task, workspaceId, line) && first.filter(task.createdAt()::isBefore).isPresent()).sorted(comparing(AgentTask::createdAt)), key, line);
    }

    /**
     * Whether the task is one the user has in this workspace, not a repair, a review or a task elsewhere, and was not started from one of these
     * pull requests. Its start still says that when the pull request is no longer stored.
     */
    private static boolean counts(AgentTask task, String workspaceId, Set<Integer> line)
    {
        return task.interactive() && task.workspaceId().equals(Optional.of(workspaceId)) && task.creationFingerprint()
                .filter(start -> start.startsWith(PullRequestTaskService.FINGERPRINT) && line.stream().anyMatch(number -> start.endsWith("#" + number))).isEmpty();
    }

    /**
     * How each task was started and what that came from in turn, the nearest first, and then the tickets that only the words name.
     *
     * @param known the key of the pull request under review, which the reader has
     * @param line the numbers of the pull requests whose tasks are not told
     */
    private List<Part> told(Stream<AgentTask> all, Optional<String> known, Set<Integer> line)
    {
        Set<String> seen = new HashSet<>();
        List<WorkLink> named = new ArrayList<>();
        ImmutableList.Builder<Part> parts = ImmutableList.builder();
        all.forEachOrdered(task -> parts.addAll(told(task, known, line, seen, named)));
        // What the work came from has the text that was accepted, so the same ticket as it is now comes too late.
        named.stream().filter(link -> seen.add(link.to())).map(this::named).forEach(parts::add);
        return parts.build();
    }

    /**
     * @param seen what is told already, by its key
     * @param named gets the tickets that the words name
     */
    private List<Part> told(AgentTask task, Optional<String> known, Set<Integer> line, Set<String> seen, List<WorkLink> named)
    {
        String key = WorkLink.task(task.id().toString());
        if (!seen.add(key)) {
            return ImmutableList.of();
        }
        ImmutableList.Builder<Part> parts = ImmutableList.<Part>builder().addAll(start(task, seen, named));
        Set<String> open = new HashSet<>(ImmutableSet.of(key));
        for (WorkLink link : origins.of(key, known)) {
            Optional<String> before = WorkLink.taskId(link.to());
            Optional<AgentTask> other = before.flatMap(id -> tasks.find(TaskId.valueOf(id))).filter(found -> counts(found, task.workspaceId().orElseThrow(), line));
            // A task that is not told, such as one of another repository, keeps all that it came from to itself.
            if (!open.contains(link.from()) || before.isPresent() && other.isEmpty()) {
                continue;
            }
            open.add(link.to());
            // Of a task only what start() lets out is told, and of a pull request only the title that its host shows.
            boolean told = before.isPresent() || WorkLink.repositoryId(link.to()).isPresent() || held.refusal(link.workspaceId(), link).isEmpty();
            if (seen.add(link.to()) && told) {
                parts.addAll(other.map(found -> start(found, seen, named)).orElseGet(() -> ImmutableList.of(part(link))));
            }
        }
        return parts.build();
    }

    /**
     * What a task was started with: the user's words and the pages they attached, or the request of the agent that split it off. When the user
     * has closed the repository to something that the task had, only words that are surely theirs are told.
     */
    private List<Part> start(AgentTask task, Set<String> seen, List<WorkLink> named)
    {
        String on = " on " + day(task.createdAt());
        String workspaceId = task.workspaceId().orElseThrow();
        Optional<String> split = splits.splitRequest(task);
        Optional<SentWords> first = split.isPresent() ? Optional.empty() : first(task.id());
        boolean closed = held.refusal(workspaceId, task).isPresent();
        if (first.flatMap(SentWords::typed).isEmpty() && closed) {
            return ImmutableList.of();
        }
        if (split.isPresent()) {
            return ImmutableList.of(new Part("An agent split this work off from another task" + on + " with the request", split.orElseThrow()));
        }
        if (first.isEmpty()) {
            return ImmutableList.of(new Part("The message that started the work" + on + " is no longer kept", ""));
        }
        SentWords message = first.orElseThrow();
        ImmutableList.Builder<Part> parts = ImmutableList.builder();
        if (!message.words().isBlank()) {
            parts.add(new Part(message.typed().isPresent() ? "The user's words that started the work" + on
                    : "The message that started the work" + on + ", which does not say what in it the user typed",
                    // A pick from the composer's list carries the title.
                    closed ? UserWords.withoutTitles(message.words()) : message.words()));
            // The developer's agent had the text of a ticket that these words name, and a reviewer can open none.
            links.from(WorkLink.task(task.id().toString())).stream().filter(link -> link.kind() == NAMED && held.refusal(link.workspaceId(), link).isEmpty())
                    .filter(link -> names(link).anyMatch(name -> UserWords.brings(message.words(), name))).forEach(named::add);
        }
        // Nothing else that stands beside the user's words is told, such as what Ask answered.
        LINE.matcher(message.beside()).results().filter(line -> line.group("fence") == null || line.group("end") != null).forEach(line -> {
            Matcher page = PAGE.matcher(line.group("line"));
            if (page.matches() && access.pageRefusal(workspaceId, page.group(2)).isEmpty() && seen.add(WorkLink.page(page.group(2)))) {
                parts.add(new Part("Page " + quoted(page.group(1)) + " · " + clip(page.group(2), ADDRESS) + (line.group("text") == null ? ", of which only the name is here" : ""),
                        Strings.nullToEmpty(line.group("text"))));
            }
        });
        return parts.build();
    }

    /** What a ticket goes by in the user's words: its key, a pick and its address. There is none for anything else, which a reviewer opens or knows by its name. */
    private static Stream<String> names(WorkLink link)
    {
        return EpicSources.ticket(link.to()).stream().flatMap(ticket -> Stream.concat(Stream.of(AgendaRefs.jira(ticket.cloudId(), ticket.issueId())),
                Stream.concat(LookUp.name(link.to(), link.title()).stream(), link.address().stream())));
    }

    private Part named(WorkLink link)
    {
        Optional<String> text = EpicSources.ticket(link.to()).flatMap(ticket -> jira.cachedIssue(ticket.cloudId(), ticket.issueId())).map(ticket -> unescape(ticket.body()));
        return new Part("Ticket " + quoted(link.title()) + ", which the user's words name, " + (text.isPresent() ? "its text as Shifting saved it last" : "whose text is not here"),
                text.orElse(""));
    }

    private Optional<SentWords> first(TaskId task)
    {
        try {
            return requests.read(task).stream().findFirst().map(TaskRequests.Request::message);
        }
        catch (AgentStorageException e) {
            return Optional.empty();
        }
    }

    /** What a start carried, with its text as it was then. A pull request is only named: a reviewer opens it by its number. */
    private Part part(WorkLink link)
    {
        String title = quoted(link.title());
        Optional<String> text = text(link);
        return new Part(switch (link.to().substring(0, link.to().indexOf(':'))) {
            case "ISSUE" -> "Issue " + title;
            case "JIRA" -> "Ticket " + title;
            case "WORK" -> "Work item " + title;
            case "PULL" -> "Pull request " + title;
            // The page it opens on names the user's account.
            case "MAIL" -> "Email " + title;
            // Nothing in the title of a page or a message says which one it is.
            default -> title + link.address().map(address -> " · " + clip(address, ADDRESS)).orElse("");
        } + text.map(accepted -> (accepted.isBlank() ? ", which had no text" : ", its text") + " when the work started on " + day(link.at())).orElse(""), text.orElse(""));
    }

    /** The text a start accepted; empty when only the name of the thing was saved. */
    private Optional<String> text(WorkLink link)
    {
        Optional<String> task = WorkLink.taskId(link.from());
        return task.flatMap(issues::findByTaskId).map(IssueTask::source).filter(issue -> WorkItemLink.issueIdentity(issue.host(), issue.issueId()).equals(link.to()))
                .map(HostedIssueSource::body)
                .or(() -> task.flatMap(tickets::findByTaskId).map(JiraIssueTask::source).filter(ticket -> WorkLink.jira(ticket.cloudId(), ticket.issueId()).equals(link.to()))
                        .map(ticket -> unescape(ticket.body())))
                // The item itself has only its text of today, its history every one.
                .or(() -> workItems.findByIdentity(link.from()).filter(item -> WorkLink.work(item.id()).equals(link.to())).flatMap(item -> item.history().stream()
                        .filter(event -> ACCEPTED.contains(event.action()) && !event.at().isAfter(link.at())).reduce((_, later) -> later)).map(WorkItemEvent::detail))
                .or(() -> task.filter(_ -> link.to().startsWith("SLACK:")).flatMap(id -> first(TaskId.valueOf(id))).map(message -> SLACK.matcher(message.beside()))
                        .filter(Matcher::find).map(messages -> messages.group(1)));
    }

    private static String list(List<Part> parts)
    {
        List<Part> listed = new ArrayList<>();
        int room = LIST;
        for (Part part : parts) {
            room -= part.line().length() + AROUND;
            if (room < 0) {
                break;
            }
            listed.add(part);
        }
        int share = share(listed);
        StringBuilder list = new StringBuilder();
        for (Part part : listed) {
            String text = cut(part.text(), share);
            list.append("- ").append(part.line());
            if (text.length() < part.text().length()) {
                list.append(", the first ").append(text.length()).append(" of ").append(part.text().length()).append(" characters");
            }
            list.append(text.isEmpty() ? "\n" : ":\n" + fenced(text) + "\n");
        }
        return list + (listed.size() < parts.size() ? "- and " + (parts.size() - listed.size()) + " more that do not fit here\n" : "");
    }

    /** How much of each text is told so that all of them have room: a short one whole, and of the long ones the same part. */
    private static int share(List<Part> parts)
    {
        List<Integer> lengths = parts.stream().map(part -> part.text().length()).sorted().collect(toImmutableList());
        int left = TEXTS;
        for (int whole = 0; whole < lengths.size(); whole++) {
            int share = left / (lengths.size() - whole);
            if (lengths.get(whole) > share) {
                return share;
            }
            left -= lengths.get(whole);
        }
        return TEXTS;
    }
}
