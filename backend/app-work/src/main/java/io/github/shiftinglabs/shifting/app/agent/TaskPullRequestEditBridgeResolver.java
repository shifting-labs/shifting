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

import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.BridgeResolver;
import io.github.shiftinglabs.shifting.agent.spi.TaskPullRequestEditBridge;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.Optional;

import static java.util.Objects.requireNonNull;

/** Offers edits of its pull request to the active user turn of an open, attended development task. */
@Component
public class TaskPullRequestEditBridgeResolver
        implements BridgeResolver<TaskPullRequestEditBridge>
{
    private final ObjectProvider<TaskPublicationService> publications;
    private final AgentTurnStore turns;

    public TaskPullRequestEditBridgeResolver(ObjectProvider<TaskPublicationService> publications, AgentTurnStore turns)
    {
        this.publications = requireNonNull(publications, "publications is null");
        this.turns = requireNonNull(turns, "turns is null");
    }

    @Override
    public Optional<TaskPullRequestEditBridge> resolve(String taskId)
    {
        TaskId id = TaskId.valueOf(taskId);
        return publications.getObject().offered(id)
                .flatMap(task -> turns.findActive(id))
                .filter(turn -> turn.developmentOrigin().isEmpty() && turn.cancellationRequestedAt().isEmpty())
                .map(turn -> new TaskPullRequestEditBridge(
                        edit -> publications.getObject().updateDescription(id, turn.id(), edit),
                        (title, said) -> publications.getObject().retitle(id, turn.id(), title),
                        (labels, said) -> publications.getObject().setLabels(id, turn.id(), labels),
                        (draft, said) -> publications.getObject().setDraft(id, turn.id(), draft, said),
                        (reviewers, said) -> publications.getObject().requestReviewers(id, turn.id(), reviewers, said),
                        (body, said) -> publications.getObject().comment(id, turn.id(), body, said)));
    }
}
