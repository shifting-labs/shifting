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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.AutomationLevel;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentAutomation;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentTurnOrigin;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultBridge;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static io.github.shiftinglabs.shifting.app.review.ReviewTestData.pullRequestReview;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestDevelopmentResultBridgeResolverImpl
{
    private static final DevelopmentAutomation AUTOMATION = new DevelopmentAutomation(true, AutomationLevel.CI_FIX, Optional.empty());
    private static final DevelopmentAutomation LOCAL_ONLY = new DevelopmentAutomation(false, AutomationLevel.COMMIT, Optional.empty());
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final AgentReviewStore reviews = mock(AgentReviewStore.class);
    private final InteractiveTaskNaming naming = mock(InteractiveTaskNaming.class);
    private final DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
    private final DevelopmentResultBridgeResolverImpl resolver = new DevelopmentResultBridgeResolverImpl(tasks, turns, reviews,
            beans.getBeanProvider(InteractiveTaskNaming.class));

    @BeforeEach
    void setUp()
    {
        beans.registerSingleton("naming", naming);
        when(naming.renamable(any())).thenReturn(true);
    }

    @Test
    void bindsTheAcceptedTurnEvenWhenTaskDefaultsHaveChanged()
    {
        AgentTask task = task(true, Optional.of(LOCAL_ONLY));
        AgentTurn turn = accept(task, Optional.of(AUTOMATION));

        DevelopmentResultBridge binding = resolver.resolve(task.id().toString()).orElseThrow();
        assertThat(binding.turnId()).isEqualTo(turn.id().toString());
        assertThat(binding.instruction()).contains("readyForDelivery=false", "root agent", "call rename_task");
        Optional<String> suffix = Optional.of("convert-storage-time-millis-to-micro");
        when(naming.rename(task.id(), turn.id(), "Convert storage time millis", suffix)).thenReturn("Renamed the task");
        assertThat(binding.taskRenamer().orElseThrow().apply("Convert storage time millis", suffix)).isEqualTo("Renamed the task");

        when(naming.renamable(task)).thenReturn(false);
        AgentTurn next = accept(task, Optional.of(AUTOMATION));
        DevelopmentResultBridge nextBinding = resolver.resolve(task.id().toString()).orElseThrow();
        assertThat(nextBinding.turnId()).isEqualTo(next.id().toString());
        assertThat(nextBinding.taskRenamer()).isEmpty();
        assertThat(nextBinding.instruction()).doesNotContain("call rename_task").contains("Never rename the task branch through Git commands");
    }

    @Test
    void laterTurnsCanNameATaskThatKeepsAnInitialName()
    {
        AgentTask task = task(true, Optional.of(AUTOMATION));
        accept(task, Optional.of(AUTOMATION));
        assertThat(resolver.resolve(task.id().toString()).orElseThrow().taskRenamer()).isPresent();

        accept(task, Optional.of(AUTOMATION));
        assertThat(resolver.resolve(task.id().toString()).orElseThrow().taskRenamer()).isPresent();

        when(naming.renamable(task)).thenReturn(false);
        accept(task, Optional.of(AUTOMATION));
        assertThat(resolver.resolve(task.id().toString()).orElseThrow().taskRenamer()).isEmpty();
    }

    @Test
    void localOnlyAndOrdinaryTurnsDoNotRequireAReport()
    {
        AgentTask task = task(true, Optional.of(AUTOMATION));
        accept(task, Optional.of(LOCAL_ONLY));
        assertThat(resolver.resolve(task.id().toString())).isEmpty();

        accept(task, Optional.empty());
        assertThat(resolver.resolve(task.id().toString())).isEmpty();
    }

    @Test
    void summaryRefinementAloneCanReportLearningWithAutomationOff()
    {
        AgentTask task = task(true, Optional.of(LOCAL_ONLY));
        AgentTurn source = accept(task, Optional.of(LOCAL_ONLY));
        AgentTurn refinement = accept(task, Optional.of(LOCAL_ONLY))
                .withDevelopmentOrigin(new DevelopmentTurnOrigin(DevelopmentTurnOrigin.Kind.REFINE_SUMMARY, source.id()));
        when(turns.findActive(task.id())).thenReturn(Optional.of(refinement));
        assertThat(resolver.resolve(task.id().toString()).orElseThrow().learningSummaryAllowed()).isTrue();
        assertThat(resolver.resolve(task.id().toString()).orElseThrow().taskRenamer()).isEmpty();
        accept(task, Optional.of(AUTOMATION));
        assertThat(resolver.resolve(task.id().toString()).orElseThrow().learningSummaryAllowed()).isFalse();
    }

    @Test
    void workflowAndReviewOwnedTasksCannotAcquireTheDevelopmentTool()
    {
        AgentTask workflow = task(false, Optional.of(AUTOMATION));
        accept(workflow, Optional.of(AUTOMATION));
        assertThat(resolver.resolve(workflow.id().toString())).isEmpty();

        AgentTask review = task(true, Optional.of(AUTOMATION));
        accept(review, Optional.of(AUTOMATION));
        when(reviews.findReviewByTask(review.id().toString())).thenReturn(Optional.of(pullRequestReview("review", "workspace", "bytequay/sample", 1,
                review.id().toString(), review.createdAt())));
        assertThat(resolver.resolve(review.id().toString())).isEmpty();
    }

    @Test
    void missingIdleAndFailedTasksHaveNoReportingBinding()
    {
        assertThat(resolver.resolve(TaskId.random().toString())).isEmpty();

        AgentTask task = task(true, Optional.of(AUTOMATION));
        assertThat(resolver.resolve(task.id().toString())).isEmpty();

        accept(task, Optional.of(AUTOMATION));
        Instant failedAt = task.createdAt().plusSeconds(1);
        when(tasks.find(task.id())).thenReturn(Optional.of(task.fail("Failed", failedAt, failedAt.plus(Duration.ofDays(7)))));
        assertThat(resolver.resolve(task.id().toString())).isEmpty();
    }

    private AgentTask task(boolean interactive, Optional<DevelopmentAutomation> automation)
    {
        AgentTask task = created(
                TaskId.random(), Optional.of("workspace"), interactive, "Development", new AgentLaneId("codex"),
                new RepositoryIdentity("bytequay", "sample"), Path.of("/tmp/development-worktree"),
                new AgentTaskDefaults(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Optional.empty(), automation), Instant.now());
        when(tasks.find(task.id())).thenReturn(Optional.of(task));
        return task;
    }

    private AgentTurn accept(AgentTask task, Optional<DevelopmentAutomation> automation)
    {
        AgentTurn turn = AgentTurn.accepted(
                TurnId.random(), task.id(), "request", new AgentTurnSettings(
                        Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Duration.ofHours(1),
                        ImmutableList.of(), Optional.empty(), automation), task.createdAt());
        ImmutableList<AgentTurn> history = ImmutableList.<AgentTurn>builder().addAll(turns.list(task.id())).add(turn).build();
        when(turns.list(task.id())).thenReturn(history);
        when(turns.findActive(task.id())).thenReturn(Optional.of(turn));
        return turn;
    }
}
