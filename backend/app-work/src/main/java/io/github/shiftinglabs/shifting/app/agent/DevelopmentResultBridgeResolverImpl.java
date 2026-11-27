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

import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentAutomation;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentTurnOrigin;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.BridgeResolver;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultBridge;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.Optional;

import static java.util.Objects.requireNonNull;

/** Resolves only the accepted turn's selection, never mutable application or task defaults. */
@Component
public class DevelopmentResultBridgeResolverImpl
        implements BridgeResolver<DevelopmentResultBridge>
{
    private final AgentTaskStore tasks;
    private final AgentTurnStore turns;
    private final AgentReviewStore reviews;
    private final ObjectProvider<InteractiveTaskNaming> naming;

    public DevelopmentResultBridgeResolverImpl(AgentTaskStore tasks, AgentTurnStore turns, AgentReviewStore reviews, ObjectProvider<InteractiveTaskNaming> naming)
    {
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.naming = requireNonNull(naming, "naming is null");
    }

    @Override
    public Optional<DevelopmentResultBridge> resolve(String taskId)
    {
        TaskId id = TaskId.valueOf(taskId);
        return tasks.find(id)
                .filter(task -> task.interactive() && task.state() == TaskState.OPEN)
                .filter(task -> reviews.findReviewByTask(taskId).isEmpty())
                .flatMap(task -> turns.findActive(id)
                        .filter(turn -> turn.settings().flatMap(AgentTurnSettings::developmentAutomation).filter(DevelopmentAutomation::enabled).isPresent()
                                || turn.developmentOrigin().filter(origin -> origin.kind() == DevelopmentTurnOrigin.Kind.REFINE_SUMMARY).isPresent())
                        .map(turn -> {
                            boolean canRename = turn.developmentOrigin().isEmpty() && naming.getObject().renamable(task);
                            boolean reviewReplies = turn.developmentOrigin().isEmpty()
                                    && turn.settings().flatMap(AgentTurnSettings::developmentAutomation).filter(DevelopmentAutomation::reviewFix).isPresent();
                            return new DevelopmentResultBridge(turn.id().toString(),
                                    DevelopmentResultBridge.INSTRUCTION + (canRename ? DevelopmentResultBridge.NAMING_INSTRUCTION : "")
                                            + (reviewReplies ? DevelopmentResultBridge.REVIEW_REPLY_INSTRUCTION : ""),
                                    turn.developmentOrigin().filter(origin -> origin.kind() == DevelopmentTurnOrigin.Kind.REFINE_SUMMARY).isPresent(),
                                    reviewReplies,
                                    canRename ? Optional.of((title, suffix) -> naming.getObject().rename(id, turn.id(), title, suffix)) : Optional.empty());
                        }));
    }
}
