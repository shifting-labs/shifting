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

import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.Navigation;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.NavigationTarget;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.AssistantMessage;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.AssistantItem;
import io.github.shiftinglabs.shifting.core.domain.AssistantReceipt;
import io.github.shiftinglabs.shifting.core.domain.CompanionRequest;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.identity;
import static java.util.Objects.requireNonNull;

/** Navigation is a recipient-bound display result, never a desktop event or an arbitrary route supplied by the model. */
@Service
public class CompanionNavigationReader
{
    private final CompanionRequestLedger ledger;
    private final CompanionPairingService pairing;
    private final WorkspaceStore workspaces;
    private final PullRequestStore pulls;
    private final AgentTaskStore tasks;

    public CompanionNavigationReader(CompanionRequestLedger ledger, CompanionPairingService pairing, WorkspaceStore workspaces,
            PullRequestStore pulls, AgentTaskStore tasks)
    {
        this.ledger = requireNonNull(ledger, "ledger is null");
        this.pairing = requireNonNull(pairing, "pairing is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.pulls = requireNonNull(pulls, "pulls is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
    }

    static boolean mobileOpen(AssistantItem item)
    {
        return item.receipt().filter(receipt -> receipt.operation() == AssistantReceipt.Operation.OPEN && receipt.outcome() == AssistantReceipt.Outcome.DONE).isPresent()
                && item.key().filter(key -> key.startsWith(CompanionRequestContract.MESSAGE_PREFIX)).isPresent();
    }

    public Optional<Navigation> navigation(AssistantItem item)
    {
        if (!mobileOpen(item)) {
            return Optional.empty();
        }
        try {
            CompanionRequest source = ledger.origin(item.key().orElseThrow()).orElseThrow();
            if (!(ledger.request(source).operation() instanceof AssistantMessage message)
                    || !CompanionRequestContract.uuid(message.conversationId()).equals(item.conversationId())) {
                return Optional.empty();
            }
            return pairing.authorized(source.grantId(), grant -> {
                if (!grant.phoneId().equals(source.phoneId()) || !grant.macId().equals(source.macId()) || !grant.accountScope().equals(source.accountScope())) {
                    return Optional.empty();
                }
                AssistantReceipt receipt = item.receipt().orElseThrow();
                return receipt.page().flatMap(this::page).or(() -> receipt.target().flatMap(target -> target(target, message)))
                        .map(target -> new Navigation(source.id(), source.grantId(), source.phoneId(), source.macId(), source.accountScope(), target));
            });
        }
        catch (IllegalArgumentException | IllegalStateException | ResponseStatusException unavailable) {
            // Missing/revoked origin or an unavailable destination never becomes desktop navigation or another phone's authority.
            return Optional.empty();
        }
    }

    private Optional<NavigationTarget> page(String page)
    {
        String destination = switch (page) {
            case "pulls" -> "pullRequests";
            case "recent" -> "recent";
            case "teams" -> "circles";
            case "workspaces" -> "macs";
            case "settings" -> "settings";
            default -> "";
        };
        if (!destination.isEmpty()) {
            return Optional.of(new NavigationTarget("page", Optional.of(destination), Optional.empty(), Optional.empty(),
                    Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()));
        }
        String[] parts = page.split("/", -1);
        if ((parts.length != 2 && parts.length != 3) || !parts[0].equals("workspaces") || !identity(parts[1]) || !workspaces.isWatched(parts[1])) {
            return Optional.empty();
        }
        String section = switch (parts.length == 2 ? "home" : parts[2]) {
            case "home", "tasks" -> "tasks";
            case "issues" -> "workItems";
            case "prs" -> "pullRequests";
            default -> "";
        };
        if (section.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new NavigationTarget("workspace", Optional.empty(), Optional.of(parts[1]), Optional.of(section),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()));
    }

    private Optional<NavigationTarget> target(AgendaTarget target, AssistantMessage message)
    {
        Optional<String> workspace = target.workspaceId().filter(CompanionReadBounds::identity).filter(workspaces::isWatched);
        if (workspace.isEmpty()) {
            return Optional.empty();
        }
        String workspaceId = workspace.orElseThrow();
        if (target.kind() == AgendaTarget.Kind.TASK) {
            return target.id().filter(CompanionReadBounds::identity).flatMap(id -> tasks.find(TaskId.valueOf(CompanionRequestContract.uuid(id))))
                    .filter(task -> task.workspaceId().filter(workspaceId::equals).isPresent())
                    .map(task -> new NavigationTarget("task", Optional.empty(), workspace, Optional.empty(), Optional.of(task.id().toString()),
                            Optional.empty(), Optional.empty(), Optional.empty()));
        }
        if (target.kind() != AgendaTarget.Kind.PULL || target.id().isEmpty() || target.number().isEmpty()) {
            return Optional.empty();
        }
        return workspaces.findHostingBinding(workspaceId).flatMap(binding -> pulls.findHostingIdentity(Long.parseLong(target.id().orElseThrow()))
                .filter(pull -> pull.repositoryId() == binding.monitoredRepositoryId() && target.number().orElseThrow() == pull.number() && pull.number() > 0)
                .filter(pull -> message.context().observedPullRequests().stream()
                        .filter(observed -> observed.number() == pull.number())
                        .allMatch(observed -> observed.workspaceId().equals(workspaceId) && observed.hostingAccountId().equals(Long.toString(binding.accountId()))))
                .map(pull -> new NavigationTarget("pullRequest", Optional.empty(), workspace, Optional.empty(), Optional.empty(),
                        Optional.of(binding.accountId()), Optional.of(binding.monitoredRepositoryId()), Optional.of(pull.number()))));
    }
}
