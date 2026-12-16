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
package io.github.shiftinglabs.shifting.app.workitem;

import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceIssueService;
import io.github.shiftinglabs.shifting.core.domain.CloseRule;
import io.github.shiftinglabs.shifting.core.domain.GoalItemKind;
import io.github.shiftinglabs.shifting.core.domain.HostedIssueSource;
import io.github.shiftinglabs.shifting.core.domain.JiraIssueSource;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.WorkItemLink;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import io.github.shiftinglabs.shifting.integration.jira.JiraIssue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Objects.requireNonNull;

/**
 * Closes a work item's issue or ticket as its close rule says: on the user's click, or by itself when the user chose that for the item.
 * Nothing is written for work that has no rule.
 */
@Service
public class WorkItemCloser
{
    private static final Logger log = LoggerFactory.getLogger(WorkItemCloser.class);
    private static final String COMMENTED = "close-commented:";

    private final WorkItemService work;
    private final WorkspaceStore workspaces;
    private final JiraService jira;
    private final WorkspaceIssueService issues;

    public WorkItemCloser(WorkItemService work, WorkspaceStore workspaces, JiraService jira, WorkspaceIssueService issues)
    {
        this.work = requireNonNull(work, "work is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.jira = requireNonNull(jira, "jira is null");
        this.issues = requireNonNull(issues, "issues is null");
    }

    /** Work of every workspace whose issue or ticket waits on the user: ready while the rule asks first, or a close that failed. */
    public List<WorkItemView> waiting()
    {
        return workspaces.findAll().stream().map(Workspace::id).flatMap(workspaceId -> work.list(workspaceId).stream())
                .filter(item -> item.closing().filter(closing -> !closing.dismissed() && (closing.stage() == WorkItemClosing.Stage.FAILED
                        || closing.stage() == WorkItemClosing.Stage.READY && closing.rule().mode() == CloseRule.Mode.ASK)).isPresent())
                .collect(toImmutableList());
    }

    /** Closes what is ready under a rule the user set to close by itself; a failure waits for the user instead of trying again. */
    public void closeReady()
    {
        for (Workspace workspace : workspaces.findAll()) {
            for (WorkItemView item : work.list(workspace.id())) {
                closeIfReady(item);
            }
        }
    }

    public void closeIfReady(String workspaceId, String id)
    {
        closeIfReady(work.view(work.requireItem(workspaceId, id)));
    }

    private void closeIfReady(WorkItemView item)
    {
        if (item.closing().filter(closing -> closing.stage() == WorkItemClosing.Stage.READY && closing.rule().mode() == CloseRule.Mode.AUTO).isEmpty()) {
            return;
        }
        try {
            close(item.workspaceId(), item.id());
        }
        catch (RuntimeException failure) {
            log.warn("Work {} could not close its source: {}", item.id(), failure.toString());
        }
    }

    /** Closes the work's issue or ticket now, as the user's click asks; a failure is recorded on the work and thrown. */
    public WorkItemView close(String workspaceId, String id)
    {
        WorkItem item = work.requireItem(workspaceId, id);
        WorkItemView view = work.view(item);
        WorkItemClosing closing = view.closing().orElseThrow(() -> new IllegalArgumentException("This work has no close rule"));
        if (closing.stage() == WorkItemClosing.Stage.CLOSED) {
            return view;
        }
        checkArgument(closing.stage() != WorkItemClosing.Stage.WAITING, closing.detail());
        WorkItemLink source = WorkItemService.source(item).orElseThrow();
        Optional<String> comment = closing.rule().comment() ? Optional.of(comment(view)) : Optional.empty();
        try {
            String done = switch (source.reference().kind()) {
                case JIRA -> {
                    JiraIssueSource ticket = source.jiraSource().orElseThrow();
                    JiraIssue moved = jira.closeWork(ticket, closing.rule().status(), comment, closeOperation(source.identity(), comment));
                    yield "Moved " + ticket.key() + " to " + moved.status().name();
                }
                case ISSUE -> {
                    HostedIssueSource issue = source.issueSource().orElseThrow();
                    boolean commented = item.history().stream().anyMatch(event -> event.operationId().equals(COMMENTED + source.identity()));
                    if (comment.isPresent() && !commented) {
                        issues.comment(workspaceId, issue.number(), comment.orElseThrow());
                        work.receipt(workspaceId, id, COMMENTED + source.identity(), "Commented on #" + issue.number() + " with the linked pull requests");
                    }
                    issues.close(workspaceId, issue.number());
                    yield "Closed #" + issue.number();
                }
                case PULL_REQUEST, TASK -> throw new IllegalStateException("A work item's source is an issue or a ticket");
            };
            work.receipt(workspaceId, id, WorkItemService.CLOSED + source.identity(), done);
        }
        catch (RuntimeException failure) {
            String reason = failure.getMessage() == null ? "the service did not say why" : failure.getMessage();
            work.receipt(workspaceId, id, WorkItemService.CLOSE_FAILED + UUID.randomUUID(), "Could not close " + closing.source() + ": " + reason);
            throw failure;
        }
        return work.view(work.requireItem(workspaceId, id));
    }

    /** Not now: no card asks again until the rule is set again; the work's own page still offers to close it. */
    public WorkItemView dismiss(String workspaceId, String id)
    {
        WorkItemClosing closing = work.view(work.requireItem(workspaceId, id)).closing().orElseThrow(() -> new IllegalArgumentException("This work has no close rule"));
        work.receipt(workspaceId, id, WorkItemService.CLOSE_DISMISSED + UUID.randomUUID(), "Not now: " + closing.source() + " stays open");
        return work.view(work.requireItem(workspaceId, id));
    }

    /**
     * The Jira write's idempotency key. A retry with the same comment reuses it, so the comment is never posted twice; once a new link
     * changes the comment, Jira would refuse the old key for the new words, so the new comment gets its own.
     */
    static String closeOperation(String identity, Optional<String> comment)
    {
        return UUID.nameUUIDFromBytes(("close\n" + identity + "\n" + comment.orElse("")).getBytes(UTF_8)).toString();
    }

    private static String comment(WorkItemView item)
    {
        StringBuilder text = new StringBuilder(item.state() == WorkItem.State.DONE ? "The work is done:" : "The pull requests closed without merging:");
        for (GoalItemView link : item.links()) {
            if (link.kind() == GoalItemKind.PULL_REQUEST) {
                text.append("\n- ").append(link.key()).append(' ').append(link.status().toLowerCase(Locale.ROOT)).append(link.url().map(url -> ": " + url).orElse(""));
            }
        }
        return text.toString();
    }
}
