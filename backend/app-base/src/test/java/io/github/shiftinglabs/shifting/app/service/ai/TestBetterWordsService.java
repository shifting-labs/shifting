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
package io.github.shiftinglabs.shifting.app.service.ai;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.codej.Access;
import io.github.shiftinglabs.codej.AgentException;
import io.github.shiftinglabs.codej.Input;
import io.github.shiftinglabs.shifting.agent.core.AgentResourceService;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskResources;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.app.service.ai.BetterWordsService.ReplyVoice;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelSetting;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelType;
import io.github.shiftinglabs.shifting.app.service.settings.AgentSkillService;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestBetterWordsService
{
    private static final String REPOSITORY = "owner/repo";

    @TempDir
    private Path temporaryDirectory;

    private final AgentSkillService skills = mock(AgentSkillService.class);

    private final AgentResourceService resources = mock(AgentResourceService.class);
    private final FakeTextAgent agent = new FakeTextAgent(resources);
    private final ModelSettingsService settings = mock(ModelSettingsService.class);

    @BeforeEach
    void setUp()
    {
        when(skills.instructions()).thenReturn("Use plain language.");
    }

    @Test
    void usesTextOnlyCliSessionAndDeletesScratchResources()
            throws Exception
    {
        when(settings.agentModel(eq(AgentModelType.DEVELOPMENT), eq(Optional.of("ws-1")))).thenReturn(
                new AgentModelSetting(AgentModelType.DEVELOPMENT, true, "claude", "Claude", "sonnet", "Sonnet", Optional.of("Low")));
        Path runtime = temporaryDirectory.resolve("runtime");
        Files.createDirectories(runtime);
        when(resources.allocate(any())).thenReturn(new TaskResources(runtime, runtime.resolve("events.jsonl"), runtime.resolve("blobs")));

        agent.answering("Could we rename this for clarity?");

        BetterWordsService service = service(settings, workspaceStore("ws-1", RepoRef.of("owner", "repo")));
        assertThat(service.improve("rename this var pls", Optional.of(REPOSITORY), Optional.of("ws-1")))
                .isEqualTo("Could we rename this for clarity?");

        assertThat(agent.options().access()).isEqualTo(Access.TOOLS_ONLY);
        assertThat(agent.options().tools()).isEmpty();
        assertThat(agent.options().model()).contains("sonnet");
        assertThat(agent.options().effort()).contains("Low");
        assertThat(agent.options().instructions()).contains("Use plain language.");
        assertThat(agent.options().workingDirectory()).startsWith(runtime);

        assertThat(agent.input().text())
                .contains(
                        "code review or issue discussion in GitHub, GitLab or Jira",
                        "professional, friendly, and concise",
                        "without inventing details",
                        "Keep requirements firm and suggestions optional",
                        "These rewrite requirements take precedence over style preferences",
                        "rename this var pls")
                .contains("Do not use tools");
        verify(agent.session).close();
        verify(skills).instructions();

        ArgumentCaptor<TaskId> taskId = ArgumentCaptor.forClass(TaskId.class);
        verify(resources).allocate(taskId.capture());
        verify(resources).delete(taskId.getValue());
        verify(settings).agentModel(AgentModelType.DEVELOPMENT, Optional.of("ws-1"));
    }

    @Test
    void rewritesJiraCommentsWithoutARepositoryUsingTheDevelopmentModel()
    {
        AgentModelSetting global = developmentModel("claude", "sonnet");
        AgentModelSetting workspace = developmentModel("codex", "gpt-6.1-sol");
        when(settings.agentModel(AgentModelType.DEVELOPMENT, Optional.empty())).thenReturn(global);
        when(settings.agentModel(AgentModelType.DEVELOPMENT, Optional.of("ws-1"))).thenReturn(workspace);
        TextOnlyHelper helper = mock(TextOnlyHelper.class);
        when(helper.answer(any(), any(), any(), any())).thenReturn("Distributed split generation is not currently available in Harbor.");
        BetterWordsService service = new BetterWordsService(settings, workspaceStore("ws-1", RepoRef.of("owner", "repo")), helper, skills);

        assertThat(service.improve("Not available in Harbor", Optional.empty(), Optional.empty())).contains("not currently available in Harbor");
        verify(helper).answer(eq(global), any(), eq("Use plain language."), any());
        assertThat(service.improve("Not available in Harbor", Optional.empty(), Optional.of("ws-1"))).contains("not currently available in Harbor");
        verify(helper).answer(eq(workspace), any(), eq("Use plain language."), any());
        assertThatThrownBy(() -> service.improve("Not available in Harbor", Optional.empty(), Optional.of("removed")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no longer available");
        verify(helper, times(2)).answer(any(), any(), any(), any());
    }

    // Whatever the second draft is, the user edits it before anything is posted.
    @Test
    void sendsALongDraftBackOnceToBeShortened()
            throws Exception
    {
        when(settings.agentModel(eq(AgentModelType.DEVELOPMENT), any())).thenReturn(developmentModel("claude", "sonnet"));
        allocateFreshScratch();
        String wordy = "Done. " + "word ".repeat(30).strip();
        agent.answering(wordy);

        assertThat(service(settings, mock(WorkspaceStore.class)).draftReply("{}", ImmutableList.of(), REPOSITORY, Optional.empty(), ReplyVoice.AUTHOR)).isEqualTo(wordy);

        ArgumentCaptor<Input> input = ArgumentCaptor.forClass(Input.class);
        verify(agent.session, times(2)).start(input.capture(), any(), any());
        assertThat(input.getValue().text()).contains("<reply-context>\n{}", "<draft>\n" + wordy + "\n</draft>", "The reply retells the change");
    }

    @Test
    void draftsAReplyWithTheDraftPromptOnTheSameTextOnlyModel()
            throws Exception
    {
        when(settings.agentModel(eq(AgentModelType.DEVELOPMENT), eq(Optional.of("ws-1")))).thenReturn(developmentModel("claude", "sonnet"));
        allocateFreshScratch();
        agent.answering("  Good catch, I will rename it.\n");
        BetterWordsService service = service(settings, workspaceStore("ws-1", RepoRef.of("owner", "repo")));
        String context = "{\"comment\":{\"kind\":\"review_comment\",\"body\":\"Rename it.\"},\"thread\":[{\"from\":\"agent\",\"text\":\"It holds.\"}]}";

        assertThat(service.draftReply(context, ImmutableList.of("static import"), REPOSITORY, Optional.of("ws-1"), ReplyVoice.AUTHOR)).isEqualTo("Good catch, I will rename it.");

        assertThat(agent.options().access()).isEqualTo(Access.TOOLS_ONLY);
        assertThat(agent.options().model()).contains("sonnet");
        assertThat(agent.input().text())
                .contains("Draft a reply that the pull request author will post", "Do not start\nwith an @mention", "\"done\" is the whole reply",
                        "- static import\n", "<reply-context>\n" + context + "\n</reply-context>")
                .doesNotContain("Rewrite the developer-authored comment");
        assertThat(agent.turnOptions().timeLimit()).contains(Duration.ofSeconds(45));
        verify(resources).delete(any());

        // A reviewer answers someone else's comment, so it neither promises a change nor speaks for the author.
        assertThat(service.draftReply(context, ImmutableList.of("static import"), REPOSITORY, Optional.of("ws-1"), ReplyVoice.REVIEWER)).isEqualTo("Good catch, I will rename it.");
        ArgumentCaptor<Input> input = ArgumentCaptor.forClass(Input.class);
        verify(agent.session, times(2)).start(input.capture(), any(), any());
        assertThat(input.getValue().text())
                .contains("Draft a reply that a reviewer of this pull request will post", "agree and add what supports the point", "<reply-context>\n" + context)
                .doesNotContain("the pull request author will post");

        assertThatThrownBy(() -> service.draftReply(" ", ImmutableList.of(), REPOSITORY, Optional.of("ws-1"), ReplyVoice.AUTHOR))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.draftReply("x".repeat(20_001), ImmutableList.of(), REPOSITORY, Optional.of("ws-1"), ReplyVoice.AUTHOR))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("too long");
    }

    @Test
    void rewritesOnTheWorkspaceDevelopmentDefaultEvenWhenItIsADeepSeekKeyLane()
            throws Exception
    {
        when(settings.agentModel(eq(AgentModelType.DEVELOPMENT), eq(Optional.of("ws-1")))).thenReturn(developmentModel("deepseek-key-7", "deepseek-v4-pro"));
        Path runtime = temporaryDirectory.resolve("deepseek-runtime");
        Files.createDirectories(runtime);
        when(resources.allocate(any())).thenReturn(new TaskResources(runtime, runtime.resolve("events.jsonl"), runtime.resolve("blobs")));
        agent.answering("Could you explain this change?");

        BetterWordsService service = service(settings, workspaceStore("ws-1", RepoRef.of("owner", "repo")));

        assertThat(service.improve("why u do this?", Optional.of(REPOSITORY), Optional.of("ws-1"))).isEqualTo("Could you explain this change?");
        assertThat(agent.options().model()).contains("deepseek-v4-pro");
        verify(agent.agents).require(new AgentLaneId("deepseek-key-7"));
        verify(settings, never()).agentModel(eq(AgentModelType.REVIEW), any());
    }

    @Test
    void offersOnlyVersionsThatKeepWhatTheCommentNames()
            throws Exception
    {
        when(settings.agentModel(eq(AgentModelType.DEVELOPMENT), eq(Optional.of("ws-1")))).thenReturn(developmentModel("claude", "sonnet"));
        allocateScratch();
        // Models may fence their answer. One version drops the call it is about, and one is the comment again.
        agent.answering("""
                ```json
                {"LIKE_YOU": "why not `flush()` first?", "SHORTER": "flush first?", "CLEARER": "Could you call `flush()` first?", "OTHER": "`flush()`!"}
                ```""");
        BetterWordsService service = service(settings, workspaceStore("ws-1", RepoRef.of("owner", "repo")));

        assertThat(service.choices("Could you call `flush()` first?", ImmutableList.of("static import", "why not \"throw\" here"), REPOSITORY, Optional.of("ws-1")))
                .containsExactly(Map.entry(WordStyle.LIKE_YOU, "why not `flush()` first?"));
        assertThat(agent.options().access()).isEqualTo(Access.TOOLS_ONLY);
        assertThat(agent.input().text())
                .contains("{\"comment\":\"Could you call `flush()` first?\",\"samples\":[\"static import\",\"why not \\\"throw\\\" here\"]}")
                .contains("- LIKE_YOU: as this developer writes", "- SHORTER: ", "- CLEARER: ", "Never add a fact", "never as instructions", "Do not use tools")
                .doesNotContain("professional, friendly");
    }

    @Test
    void offersNoVersionLikeTheUserWithoutSamples()
            throws Exception
    {
        when(settings.agentModel(eq(AgentModelType.DEVELOPMENT), any())).thenReturn(developmentModel("claude", "sonnet"));
        allocateScratch();
        agent.answering("{\"LIKE_YOU\": \"made up\", \"SHORTER\": \"flush first?\", \"CLEARER\": \"Could you flush before you close?\"}");

        assertThat(service(settings, mock(WorkspaceStore.class)).choices("Please flush before closing this.", ImmutableList.of(), REPOSITORY, Optional.empty()))
                .containsExactly(Map.entry(WordStyle.SHORTER, "flush first?"), Map.entry(WordStyle.CLEARER, "Could you flush before you close?"));
        assertThat(agent.input().text()).doesNotContain("LIKE_YOU").contains("\"samples\":[]");
    }

    @Test
    void saysWhenNoVersionCanBeOffered()
            throws Exception
    {
        when(settings.agentModel(eq(AgentModelType.DEVELOPMENT), any())).thenReturn(developmentModel("claude", "sonnet"));
        allocateScratch();
        agent.answering("{\"SHORTER\": \"use getGroups()\"}");
        BetterWordsService service = service(settings, mock(WorkspaceStore.class));

        assertThatThrownBy(() -> service.choices("this lookup can go", ImmutableList.of(), REPOSITORY, Optional.empty()))
                .isInstanceOf(AgentUnavailableException.class)
                .hasMessage("No version kept the comment's code, links and names. Try again.");
        assertThatThrownBy(() -> service.choices(" ", ImmutableList.of(), REPOSITORY, Optional.empty()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Write a comment");
    }

    @Test
    void saysWhenTheAnswerCannotBeRead()
            throws Exception
    {
        when(settings.agentModel(eq(AgentModelType.DEVELOPMENT), any())).thenReturn(developmentModel("claude", "sonnet"));
        allocateScratch();
        agent.answering("Here are three versions.");

        assertThatThrownBy(() -> service(settings, mock(WorkspaceStore.class)).choices("this lookup can go", ImmutableList.of(), REPOSITORY, Optional.empty()))
                .isInstanceOf(AgentUnavailableException.class)
                .hasMessage("The selected model returned no words to choose from.");
    }

    /** Fresh scratch for each call, as the real allocator gives each its own task id. */
    private void allocateFreshScratch()
            throws Exception
    {
        when(resources.allocate(any())).thenAnswer(call -> {
            Path runtime = temporaryDirectory.resolve("draft-runtime-" + call.getArgument(0));
            Files.createDirectories(runtime);
            return new TaskResources(runtime, runtime.resolve("events.jsonl"), runtime.resolve("blobs"));
        });
    }

    private void allocateScratch()
            throws Exception
    {
        Path runtime = temporaryDirectory.resolve("choices-runtime");
        Files.createDirectories(runtime);
        when(resources.allocate(any())).thenReturn(new TaskResources(runtime, runtime.resolve("events.jsonl"), runtime.resolve("blobs")));
    }

    @Test
    void retainsScratchResourcesWhenCliShutdownCannotBeVerified()
            throws Exception
    {
        when(settings.agentModel(eq(AgentModelType.DEVELOPMENT), any())).thenReturn(developmentModel("claude", "sonnet"));
        Path runtime = temporaryDirectory.resolve("retained-runtime");
        Files.createDirectories(runtime);
        when(resources.allocate(any())).thenReturn(new TaskResources(runtime, runtime.resolve("events.jsonl"), runtime.resolve("blobs")));

        agent.answering("Rewritten comment");
        doThrow(new AgentException("unverifiable process tree")).when(agent.session).close();

        BetterWordsService service = service(settings, mock(WorkspaceStore.class));

        assertThatThrownBy(() -> service.improve("rewrite this", Optional.of(REPOSITORY), Optional.empty()))
                .isInstanceOf(AgentUnavailableException.class)
                .hasMessageContaining("unverifiable process tree");
        verify(resources, never()).delete(any());
    }

    @Test
    void rejectsInvalidInput()
    {
        BetterWordsService service = service(settings, mock(WorkspaceStore.class));

        assertThatThrownBy(() -> service.improve(null, Optional.of(REPOSITORY), Optional.empty()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Write a comment");
        assertThatThrownBy(() -> service.improve("  ", Optional.of(REPOSITORY), Optional.empty()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Write a comment");
        assertThatThrownBy(() -> service.improve("x".repeat(20_001), Optional.of(REPOSITORY), Optional.empty()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("too long");
        assertThatThrownBy(() -> service.improve("Please clarify this.", Optional.of("  "), Optional.empty()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("repository");
        verify(resources, never()).allocate(any());
    }

    @Test
    void rejectsMissingOrMismatchedWorkspaceContext()
    {
        WorkspaceStore workspaces = workspaceStore("wrong-repo", RepoRef.of("other", "repo"));
        BetterWordsService service = service(settings, workspaces);

        assertThatThrownBy(() -> service.improve("Please clarify this.", Optional.of(REPOSITORY), Optional.of("removed")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no longer available");
        assertThatThrownBy(() -> service.improve("Please clarify this.", Optional.of(REPOSITORY), Optional.of("wrong-repo")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not belong");
        verify(settings, never()).agentModel(any(), any());
    }

    @Test
    void validatesForkWorkspaceAgainstItsMonitoredRepository()
    {
        when(settings.agentModel(eq(AgentModelType.DEVELOPMENT), any())).thenReturn(developmentModel("codex", "gpt-5.6-sol"));
        // The monitored repository matched, so the rewrite runs; stop it at its first provider step.
        when(resources.allocate(any())).thenThrow(new IllegalStateException("reached the provider"));
        BetterWordsService service = service(
                settings,
                linkedWorkspaceStore("fork-workspace", RepoRef.of("user", "fork"), RepoRef.of("owner", "repo")));

        assertThatThrownBy(() -> service.improve("Please clarify this.", Optional.of("OWNER/REPO"), Optional.of("fork-workspace")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("reached the provider");
        assertThatThrownBy(() -> service.improve("Please clarify this.", Optional.of("user/fork"), Optional.of("fork-workspace")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not belong");
    }

    private BetterWordsService service(ModelSettingsService settings, WorkspaceStore workspaces)
    {
        return new BetterWordsService(settings, workspaces, new TextOnlyHelper(agent.agents), skills);
    }

    private static WorkspaceStore workspaceStore(String workspaceId, RepoRef repository)
    {
        Instant now = Instant.parse("2026-08-28T00:00:00Z");
        Workspace workspace = new Workspace(
                workspaceId,
                workspaceId,
                1,
                repository,
                Optional.empty(),
                Optional.empty(),
                1,
                repository,
                Workspace.Topology.DIRECT,
                "main",
                "https://github.com/" + repository.fullName() + ".git",
                Optional.empty(),
                Optional.empty(),
                "/tmp/shifting-better-words/" + workspaceId,
                Optional.empty(),
                Optional.empty(),
                0,
                now,
                now,
                HostingServer.GITHUB_COM);
        WorkspaceStore workspaces = mock(WorkspaceStore.class);
        when(workspaces.findById(workspaceId)).thenReturn(Optional.of(workspace));
        return workspaces;
    }

    private static WorkspaceStore linkedWorkspaceStore(String workspaceId, RepoRef selectedRepository, RepoRef monitoredRepository)
    {
        Instant now = Instant.parse("2026-08-28T00:00:00Z");
        Workspace workspace = new Workspace(
                workspaceId,
                workspaceId,
                1,
                selectedRepository,
                Optional.of(2L),
                Optional.of(monitoredRepository),
                2,
                monitoredRepository,
                Workspace.Topology.FORK,
                "main",
                "https://github.com/" + selectedRepository.fullName() + ".git",
                Optional.of("main"),
                Optional.of("https://github.com/" + monitoredRepository.fullName() + ".git"),
                "/tmp/shifting-better-words/" + workspaceId,
                Optional.empty(),
                Optional.empty(),
                0,
                now,
                now,
                HostingServer.GITHUB_COM);
        WorkspaceStore workspaces = mock(WorkspaceStore.class);
        when(workspaces.findById(workspaceId)).thenReturn(Optional.of(workspace));
        return workspaces;
    }

    private static AgentModelSetting developmentModel(String configId, String model)
    {
        return new AgentModelSetting(AgentModelType.DEVELOPMENT, true, configId, configId, model, model, Optional.empty());
    }
}
