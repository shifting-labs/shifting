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
import io.github.shiftinglabs.shifting.app.companion.CompanionAssistantContract.Reference;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.hosting.WorkspaceHostingBinding;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.stereotype.Service;

import java.util.Optional;

import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.identity;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.text;
import static java.util.Objects.requireNonNull;

/** Resolves stored targets, never title guesses, URLs, or a different workspace with the same repository name. */
@Service
public class CompanionAssistantReferences
{
    private final WorkspaceStore workspaces;
    private final AgentTaskStore tasks;
    private final WorkItemStore work;
    private final PullRequestStore pulls;
    private final AgentReviewStore reviews;

    public CompanionAssistantReferences(WorkspaceStore workspaces, AgentTaskStore tasks, WorkItemStore work, PullRequestStore pulls, AgentReviewStore reviews)
    {
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.work = requireNonNull(work, "work is null");
        this.pulls = requireNonNull(pulls, "pulls is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
    }

    public record Resolved(Reference reference, boolean truncated) {}

    public Optional<Resolved> resolve(AgendaTarget target)
    {
        Optional<String> workspace = target.workspaceId().filter(CompanionReadBounds::identity).filter(workspaces::isWatched);
        if (workspace.isEmpty() || target.id().filter(CompanionReadBounds::identity).isEmpty()) {
            return Optional.empty();
        }
        String workspaceId = workspace.orElseThrow();
        String id = target.id().orElseThrow();
        Optional<WorkspaceHostingBinding> binding = workspaces.findHostingBinding(workspaceId);
        try {
            return switch (target.kind()) {
                case TASK -> tasks.find(TaskId.valueOf(CompanionRequestContract.uuid(id)))
                        .filter(task -> task.workspaceId().filter(workspaceId::equals).isPresent())
                        .map(task -> reference("task", workspaceId, binding, Optional.of(task.id().toString()), Optional.empty(), Optional.empty(),
                                task.title(), task.state().name()));
                case WORK -> work.find(id).filter(item -> item.workspaceId().equals(workspaceId))
                        .map(item -> reference("workItem", workspaceId, binding, Optional.empty(), Optional.of(item.id()), Optional.empty(), item.title(), item.state().name()));
                case REVIEW -> reviews.findReview(id).filter(review -> review.workspaceId().equals(workspaceId))
                        .flatMap(review -> resolve(AgendaTarget.of(AgendaTarget.Kind.TASK, workspaceId, review.taskId())));
                case PULL -> binding.flatMap(scope -> pulls.findHostingIdentity(Long.parseLong(id))
                        .filter(pull -> pull.repositoryId() == scope.monitoredRepositoryId() && target.number().filter(number -> number == pull.number() && number > 0).isPresent())
                        .flatMap(pull -> pulls.findById(pull.id()))
                        .filter(pull -> target.repo().filter(pull.repo()::equals).isPresent())
                        .map(pull -> reference("pullRequest", workspaceId, binding, Optional.empty(), Optional.empty(), Optional.of(pull.number()), pull.title(), pull.state())));
                case ISSUE, JIRA -> Optional.empty();
            };
        }
        catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }

    private static Resolved reference(String kind, String workspaceId, Optional<WorkspaceHostingBinding> binding, Optional<String> taskId,
            Optional<String> workItemId, Optional<Integer> number, String title, String state)
    {
        String display = text(title, 2000);
        return new Resolved(new Reference(kind, workspaceId, binding.map(WorkspaceHostingBinding::accountId), binding.map(WorkspaceHostingBinding::monitoredRepositoryId),
                taskId.filter(CompanionReadBounds::identity), workItemId.filter(CompanionReadBounds::identity), number, display,
                identity(state) ? Optional.of(state) : Optional.empty()), !display.equals(title));
    }
}
