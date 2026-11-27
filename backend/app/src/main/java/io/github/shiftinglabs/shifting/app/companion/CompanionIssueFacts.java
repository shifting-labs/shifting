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
import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.app.service.epic.EpicSources;
import io.github.shiftinglabs.shifting.core.domain.GoalItemKind;
import io.github.shiftinglabs.shifting.core.domain.HostedIssueSource;
import io.github.shiftinglabs.shifting.core.domain.JiraIssueSource;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssue;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.WorkItemLink;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingProvider;
import io.github.shiftinglabs.shifting.core.store.RepositoryIssueStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.text;
import static java.util.Objects.requireNonNull;

/** Where a work item came from, as its row names it: from the stored issue or the cached Jira ticket only, never from a host. */
@Service
public class CompanionIssueFacts
{
    private static final Pattern NUMBER = Pattern.compile("#(\\d{1,9})$");

    private final WorkspaceStore workspaces;
    private final RepositoryIssueStore issues;
    private final JiraService jira;

    public CompanionIssueFacts(WorkspaceStore workspaces, RepositoryIssueStore issues, JiraService jira)
    {
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.issues = requireNonNull(issues, "issues is null");
        this.jira = requireNonNull(jira, "jira is null");
    }

    /**
     * A work item's source facts.
     *
     * @param source github, gitlab, jira or local
     * @param ref the issue's #number or the ticket's key
     */
    public record Facts(String source, Optional<String> ref, Optional<String> author, List<String> labels, Optional<Integer> comments)
    {
        public Facts
        {
            labels = ImmutableList.copyOf(labels);
        }
    }

    public Facts of(Workspace workspace, WorkItem item)
    {
        Optional<WorkItemLink> link = item.links().stream()
                .filter(value -> value.reference().kind() == GoalItemKind.ISSUE || value.reference().kind() == GoalItemKind.JIRA).findFirst();
        if (link.isEmpty()) {
            return new Facts("local", Optional.empty(), Optional.empty(), ImmutableList.of(), Optional.empty());
        }
        WorkItemLink source = link.orElseThrow();
        if (source.reference().kind() == GoalItemKind.ISSUE) {
            Optional<Integer> number = source.issueSource().map(HostedIssueSource::number).or(() -> number(source.reference().key()));
            Optional<RepositoryIssue> stored = number.flatMap(value -> issues.find(workspaces, workspace, value));
            return new Facts(workspace.provider() == HostingProvider.GITLAB ? "gitlab" : "github", number.map(value -> "#" + value),
                    stored.map(RepositoryIssue::author).filter(author -> !author.isBlank()).map(author -> text(author, 256)), labels(stored.map(RepositoryIssue::labels)),
                    stored.map(RepositoryIssue::commentCount));
        }
        var cached = EpicSources.ticket(source.identity()).flatMap(ticket -> jira.cachedIssue(ticket.cloudId(), ticket.issueId()));
        Optional<String> key = source.jiraSource().map(JiraIssueSource::key).or(() -> cached.map(ticket -> ticket.key()));
        return new Facts("jira", key.map(value -> text(value, 256)), Optional.empty(), labels(cached.map(ticket -> ticket.labels())), Optional.empty());
    }

    private static List<String> labels(Optional<List<String>> labels)
    {
        return labels.orElse(ImmutableList.of()).stream().filter(label -> !label.isBlank()).limit(16).map(label -> text(label, 256)).collect(toImmutableList());
    }

    private static Optional<Integer> number(String key)
    {
        Matcher matcher = NUMBER.matcher(key);
        return matcher.find() ? Optional.of(Integer.parseInt(matcher.group(1))) : Optional.empty();
    }
}
