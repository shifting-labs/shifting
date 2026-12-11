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
package io.github.shiftinglabs.shifting.app.companion;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.DraftMessage;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.DraftView;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.JiraSite;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.JiraSites;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.JiraType;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.JiraTypes;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.WorkDraft;
import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.app.workitem.UnifiedWorkItem;
import io.github.shiftinglabs.shifting.app.workitem.WorkDrafts;
import io.github.shiftinglabs.shifting.app.workitem.WorkDrafts.Destination;
import io.github.shiftinglabs.shifting.app.workitem.WorkDrafts.Draft;
import io.github.shiftinglabs.shifting.app.workitem.WorkDrafts.Message;
import io.github.shiftinglabs.shifting.app.workitem.WorkDrafts.Reply;
import io.github.shiftinglabs.shifting.app.workitem.WorkDrafts.Role;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemPublicationService;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemService;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemView;
import io.github.shiftinglabs.shifting.core.domain.CloseRule;
import io.github.shiftinglabs.shifting.core.domain.GoalItemKind;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.integration.jira.JiraConnections;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.function.UnaryOperator;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.text;
import static io.github.shiftinglabs.shifting.app.config.AsyncConfig.IO_EXECUTOR;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Objects.requireNonNull;

/**
 * New work a phone drafts with this Mac's model and then creates, as the desktop's New work does. The conversation stays here in memory
 * while the model answers and the phone reads it; a restart forgets it, and the phone drafts again.
 */
@Service
public class CompanionWorkDrafts
{
    private static final int KEPT = 20;
    private static final Duration KEPT_FOR = Duration.ofHours(3);

    private final WorkDrafts drafts;
    private final WorkItemService work;
    private final WorkItemPublicationService publications;
    private final WorkItemStore items;
    private final JiraConnections connections;
    private final JiraService jira;
    private final ExecutorService runner;
    private final Clock clock;
    // ponytail: one lock and an in-memory map; drafts are a phone's short-lived conversations, never stored.
    private final Map<String, Conversation> conversations = new LinkedHashMap<>();

