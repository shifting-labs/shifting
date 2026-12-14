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
import io.github.shiftinglabs.shifting.agent.core.DevelopmentTurnOrigin;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TitleSource;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.TaskPublicationBridge.Prepared;
import io.github.shiftinglabs.shifting.agent.spi.TaskPullRequestEditBridge;
import io.github.shiftinglabs.shifting.agent.spi.TaskPullRequestEditBridge.Edit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestTaskPullRequestEditBridgeResolver
{
    private static final AgentTurnSettings SETTINGS = new AgentTurnSettings(Optional.of("model"), Optional.empty(), AgentPermissionPolicy.AUTO,
            Duration.ofMinutes(10), ImmutableList.of(), Optional.empty(), Optional.empty());
    private final TaskId id = TaskId.random();
    private final TaskWorktree worktree = new TaskWorktree(id, "workspace", new RepositoryIdentity("owner", "repo"), Path.of("/tmp", id.toString()),
            "shifting/task/" + id, "a".repeat(40));
    private final AgentTask task = created(id, true, "Fix ordering", TitleSource.USER, AgentLaneId.CODEX_CLI, worktree,
            AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), Instant.EPOCH);
    private final AgentTurn turn = AgentTurn.accepted(TurnId.random(), id, "description", SETTINGS, Instant.EPOCH);
    private final TaskPublicationService publications = mock(TaskPublicationService.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
    private final TaskPullRequestEditBridgeResolver resolver = new TaskPullRequestEditBridgeResolver(beans.getBeanProvider(TaskPublicationService.class), turns);

    @BeforeEach
    void setUp()
    {
        beans.registerSingleton("publications", publications);
        when(publications.offered(id)).thenReturn(Optional.of(task));
        when(turns.findActive(id)).thenReturn(Optional.of(turn));
    }

    @Test
    void bindsDescriptionPreparationToTheCurrentTurn()
    {
        Edit edit = new Edit("before", "after");
        Prepared prepared = new Prepared("preview", () -> "done", Optional.empty());
        when(publications.updateDescription(id, turn.id(), edit)).thenReturn(prepared);
        assertThat(resolver.resolve(id.toString()).orElseThrow().prepare().apply(edit)).isSameAs(prepared);
        verify(publications).updateDescription(id, turn.id(), edit);
    }

    @Test
    void bindsEveryOtherPullRequestChangeToTheCurrentTurn()
    {
        Prepared prepared = new Prepared("preview", () -> "done", Optional.empty());
        Optional<String> said = Optional.of("rename it");
        when(publications.retitle(id, turn.id(), "New")).thenReturn(prepared);
        when(publications.setLabels(id, turn.id(), ImmutableList.of("bug"))).thenReturn(prepared);
        when(publications.setDraft(id, turn.id(), false, said)).thenReturn(prepared);
        when(publications.requestReviewers(id, turn.id(), ImmutableList.of("alice"), said)).thenReturn(prepared);
        when(publications.comment(id, turn.id(), "Rebased", said)).thenReturn(prepared);
        TaskPullRequestEditBridge bridge = resolver.resolve(id.toString()).orElseThrow();
        assertThat(bridge.retitle().apply("New", said)).isSameAs(prepared);
        assertThat(bridge.labels().apply(ImmutableList.of("bug"), said)).isSameAs(prepared);
        assertThat(bridge.draft().apply(false, said)).isSameAs(prepared);
        assertThat(bridge.reviewers().apply(ImmutableList.of("alice"), said)).isSameAs(prepared);
        assertThat(bridge.comment().apply("Rebased", said)).isSameAs(prepared);
    }

    @Test
    void withholdsDescriptionToolsOutsideAnActiveAttendedUserTurn()
    {
        when(publications.offered(id)).thenReturn(Optional.empty());
        assertThat(resolver.resolve(id.toString())).isEmpty();
        when(publications.offered(id)).thenReturn(Optional.of(task));
        when(turns.findActive(id)).thenReturn(Optional.empty());
        assertThat(resolver.resolve(id.toString())).isEmpty();
        when(turns.findActive(id)).thenReturn(Optional.of(turn.requestCancellation(Instant.EPOCH)));
        assertThat(resolver.resolve(id.toString())).isEmpty();
        when(turns.findActive(id)).thenReturn(Optional.of(turn.withDevelopmentOrigin(new DevelopmentTurnOrigin(DevelopmentTurnOrigin.Kind.CREATE_DRAFT_PR, TurnId.random()))));
        assertThat(resolver.resolve(id.toString())).isEmpty();
        verify(publications, never()).updateDescription(any(), any(), any());
    }
}
