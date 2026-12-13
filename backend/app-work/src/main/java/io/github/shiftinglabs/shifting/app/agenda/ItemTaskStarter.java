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
package io.github.shiftinglabs.shifting.app.agenda;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentAutomation;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderStatus;
import io.github.shiftinglabs.shifting.app.agenda.AgendaRefs.Kind;
import io.github.shiftinglabs.shifting.app.agent.InteractiveAgentTaskStarter;
import io.github.shiftinglabs.shifting.app.agent.InteractiveTaskStart;
import io.github.shiftinglabs.shifting.app.agent.IssueSourceInput;
import io.github.shiftinglabs.shifting.app.agent.JiraSourceInput;
import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.app.service.epic.EpicSources;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelSetting;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelType;
import io.github.shiftinglabs.shifting.app.service.settings.AppSettingsService;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemService;
import io.github.shiftinglabs.shifting.core.domain.GoalItemKind;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssue;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.WorkItemLink;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.RepositoryIssueStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import io.github.shiftinglabs.shifting.integration.jira.JiraIssue;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/**
 * Starts a task for a work item, an issue or a Jira ticket the way the item's own Start button does: with the item's own first message,
 * the repository's development model unless another agent is named, and the user's saved automation. An issue or a ticket that already
 * has a task keeps it, and the start returns that task.
 */
@Component
public class ItemTaskStarter
{
    /** The kinds of ref a task starts from. */
    public static final Set<Kind> SOURCES = ImmutableSet.of(Kind.WORK, Kind.ISSUE, Kind.JIRA);
    // Twins of the composer's own first messages, in WorkItemsScreen.tsx and AgentTasksView.tsx; change them together.
    private static final String WORK_ITEM_START = "Develop this work item: %s\n\nCall read_issue_context before starting to read this item's full context, "
            + "linked work items, and its parent Epic, if any. Deliver only this work item.";
    private static final String ISSUE_START = "Implement %s";
    private static final String JIRA_START = "Implement %s: %s";

    private final InteractiveAgentTaskStarter starter;
    private final ModelSettingsService models;
    private final AppSettingsService settings;
    private final WorkspaceStore workspaces;
    private final WorkItemStore workItems;
    private final RepositoryIssueStore issues;
    private final JiraService jira;
    private final WorkItemService work;

