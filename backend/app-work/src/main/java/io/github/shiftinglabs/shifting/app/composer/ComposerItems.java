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
package io.github.shiftinglabs.shifting.app.composer;

import com.google.common.base.Splitter;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.ActivityState;
import io.github.shiftinglabs.shifting.app.agenda.AgendaRefs;
import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssue;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssuePage;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.RepositoryIssueStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import io.github.shiftinglabs.shifting.integration.jira.JiraConnections;
import io.github.shiftinglabs.shifting.integration.jira.JiraDtos;
import io.github.shiftinglabs.shifting.integration.jira.JiraIssue;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.ellipsize;
import static java.util.Objects.requireNonNull;

/**
 * The pull requests, issues, Jira tickets and work items a composer's pr:, issue:, jira: and work: lists offer, and what a task's agent is
 * told about the ones a message picked or links. Everything is read from what Shifting stores, except a linked Jira ticket it has not saved yet.
 */
@Service
public class ComposerItems
{
    /** A pick as the composer writes it: its label, then its ref. */
    private static final Pattern PICKED = Pattern.compile("\\[([^\\]\\n]+)\\]\\(((?:pr|issue|jira|work):[^)\\s]+)\\)");
    /** A Jira ticket's browser address: its site's host, then its key. */
    private static final Pattern TICKET_LINK = Pattern.compile("https://([^/\\s]+)/browse/([A-Za-z][A-Za-z0-9_]*-[1-9][0-9]*)\\b");
    /** The tool name a linked ticket's read from Jira shows under in the turn. */
    public static final String JIRA_READ = "Jira";
    private static final int LIMIT = 30;
    // ponytail: a search reads each source's newest rows and filters here; a query in the store once a repository outgrows these bounds.
    private static final int PULL_REQUESTS = 500;
    private static final int ISSUE_PAGE = 200;
    private static final int ISSUE_PAGES = 5;
    private static final int DESCRIPTION = 2000;

    private final WorkspaceStore workspaces;
    private final WorkspaceHostingService hosting;
    private final PullRequestStore pullRequests;
    private final PrDetailStore details;
    private final RepositoryIssueStore issues;
    private final JiraService jira;
    private final JiraConnections connections;
    private final WorkItemStore workItems;