    public CompanionWorkDrafts(WorkDrafts drafts, WorkItemService work, WorkItemPublicationService publications, WorkItemStore items, JiraConnections connections,
            JiraService jira, @Qualifier(IO_EXECUTOR) ExecutorService runner, Clock clock)
    {
        this.connections = requireNonNull(connections, "connections is null");
        this.jira = requireNonNull(jira, "jira is null");
        this.drafts = requireNonNull(drafts, "drafts is null");
        this.work = requireNonNull(work, "work is null");
        this.publications = requireNonNull(publications, "publications is null");
        this.items = requireNonNull(items, "items is null");
        this.runner = requireNonNull(runner, "runner is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** Adds the person's words to the conversation and has the model answer in the background; the phone reads the answer. */
    public synchronized void ask(String id, Destination destination, String words)
    {
        forgetOld();
        Conversation current = Optional.ofNullable(conversations.get(id))
                .orElse(new Conversation(destination, ImmutableList.of(), State.READY, Optional.empty(), Optional.empty(), Optional.empty(), clock.instant()));
        checkArgument(current.state() != State.DRAFTING, "The draft is still being written");
        checkArgument(current.created().isEmpty(), "This work was already created");
        List<Message> messages = ImmutableList.<Message>builder().addAll(current.messages()).add(new Message(Role.USER, words, Optional.empty())).build();
        conversations.remove(id);
        conversations.put(id, new Conversation(destination, messages, State.DRAFTING, current.draft(), Optional.empty(), Optional.empty(), clock.instant()));
        while (conversations.size() > KEPT) {
            conversations.remove(conversations.keySet().iterator().next());
        }
        runner.execute(() -> answer(id, destination, messages));
    }

    private void answer(String id, Destination destination, List<Message> messages)
    {
        try {
            Reply reply = drafts.answerWork(Optional.empty(), destination, messages);
            List<Message> answered = ImmutableList.<Message>builder().addAll(messages).add(new Message(Role.AGENT, reply.message(), reply.draft())).build();
            settle(id, current -> new Conversation(current.destination(), answered, State.READY, reply.draft().or(current::draft), Optional.empty(), Optional.empty(),
                    clock.instant()));
        }
        catch (RuntimeException failure) {
            String said = failure.getMessage() == null ? "The model couldn't draft it" : failure.getMessage();
            settle(id, current -> new Conversation(current.destination(), current.messages(), State.FAILED, current.draft(), Optional.of(said), Optional.empty(),
                    clock.instant()));
        }
    }

    private synchronized void settle(String id, UnaryOperator<Conversation> change)
    {
        Conversation current = conversations.get(id);
        if (current != null) {
            conversations.put(id, change.apply(current));
        }
    }

    public synchronized WorkDraft read(String id)
    {
        forgetOld();
        Conversation current = Optional.ofNullable(conversations.get(id))
                .orElseThrow(() -> new CompanionReadUnavailable(HttpStatus.NOT_FOUND, "This draft is gone from the Mac; draft it again"));
        List<DraftMessage> messages = current.messages().stream().skip(Math.max(0, current.messages().size() - 12))
                .map(message -> new DraftMessage(message.role() == Role.USER ? "user" : "agent", text(message.text(), 4000))).collect(ImmutableList.toImmutableList());
        Optional<DraftView> draft = current.draft().map(value -> new DraftView(text(value.title(), 2000), text(value.description(), 8000),
                value.destination().orElse(current.destination()).name(), value.repositories().stream().limit(10).toList()));
        return new WorkDraft(1, clock.millis(), id, current.state().name().toLowerCase(Locale.ROOT), messages, draft, current.error(),
                current.created().map(Created::workspaceId), current.created().map(Created::workItemId));
    }

    /**
     * Creates the drafted work in {@code workspaceId}, then for an issue or ticket publishes it there and asks before closing it, as the
     * desktop does. The item's ID comes from the conversation, so a second tap or a retried request finds what the first made.
     */
    public WorkItemView create(String id, String workspaceId, Optional<WorkItemPublicationService.Publication> jira)
    {
        Conversation current;
        synchronized (this) {
            current = Optional.ofNullable(conversations.get(id)).orElseThrow(() -> new IllegalArgumentException("This draft is gone from the Mac; draft it again"));
        }
        Draft draft = current.draft().orElseThrow(() -> new IllegalArgumentException("Nothing is drafted yet"));
        checkArgument(current.state() != State.DRAFTING, "The draft is still being written");
        Destination destination = draft.destination().orElse(current.destination());
        checkArgument(destination != Destination.JIRA || jira.isPresent(), "Choose a Jira site, project and work type");
        String itemId = UUID.nameUUIDFromBytes(("phone-work\n" + id).getBytes(UTF_8)).toString();
        WorkItemView view = items.find(itemId).map(work::view)
                .orElseGet(() -> work.create(workspaceId, itemId, draft.title(), WorkItem.Kind.DEVELOP, draft.description(), WorkItem.CompletionRule.MERGED_DELIVERY));
        boolean published = view.links().stream().anyMatch(link -> link.kind() == GoalItemKind.ISSUE || link.kind() == GoalItemKind.JIRA);
        if (destination != Destination.LOCAL && !published) {
            WorkItemPublicationService.Publication target = destination == Destination.JIRA
                    ? new WorkItemPublicationService.Publication(UnifiedWorkItem.Source.JIRA, view.revision(), jira.orElseThrow().connectionId(), jira.orElseThrow().cloudId(),
                            jira.orElseThrow().project(), jira.orElseThrow().issueTypeId())
                    : new WorkItemPublicationService.Publication(UnifiedWorkItem.Source.ISSUE, view.revision(), Optional.empty(), Optional.empty(), Optional.empty(),
                            Optional.empty());
            view = publications.publish(workspaceId, itemId, target);
            view = work.setCloseRule(workspaceId, itemId, view.revision(), Optional.of(new CloseRule(CloseRule.Mode.ASK, Optional.empty(), true)));
        }
        Created created = new Created(workspaceId, itemId);
        settle(id, value -> new Conversation(value.destination(), value.messages(), State.CREATED, value.draft(), Optional.empty(), Optional.of(created), clock.instant()));
        return view;
    }

    /** The Jira sites this Mac is signed in to, each account's own. */
    public JiraSites sites()
    {
        List<JiraSite> sites = connections.list().stream().filter(connection -> connection.state().equals("connected"))
                .flatMap(connection -> connection.sites().stream().map(site -> new JiraSite(connection.id(), site.id(), text(site.name(), 256))))
                .limit(30).collect(ImmutableList.toImmutableList());
        return new JiraSites(1, clock.millis(), sites);
    }

    /** The work types a project takes, as Jira says now; the desktop's New work asks the same. */
    public JiraTypes types(String connectionId, String cloudId, String project)
    {
        checkArgument(CompanionReadBounds.identity(connectionId) && CompanionReadBounds.identity(cloudId) && project.matches("[A-Z][A-Z0-9_]{0,31}"),
                "Choose a Jira site and project");
        List<JiraType> types = jira.publicationTypes(connectionId, cloudId, project).stream().limit(30)
                .map(type -> new JiraType(type.id(), text(type.name(), 256))).collect(ImmutableList.toImmutableList());
        return new JiraTypes(1, clock.millis(), connectionId, cloudId, project, types);
    }

    private void forgetOld()
    {
        Instant oldest = clock.instant().minus(KEPT_FOR);
        conversations.values().removeIf(conversation -> conversation.updatedAt().isBefore(oldest));
    }

    private enum State { DRAFTING, READY, FAILED, CREATED }

    private record Created(String workspaceId, String workItemId) {}

    private record Conversation(Destination destination, List<Message> messages, State state, Optional<Draft> draft, Optional<String> error,
            Optional<Created> created, Instant updatedAt) {}
}