    public ItemTaskStarter(
            InteractiveAgentTaskStarter starter,
            ModelSettingsService models,
            AppSettingsService settings,
            WorkspaceStore workspaces,
            WorkItemStore workItems,
            RepositoryIssueStore issues,
            JiraService jira,
            WorkItemService work)
    {
        this.starter = requireNonNull(starter, "starter is null");
        this.models = requireNonNull(models, "models is null");
        this.settings = requireNonNull(settings, "settings is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.workItems = requireNonNull(workItems, "workItems is null");
        this.issues = requireNonNull(issues, "issues is null");
        this.jira = requireNonNull(jira, "jira is null");
        this.work = requireNonNull(work, "work is null");
    }

    /** Where a new task starts, with what first message and from which source. */
    public record Start(String workspaceId, String message, Optional<IssueSourceInput> issue, Optional<JiraSourceInput> jira, Optional<String> workItemId)
    {
        public Start
        {
            requireNonNull(workspaceId, "workspaceId is null");
            requireNonNull(message, "message is null");
            requireNonNull(issue, "issue is null");
            requireNonNull(jira, "jira is null");
            requireNonNull(workItemId, "workItemId is null");
        }

        /** The same start, source and links with {@code text} as its first message. */
        public Start saying(String text)
        {
            return new Start(workspaceId, text, issue, jira, workItemId);
        }

        /** The same start with {@code text} after its first message. */
        public Start followedBy(String text)
        {
            return new Start(workspaceId, message + text, issue, jira, workItemId);
        }
    }

    /**
     * What a start began.
     *
     * @param task the task, or the one the item already had
     * @param fresh whether the start made the task rather than finding the item's own
     * @param agent the agent's name with the model it runs
     * @param automation what the task does on its own once a turn ends
     */
    public record Started(AgentTask task, boolean fresh, String agent, DevelopmentAutomation automation) {}

    /** The item's own first message, as its Start button sends it. */
    public Start item(String ref)
    {
        return item(ref, Optional.empty());
    }

    /** {@link #item(String)}, with a Jira ticket that has no repository yet assigned to {@code workspaceId} first. */
    public Start item(String ref, Optional<String> workspaceId)
    {
        return switch (AgendaRefs.kind(ref)) {
            case WORK -> {
                WorkItem item = workItems.find(AgendaRefs.id(ref)).orElseThrow(() -> new IllegalArgumentException("That work item is gone"));
                yield new Start(item.workspaceId(), WORK_ITEM_START.formatted(item.title()), Optional.empty(), Optional.empty(), Optional.of(item.id()));
            }
            case ISSUE -> {
                AgendaRefs.Numbered numbered = AgendaRefs.numbered(ref).orElseThrow(() -> new IllegalArgumentException("That issue ref is not valid"));
                Workspace workspace = AgendaRefs.issueWorkspace(numbered, workspaces).orElseThrow(() -> new IllegalArgumentException("That issue's repository is not watched"));
                RepositoryIssue issue = issues.find(workspaces, workspace, numbered.number())
                        .orElseThrow(() -> new IllegalArgumentException("That issue is not loaded; refresh its repository's issues on the Mac"));
                yield new Start(workspace.id(), ISSUE_START.formatted(issue.title()), Optional.of(new IssueSourceInput(issue.id(), issue.number(), issue.updatedAt(),
                        Optional.empty())), Optional.empty(), Optional.empty());
            }
            case JIRA -> {
                String[] parts = AgendaRefs.id(ref).split(":", 2);
                checkArgument(parts.length == 2, "That Jira ref is not valid");
                JiraIssue ticket = jira.cachedIssue(parts[0], parts[1]).orElseThrow(() -> new IllegalArgumentException("That ticket is not cached; open it on the Mac first"));
                Optional<String> assigned = ticket.workspace().map(link -> link.id());
                if (assigned.isEmpty() && workspaceId.isPresent()) {
                    jira.assignWorkspace(ticket.connectionId(), ticket.cloudId(), ticket.id(), workspaceId.orElseThrow());
                    assigned = workspaceId;
                }
                String workspace = assigned.orElseThrow(() -> new IllegalArgumentException("Assign that ticket to a repository on the Mac first"));
                checkArgument(workspaceId.map(workspace::equals).orElse(true), "That ticket belongs to another repository");
                yield new Start(workspace, JIRA_START.formatted(ticket.key(), ticket.title()), Optional.empty(), Optional.of(new JiraSourceInput(ticket.connectionId(),
                        ticket.cloudId(), ticket.id(), ticket.key(), ticket.title(), ticket.body(), ticket.updatedAt(), Optional.empty())), Optional.empty());
            }
            default -> throw new IllegalArgumentException("A task starts from a work, issue or jira ref");
        };
    }

    /** A task with no item behind it: the user's own words, in a watched repository's workspace. */
    public Start freeText(String workspaceId, String words)
    {
        workspaces.findById(workspaceId).orElseThrow(() -> new IllegalArgumentException("That repository is not watched any more"));
        return new Start(workspaceId, words, Optional.empty(), Optional.empty(), Optional.empty());
    }

    /** Resolves the work's owned source in its exact workspace; never converts source-backed work into an unlinked prompt. */
    public Start workItem(String workspaceId, String id)
    {
        WorkItem item = workItems.find(id).orElseThrow(() -> new IllegalArgumentException("That work item is gone"));
        checkArgument(item.workspaceId().equals(workspaceId), "Work item belongs to another workspace");
        Workspace workspace = workspaces.findById(workspaceId).orElseThrow(() -> new IllegalArgumentException("That workspace is gone"));
        var sources = item.links().stream().filter(link -> link.reference().kind() == GoalItemKind.ISSUE || link.reference().kind() == GoalItemKind.JIRA).toList();
        checkArgument(sources.size() <= 1, "Choose the work item's source on the Mac");
        if (sources.isEmpty()) {
            return new Start(workspaceId, WORK_ITEM_START.formatted(item.title()), Optional.empty(), Optional.empty(), Optional.of(id));
        }
        WorkItemLink source = sources.getFirst();
        if (source.reference().kind() == GoalItemKind.ISSUE) {
            int separator = source.reference().key().lastIndexOf('#');
            checkArgument(separator > 0 && source.reference().key().substring(0, separator).equalsIgnoreCase(workspace.monitoredRepository().fullName()),
                    "The source issue belongs to another repository");
            int number = Integer.parseInt(source.reference().key().substring(separator + 1));
            RepositoryIssue issue = issues.find(workspaces, workspace, number).orElseThrow(() -> new IllegalArgumentException("Refresh this source issue on the Mac"));
            checkArgument(source.identity().equals(WorkItemLink.issueIdentity(workspace.issueHost(), issue.id())), "Source issue identity changed");
            return new Start(workspaceId, ISSUE_START.formatted(issue.title()), Optional.of(new IssueSourceInput(issue.id(), issue.number(), issue.updatedAt(),
                    Optional.empty())), Optional.empty(), Optional.empty());
        }
        EpicSources.Ticket identity = EpicSources.ticket(source.identity()).orElseThrow();
        JiraIssue ticket = jira.cachedIssue(identity.cloudId(), identity.issueId()).orElseThrow(() -> new IllegalArgumentException("Refresh this source ticket on the Mac"));
        checkArgument(ticket.workspace().filter(value -> value.id().equals(workspaceId)).isPresent(), "Source ticket belongs to another workspace");
        return new Start(workspaceId, JIRA_START.formatted(ticket.key(), ticket.title()), Optional.empty(), Optional.of(new JiraSourceInput(ticket.connectionId(),
                ticket.cloudId(), ticket.id(), ticket.key(), ticket.title(), ticket.body(), ticket.updatedAt(), Optional.empty())), Optional.empty());
    }

    /**
     * Guards the work's revision inside the existing atomic task/source write, after all slow preparation has finished.
     * A {@code prompt} replaces only the first message; the task keeps the item's source and links.
     */
    public Optional<Started> startWorkItem(Start canonical, Optional<String> prompt, String workItemId, long expectedRevision, TaskId taskId, String key,
            Consumer<Runnable> authorizeAdmission, Runnable beforeEffect)
    {
        work.requireNewAttempt(canonical.workspaceId(), workItemId, expectedRevision);
        checkArgument(workItem(canonical.workspaceId(), workItemId).equals(canonical), "Work source changed; refresh before starting");
        Start start = prompt.map(canonical::saying).orElse(canonical);
        Runnable checkEffect = () -> {
            work.requireNewAttempt(start.workspaceId(), workItemId, expectedRevision);
            beforeEffect.run();
        };
        return start(start, Optional.empty(), taskId, key, settings.developmentAutomation(), request -> {
            AgentTask task = starter.start(request, persist -> authorizeAdmission.accept(() -> work.admitAttempt(start.workspaceId(), workItemId,
                    expectedRevision, persist)), () -> authorizeAdmission.accept(() -> {}), checkEffect);
            checkArgument(task.id().equals(taskId), "Open the source's existing task on the Mac");
            return task;
        });
    }

    /**
     * Starts it as {@code taskId}, with {@code key} for its first turn, so a start repeated after an unknown outcome finds what it began.
     * Empty when the agent is not ready.
     */
    public Optional<Started> start(Start start, Optional<String> agent, TaskId taskId, String key)
    {
        return start(start, agent, taskId, key, settings.developmentAutomation());
    }

    /** Rechecks authority after slow preparation and before task persistence and initial-turn admission. */
    public Optional<Started> start(Start start, Optional<String> agent, TaskId taskId, String key, Consumer<Runnable> authorizeAdmission,
            Runnable authorizeTurn, Runnable beforeEffect)
    {
        checkArgument(start.issue().isEmpty() && start.jira().isEmpty() && start.workItemId().isEmpty(), "Use source-aware admission for a work item");
        return start(start, agent, taskId, key, settings.developmentAutomation(),
                request -> starter.start(request, authorizeAdmission, authorizeTurn, beforeEffect));
    }

    /** Starts it with this automation rather than the user's saved one, such as a rule's work, which only commits locally. */
    public Optional<Started> start(Start start, Optional<String> agent, TaskId taskId, String key, DevelopmentAutomation automation)
    {
        return start(start, agent, taskId, key, automation, starter::start);
    }

    private Optional<Started> start(Start start, Optional<String> agent, TaskId taskId, String key, DevelopmentAutomation automation,
            Function<InteractiveTaskStart, AgentTask> create)
    {
        AgentModelSetting development = models.agentModel(AgentModelType.DEVELOPMENT, Optional.of(start.workspaceId()));
        String lane = agent.orElse(development.configId());
        Optional<ModelSettingsService.Provider> provider = models.get().providers().stream().filter(candidate -> candidate.id().equals(lane)).findFirst();
        if (provider.filter(ready -> ready.readiness() == AgentProviderStatus.Readiness.READY).isEmpty()) {
            return Optional.empty();
        }
        boolean usual = lane.equals(development.configId());
        Optional<String> model = Optional.ofNullable(usual ? development.model() : provider.orElseThrow().selectedModel()).filter(value -> !value.isBlank());
        Optional<String> effort = model.isEmpty() ? Optional.empty()
                : (usual ? development.effort() : Optional.ofNullable(provider.orElseThrow().selectedEffort())).filter(value -> !value.isBlank());
        AgentTask task = create.apply(new InteractiveTaskStart(taskId, start.workspaceId(), start.message(), new AgentLaneId(lane),
                new AgentTaskDefaults(model, effort, AgentPermissionPolicy.AUTO, Optional.empty(), Optional.of(automation)),
                key, Optional.of(automation), start.issue(), start.jira(), start.workItemId(), ImmutableList.of(), ImmutableList.of()));
        String name = provider.orElseThrow().label() + " " + (usual ? development.modelLabel() : model.orElse(""));
        return Optional.of(new Started(task, task.id().equals(taskId), name.strip(), automation));
    }
}