    public ComposerItems(WorkspaceStore workspaces, WorkspaceHostingService hosting, PullRequestStore pullRequests, PrDetailStore details, RepositoryIssueStore issues,
            JiraService jira, JiraConnections connections, WorkItemStore workItems)
    {
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.hosting = requireNonNull(hosting, "hosting is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.details = requireNonNull(details, "details is null");
        this.issues = requireNonNull(issues, "issues is null");
        this.jira = requireNonNull(jira, "jira is null");
        this.connections = requireNonNull(connections, "connections is null");
        this.workItems = requireNonNull(workItems, "workItems is null");
    }

    public enum Kind
    {
        PR,
        ISSUE,
        JIRA,
        WORK
    }

    /**
     * Up to thirty items of one kind whose title or number contains the search, ignoring case; the item the search numbers exactly leads,
     * then the newest. With a workspace, only that repository's items, and the Jira tickets linked to it when any are.
     */
    public List<ComposerItem> search(Kind kind, String search, Optional<String> workspaceId)
    {
        requireNonNull(kind, "kind is null");
        requireNonNull(search, "search is null");
        checkArgument(search.length() <= 200, "search must be at most 200 characters");
        String query = search.strip().toLowerCase(Locale.ROOT);
        List<Workspace> scope = workspaceId.<List<Workspace>>map(id -> ImmutableList.of(workspace(id))).orElseGet(workspaces::findAll);
        List<ComposerItem> found = new ArrayList<>();
        switch (kind) {
            case PR -> scope.forEach(workspace -> hosting.cachedPullRequests(workspace.id(), 0, PULL_REQUESTS, "").pullRequests().stream()
                    .filter(pr -> matches(query, pr.title(), "#" + pr.number()))
                    .forEach(pr -> found.add(new ComposerItem(AgendaRefs.pull(pr.repo(), pr.number()), pr.title(), Optional.of("#" + pr.number()), pr.repo(), pr.updatedAt()))));
            case ISSUE -> scope.forEach(workspace -> issues(workspace, query, found));
            case JIRA -> {
                List<JiraIssue> tickets = jira.searchableCachedIssues();
                List<JiraIssue> linked = workspaceId.<List<JiraIssue>>map(id -> tickets.stream()
                        .filter(ticket -> ticket.workspace().filter(link -> link.id().equals(id)).isPresent()).collect(toImmutableList())).orElse(tickets);
                (linked.isEmpty() ? tickets : linked).stream()
                        .filter(ticket -> matches(query, ticket.title(), ticket.key()))
                        .forEach(ticket -> found.add(new ComposerItem(AgendaRefs.jira(ticket.cloudId(), ticket.id()), ticket.title(), Optional.of(ticket.key()),
                                project(ticket.key()), ticket.updatedAt())));
            }
            case WORK -> scope.forEach(workspace -> workItems.list(workspace.id()).stream()
                    .filter(item -> matches(query, item.title(), ""))
                    .forEach(item -> found.add(new ComposerItem(AgendaRefs.work(item.id()), item.title(), Optional.empty(), workspace.monitoredRepository().fullName(),
                            item.updatedAt()))));
        }
        String number = query.startsWith("#") ? query.substring(1) : query;
        return found.stream()
                .sorted(Comparator.comparing((ComposerItem item) -> !item.number().map(value -> value.replaceFirst("^#", "").equalsIgnoreCase(number)).orElse(false))
                        .thenComparing(ComposerItem::at, Comparator.reverseOrder()))
                .limit(LIMIT)
                .collect(toImmutableList());
    }

    private Workspace workspace(String id)
    {
        return workspaces.findById(id).orElseThrow(() -> new IllegalArgumentException("Unknown workspace " + id));
    }

    /** The message as it reads, each pick as its label. */
    public static String shown(String message)
    {
        return PICKED.matcher(message).replaceAll(match -> Matcher.quoteReplacement(match.group(1)));
    }

    /** The refs of the items a message picked, in order, each once. */
    public static List<String> picked(String message)
    {
        Set<String> refs = new LinkedHashSet<>();
        Matcher matcher = PICKED.matcher(message);
        while (matcher.find()) {
            refs.add(matcher.group(2));
        }
        return ImmutableList.copyOf(refs);
    }

    /**
     * The message with what Shifting has stored for each item it picked, and each Jira ticket it links by address: title, link and
     * description. The agent cannot read Jira tickets or work items itself, and the user's message keeps only their labels. A message that
     * names none, or only items no longer stored, is returned as it is. {@code reading} hears each linked ticket read from Jira now, by its
     * step's item id, as a {@link #JIRA_READ} step that starts and then ends.
     */
    public String describe(String message, BiConsumer<String, AgentEventPayload.ToolActivity> reading)
    {
        Set<String> refs = new LinkedHashSet<>(picked(message));
        refs.addAll(linkedTickets(message, reading));
        List<String> described = refs.stream().map(this::described).flatMap(Optional::stream).collect(toImmutableList());
        if (described.isEmpty()) {
            return message;
        }
        return message + "\n\nThe items the message names, as Shifting has them stored:\n\n" + String.join("\n\n", described);
    }

    /**
     * The refs of the Jira tickets a message links. Pasting a link already saves its ticket; one typed, or sent before that read finished,
     * is read now and the turn waits for it. A ticket on a site no connected account has stays a bare link, without a step.
     */
    private List<String> linkedTickets(String message, BiConsumer<String, AgentEventPayload.ToolActivity> reading)
    {
        List<TicketLink> links = TICKET_LINK.matcher(message).results()
                .map(link -> new TicketLink(link.group(1).toLowerCase(Locale.ROOT), link.group(2).toUpperCase(Locale.ROOT))).distinct().collect(toImmutableList());
        if (links.isEmpty()) {
            return ImmutableList.of();
        }
        // ponytail: scans every cached ticket, only for a message that links one; a key index in the cache if that ever shows in Send timing.
        List<JiraIssue> cached = jira.searchableCachedIssues();
        return links.stream()
                .flatMap(link -> cached.stream().filter(link::names).findFirst().or(() -> read(link, reading)).stream())
                .map(ticket -> AgendaRefs.jira(ticket.cloudId(), ticket.id()))
                .collect(toImmutableList());
    }

    /**
     * The ticket as the first connected account with its site reads it now; the read saves it like any other. Each Jira request has its own
     * timeout, which bounds the wait.
     */
    private Optional<JiraIssue> read(TicketLink link, BiConsumer<String, AgentEventPayload.ToolActivity> reading)
    {
        Optional<SiteAccount> account = connections.list().stream().filter(connection -> connection.state().equals("connected"))
                .flatMap(connection -> connection.sites().stream().filter(link::on).map(site -> new SiteAccount(connection.id(), site.id())))
                .findFirst();
        if (account.isEmpty()) {
            return Optional.empty();
        }
        String item = "jira:" + link.key();
        reading.accept(item, new AgentEventPayload.ToolActivity(JIRA_READ, ActivityState.STARTED, "", Optional.empty(), Optional.of("Searching Jira " + link.key())));
        long started = System.nanoTime();
        try {
            JiraIssue ticket = jira.refreshIssueByKey(account.orElseThrow().connectionId(), account.orElseThrow().siteId(), link.key());
            reading.accept(item, new AgentEventPayload.ToolActivity(JIRA_READ, ActivityState.COMPLETED, "", took(started),
                    Optional.of("Read Jira " + ticket.key() + " · " + ticket.title())));
            return Optional.of(ticket);
        }
        catch (RuntimeException failure) {
            reading.accept(item, new AgentEventPayload.ToolActivity(JIRA_READ, ActivityState.FAILED, Optional.ofNullable(failure.getMessage()).orElse(failure.toString()),
                    took(started), Optional.of("Couldn't read Jira " + link.key())));
            return Optional.empty();
        }
    }

    private static Optional<Long> took(long started)
    {
        return Optional.of(Duration.ofNanos(System.nanoTime() - started).toMillis());
    }

    private record SiteAccount(String connectionId, String siteId) {}

    private record TicketLink(String host, String key)
    {
        boolean names(JiraIssue ticket)
        {
            return ticket.key().equalsIgnoreCase(key) && ticket.url().toLowerCase(Locale.ROOT).startsWith("https://" + host + "/");
        }

        boolean on(JiraDtos.Site site)
        {
            return (site.url().toLowerCase(Locale.ROOT) + "/").startsWith("https://" + host + "/");
        }
    }

    private Optional<String> described(String ref)
    {
        return switch (AgendaRefs.kind(ref)) {
            case PR -> AgendaRefs.numbered(ref).flatMap(number -> pullRequests.findIdByRepoAndNumber(number.repo(), number.number())).flatMap(pullRequests::findById)
                    .map(pr -> item(ref, pr.repo() + "#" + pr.number() + " " + pr.title(), Optional.ofNullable(pr.htmlUrl()), body(pr)));
            case ISSUE -> AgendaRefs.numbered(ref).flatMap(number -> AgendaRefs.issueWorkspace(number, workspaces)
                    .flatMap(workspace -> issues.find(workspaces, workspace, number.number()).map(issue -> item(ref,
                            workspace.monitoredRepository().fullName() + "#" + issue.number() + " " + issue.title(), Optional.ofNullable(issue.htmlUrl()),
                            Optional.ofNullable(issue.body())))));
            case JIRA -> Optional.of(Splitter.on(':').limit(2).splitToList(AgendaRefs.id(ref))).filter(parts -> parts.size() == 2)
                    .flatMap(parts -> jira.cachedIssue(parts.get(0), parts.get(1)))
                    .map(ticket -> item(ref, ticket.key() + " " + ticket.title(), Optional.ofNullable(ticket.url()), Optional.ofNullable(ticket.body())));
            case WORK -> workItems.find(AgendaRefs.id(ref)).map(work -> item(ref, work.title(), Optional.empty(), Optional.of(work.acceptanceCriteria())));
            default -> Optional.empty();
        };
    }

    private Optional<String> body(PullRequest pr)
    {
        return details.find(pr.id()).map(detail -> detail.raw().body());
    }

    private static String item(String ref, String title, Optional<String> link, Optional<String> description)
    {
        StringBuilder text = new StringBuilder(ref).append(": ").append(title);
        link.filter(value -> !value.isBlank()).ifPresent(value -> text.append("\nLink: ").append(value));
        description.map(String::strip).filter(value -> !value.isEmpty()).ifPresent(value -> text.append("\nDescription:\n").append(ellipsize(value, DESCRIPTION)));
        return text.toString();
    }

    /** The repository's stored open issues that match; the store keeps no closed ones. */
    private void issues(Workspace workspace, String query, List<ComposerItem> found)
    {
        String repo = workspace.monitoredRepository().fullName();
        for (int page = 0; page < ISSUE_PAGES; page++) {
            RepositoryIssuePage read = issues.findPage(workspaces, workspace, page, ISSUE_PAGE);
            for (RepositoryIssue issue : read.issues()) {
                if (matches(query, issue.title(), "#" + issue.number())) {
                    found.add(new ComposerItem(AgendaRefs.issue(workspace, issue.number()), issue.title(), Optional.of("#" + issue.number()), repo, issue.updatedAt()));
                }
            }
            if (!read.hasMore()) {
                return;
            }
        }
    }

    /** Whether the title or the number contains the query, ignoring case; "#12" and "12" both find #123. */
    private static boolean matches(String query, String title, String number)
    {
        String digits = query.startsWith("#") ? query.substring(1) : query;
        return query.isEmpty() || title.toLowerCase(Locale.ROOT).contains(query) || (!digits.isEmpty() && number.toLowerCase(Locale.ROOT).contains(digits));
    }

    private static String project(String key)
    {
        int dash = key.indexOf('-');
        return dash < 0 ? key : key.substring(0, dash);
    }
}
