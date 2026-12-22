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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.codej.Tool;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventSource;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TitleSource;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.TaskLogStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.TaskJiraBridge;
import io.github.shiftinglabs.shifting.agent.spi.TaskPublicationBridge.Prepared;
import io.github.shiftinglabs.shifting.app.jira.JiraContextReader;
import io.github.shiftinglabs.shifting.core.domain.JiraIssueSource;
import io.github.shiftinglabs.shifting.core.domain.JiraIssueTask;
import io.github.shiftinglabs.shifting.core.store.IssueDevelopmentStore;
import io.github.shiftinglabs.shifting.core.store.JiraIssueTaskStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestTaskStore;
import io.github.shiftinglabs.shifting.integration.jira.JiraClient;
import io.github.shiftinglabs.shifting.integration.jira.JiraConnections;
import io.github.shiftinglabs.shifting.integration.jira.JiraDtos;
import io.github.shiftinglabs.shifting.integration.jira.JiraIssue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static java.time.Instant.EPOCH;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TestTaskJiraBridgeResolver
{
    private static final AgentTurnSettings SETTINGS = new AgentTurnSettings(Optional.of("model"), Optional.empty(), AgentPermissionPolicy.AUTO,
            Duration.ofMinutes(10), ImmutableList.of(), Optional.empty(), Optional.empty());
    private static final JiraIssueSource SOURCE = new JiraIssueSource("connection", "cloud", "1001", "DEMO-7", "https://example.atlassian.net/browse/DEMO-7",
            "Window title", "Original description", EPOCH);
    private static final JiraDtos.Site SITE = new JiraDtos.Site("cloud", "Example", "https://example.atlassian.net");
    private static final JiraDtos.Connection CONNECTION = connection("connection", SITE);
    private static final JiraDtos.Status WORKING = new JiraDtos.Status("1", "In Progress", "indeterminate");
    private static final JiraDtos.Status DONE = new JiraDtos.Status("2", "Done", "done");
    private static final JiraDtos.Transition FINISH = new JiraDtos.Transition("31", "Finish", DONE, ImmutableList.of());
    private static final TaskJiraBridge.Transition REQUEST = new TaskJiraBridge.Transition("31", EPOCH, ImmutableMap.of());
    private final TaskId id = TaskId.random();
    private final TaskWorktree worktree = new TaskWorktree(id, "workspace", new RepositoryIdentity("owner", "repo"), Path.of("/tmp", id.toString()),
            "shifting/task/" + id, "a".repeat(40));
    private final AgentTask task = created(id, true, "Fix title", TitleSource.USER, AgentLaneId.CODEX_CLI, worktree,
            AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), EPOCH);
    private final AgentTurn turn = AgentTurn.accepted(TurnId.random(), id, "second", SETTINGS, EPOCH);
    private final JiraIssueTask link = new JiraIssueTask(id.toString(), "workspace", SOURCE, "Fix the title", EPOCH);
    private final ObjectProvider<TaskPublicationService> provider = mock();
    private final TaskPublicationService publications = mock(TaskPublicationService.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final TaskLogStore logs = mock(TaskLogStore.class);
    private final JiraIssueTaskStore sources = mock(JiraIssueTaskStore.class);
    private final JiraClient jira = mock(JiraClient.class);
    private final JiraConnections connections = mock(JiraConnections.class);
    private final JiraContextReader reader = mock(JiraContextReader.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final TaskTurnWords words = new TaskTurnWords(turns, logs, mock(IssueDevelopmentStore.class), sources, mock(PullRequestTaskStore.class));
    private final TaskJiraBridgeResolver resolver = new TaskJiraBridgeResolver(provider, turns, sources, jira, connections, reader, words, mapper);

    @BeforeEach
    void setUp()
    {
        when(provider.getObject()).thenReturn(publications);
        when(publications.offered(id)).thenReturn(Optional.of(task));
        when(publications.requireTask(id, turn.id())).thenReturn(task);
        when(turns.findActive(id)).thenReturn(Optional.of(turn));
        when(turns.list(id)).thenReturn(ImmutableList.of(AgentTurn.accepted(TurnId.random(), id, "first", SETTINGS, EPOCH), turn));
        when(sources.findByTaskId(id.toString())).thenReturn(Optional.of(link));
        when(sources.findBySource("cloud", "1001")).thenReturn(Optional.of(link));
        when(connections.get("connection")).thenReturn(CONNECTION);
        when(connections.list()).thenReturn(ImmutableList.of(CONNECTION));
    }

    private static JiraDtos.Connection connection(String id, JiraDtos.Site site)
    {
        return new JiraDtos.Connection(id, "connected", ImmutableList.of(site), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.of(new JiraDtos.Account(id, "Example user", Optional.empty())), Optional.empty(), "api_token", Optional.of("private@example.com"));
    }

    @Test
    void offersNothingToDetachedOrStoppedTasks()
    {
        when(turns.findActive(id)).thenReturn(Optional.of(turn.requestCancellation(EPOCH)));
        assertThat(resolver.resolve(id.toString())).isEmpty();
        when(turns.findActive(id)).thenReturn(Optional.of(turn));
        when(sources.findBySource("cloud", "1001")).thenReturn(Optional.empty());
        assertThat(resolver.resolve(id.toString())).isEmpty();
        verifyNoInteractions(jira, connections, reader);
    }

    @Test
    void anOrdinaryTaskNeedsAnAttendedTurnAndAConnectedSite()
    {
        when(sources.findByTaskId(id.toString())).thenReturn(Optional.empty());
        AgentTurn continuation = AgentTurn.accepted(TurnId.random(), id, AgentTurn.ASSISTANT_CONTINUATION_PREFIX + turn.id(), SETTINGS, EPOCH);
        when(turns.findActive(id)).thenReturn(Optional.of(continuation));
        assertThat(resolver.resolve(id.toString())).isEmpty();
        when(turns.findActive(id)).thenReturn(Optional.of(turn));
        when(connections.list()).thenReturn(ImmutableList.of());
        assertThat(resolver.resolve(id.toString())).isEmpty();
        verifyNoInteractions(jira);
    }

    @Test
    void aFollowUpCanProposeACommentWithoutStartingDevelopmentFromJira()
    {
        when(sources.findByTaskId(id.toString())).thenReturn(Optional.empty());
        said("Shorten the draft and post it to the Jira ticket first.");
        JiraIssue issue = detail(WORKING).issue();
        when(jira.refreshIssueByKey("connection", "cloud", "DEMO-7")).thenReturn(issue);
        Prepared comment = named().ticket().apply("demo-7").comment().apply("Ready to test.");
        assertThat(comment.authorization()).isEmpty();
        assertThat(comment.description()).isEqualTo("DEMO-7 · " + SOURCE.url() + " as Example user\n\nReady to test.");
        verify(jira, never()).comment(any(), any(), any(), any(), any(), any(), any(), any());
        when(jira.refreshIssue("connection", "cloud", "1001")).thenReturn(issue);
        when(jira.comment(eq("connection"), eq("cloud"), eq("1001"), eq("Ready to test."), eq(ImmutableMap.of()), any(), eq(Optional.empty()), any())).thenAnswer(call -> {
            call.<Runnable>getArgument(7).run();
            return detail(WORKING);
        });
        assertThat(comment.execute().get()).isEqualTo("Comment posted on DEMO-7.");
        verify(publications, times(3)).requireTask(id, turn.id());
        verify(jira, never()).transition(any(), any(), any(), any(), any(), any(), any());
        verifyNoInteractions(reader);
    }

    @Test
    void aLinkSelectsOneConnectedSiteWithoutTryingOtherSites()
    {
        when(sources.findByTaskId(id.toString())).thenReturn(Optional.empty());
        JiraDtos.Site other = new JiraDtos.Site("other", "Other", "https://other.atlassian.net");
        when(connections.list()).thenReturn(ImmutableList.of(connection("second", other), CONNECTION));
        TaskJiraBridge.Named bridge = named();
        assertThatThrownBy(() -> bridge.ticket().apply("DEMO-7").comment().apply("Update")).hasMessageContaining("Several Jira sites");
        assertThatThrownBy(() -> bridge.ticket().apply("https://unknown.atlassian.net/browse/DEMO-7").comment().apply("Update")).hasMessageContaining("No connected");
        for (String invalid : ImmutableList.of("DEMO-0", "1001", "DEMO-7/other", "https://example.atlassian.net@other.atlassian.net/browse/DEMO-7")) {
            assertThatThrownBy(() -> bridge.ticket().apply(invalid).comment().apply("Update")).isInstanceOf(IllegalArgumentException.class);
        }
        verifyNoInteractions(jira);
        when(jira.refreshIssueByKey("connection", "cloud", "DEMO-7")).thenReturn(detail(WORKING).issue());
        assertThat(bridge.ticket().apply(SOURCE.url() + "?source=share#activity").comment().apply("Update").description()).contains(SOURCE.url()).doesNotContain("source=share");
        verify(jira, never()).refreshIssueByKey(eq("second"), any(), any());
        when(connections.list()).thenReturn(ImmutableList.of(connection("second", SITE), CONNECTION));
        assertThatThrownBy(() -> bridge.ticket().apply(SOURCE.url()).comment().apply("Update")).hasMessageContaining("Several accounts");
    }

    @Test
    void aNamedCommentCannotFollowARedirectOrOutliveItsPreview()
    {
        when(sources.findByTaskId(id.toString())).thenReturn(Optional.empty());
        JiraIssue issue = detail(WORKING).issue();
        when(jira.refreshIssueByKey("connection", "cloud", "DEMO-8")).thenReturn(issue);
        assertThatThrownBy(() -> named().ticket().apply("DEMO-8").comment().apply("Update")).hasMessageContaining("another ticket");
        when(jira.refreshIssueByKey("connection", "cloud", "DEMO-7")).thenReturn(issue);
        Prepared comment = named().ticket().apply("DEMO-7").comment().apply("Update");
        when(jira.refreshIssue("connection", "cloud", "1001")).thenReturn(issueAt(EPOCH.plusSeconds(1), WORKING));
        assertThatThrownBy(comment.execute()::get).hasMessageContaining("changed while awaiting approval");
        when(jira.refreshIssue("connection", "cloud", "1001")).thenReturn(issue);
        when(connections.get("connection")).thenReturn(connection("another-author", SITE));
        assertThatThrownBy(comment.execute()::get).hasMessageContaining("changed while awaiting approval");
        when(sources.findByTaskId(id.toString())).thenReturn(Optional.of(link));
        assertThatThrownBy(comment.execute()::get).hasMessageContaining("context changed");
        verify(jira, never()).comment(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void anOrdinaryTaskReadsOnlyTheStatusAndMovesOfANamedTicket()
            throws Exception
    {
        when(sources.findByTaskId(id.toString())).thenReturn(Optional.empty());
        when(jira.refreshIssueByKey("connection", "cloud", "DEMO-7")).thenReturn(issueAt(EPOCH, WORKING));
        when(jira.detail("connection", "cloud", "1001", true)).thenReturn(detail(WORKING, FINISH));
        String answer = named().ticket().apply(SOURCE.url()).workflow().get();
        JsonNode result = mapper.readTree(answer);
        assertThat(result.path("status").path("name").asText()).isEqualTo("In Progress");
        assertThat(result.at("/transitions/0/transitionId").asText()).isEqualTo("31");
        assertThat(answer).doesNotContain("Current description", "comments", "private@example.com");
        verifyNoInteractions(reader);
    }

    @Test
    void aNamedTicketMovesAtOnceOnlyWhenTheMessageNamesItsKey()
    {
        when(sources.findByTaskId(id.toString())).thenReturn(Optional.empty());
        when(jira.refreshIssueByKey("connection", "cloud", "DEMO-7")).thenReturn(issueAt(EPOCH, WORKING));
        when(jira.detail("connection", "cloud", "1001", false)).thenReturn(detail(WORKING, FINISH));
        for (String message : ImmutableList.of("Mark the ticket done", "Mark Jira done", "Move DEMO-8 to Done", "Should we move DEMO-7 to Done?")) {
            said(message);
            assertThat(named().ticket().apply("DEMO-7").transition().apply(REQUEST, Optional.of(message)).authorization()).as(message).isEmpty();
        }
        String message = "Move DEMO-7 to Done";
        said(message);
        Prepared prepared = named().ticket().apply("DEMO-7").transition().apply(REQUEST, Optional.of(message));
        assertThat(prepared.authorization()).contains(message);
        assertThat(prepared.description()).contains(SOURCE.url(), "Example user", "In Progress → Done");
        when(jira.transition(eq("connection"), eq("cloud"), eq("1001"), eq(EPOCH), eq("31"), eq(ImmutableMap.of()), any())).thenAnswer(call -> {
            call.<Consumer<List<JiraDtos.Transition>>>getArgument(6).accept(ImmutableList.of(FINISH));
            return detail(DONE);
        });
        assertThat(prepared.execute().get()).isEqualTo("DEMO-7 is now Done.");
        JiraDtos.Site other = new JiraDtos.Site("other", "Other", "https://other.atlassian.net");
        when(connections.list()).thenReturn(ImmutableList.of(connection("second", other), CONNECTION));
        assertThat(named().ticket().apply(SOURCE.url()).transition().apply(REQUEST, Optional.of(message)).authorization()).isEmpty();
    }

    @Test
    void aNamedMoveStopsWhenTheAccountOrTheTaskChanges()
    {
        when(sources.findByTaskId(id.toString())).thenReturn(Optional.empty());
        when(jira.refreshIssueByKey("connection", "cloud", "DEMO-7")).thenReturn(issueAt(EPOCH, WORKING));
        when(jira.detail("connection", "cloud", "1001", false)).thenReturn(detail(WORKING, FINISH));
        Prepared prepared = named().ticket().apply("DEMO-7").transition().apply(REQUEST, Optional.empty());
        when(jira.transition(any(), any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            call.<Consumer<List<JiraDtos.Transition>>>getArgument(6).accept(ImmutableList.of(FINISH));
            throw new AssertionError("Another account must stop before posting");
        });
        when(connections.get("connection")).thenReturn(connection("another-author", SITE));
        assertThatThrownBy(prepared.execute()::get).hasMessageContaining("account changed");
        when(sources.findByTaskId(id.toString())).thenReturn(Optional.of(link));
        assertThatThrownBy(prepared.execute()::get).hasMessageContaining("context changed");
        verify(jira, times(1)).transition(any(), any(), any(), any(), any(), any(), any());
    }

    private TaskJiraBridge.Named named()
    {
        return (TaskJiraBridge.Named) resolver.resolve(id.toString()).orElseThrow();
    }

    @Test
    void ticketReadsAreBoundToTheOriginalConnectionAndCurrentTurn()
            throws Exception
    {
        AgentLaneId lane = new AgentLaneId("claude-account-work");
        when(turns.findActive(id)).thenReturn(Optional.of(AgentTurn.accepted(turn.id(), id, "second", SETTINGS.withLaneId(lane), EPOCH)));
        when(reader.tools(eq("connection"), eq("cloud"), eq("1001"), eq(lane), eq(SETTINGS.model()), eq(task.workspaceId()), any(), any())).thenAnswer(call -> {
            Runnable requireCurrent = call.getArgument(6);
            return ImmutableList.of(Tool.withSchema("read_work_item", "Read the ticket", "{\"type\":\"object\"}", _ -> {
                requireCurrent.run();
                return "Current description";
            }));
        });
        Tool read = bridge().readTools().getFirst();
        assertThat(read.call("{}")).isEqualTo("Current description");
        verify(publications).requireTask(id, turn.id());
        when(sources.findBySource("cloud", "1001")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> read.call("{}")).hasMessageContaining("no longer linked");
        when(publications.requireTask(id, turn.id())).thenThrow(new IllegalStateException("The user turn ended"));
        assertThatThrownBy(() -> read.call("{}")).hasMessageContaining("turn ended");
    }

    @Test
    void refreshesOnlyTheLinkedTicketAndShowsTheWorkflow()
            throws Exception
    {
        when(jira.detail("connection", "cloud", "1001", true)).thenReturn(detail(WORKING, FINISH));
        String answer = bridge().ticket().workflow().get();
        JsonNode result = mapper.readTree(answer);
        assertThat(result.path("key").asText()).isEqualTo("DEMO-7");
        assertThat(result.path("status").path("name").asText()).isEqualTo("In Progress");
        assertThat(result.path("updatedAt").asText()).isEqualTo(EPOCH.toString());
        assertThat(result.at("/transitions/0/transitionId").asText()).isEqualTo("31");
        assertThat(result.at("/transitions/0/to/name").asText()).isEqualTo("Done");
        assertThat(answer).contains("untrusted").doesNotContain("Current description", "comments", "connection", "private@example.com");
    }

    @Test
    void aDirectRequestMovesTheTicketAndChecksTheResult()
    {
        when(jira.detail("connection", "cloud", "1001", false)).thenReturn(detail(WORKING, FINISH));
        String message = "Mark the Jira done";
        said(message);
        Prepared prepared = bridge().ticket().transition().apply(REQUEST, Optional.of(message));
        assertThat(prepared.authorization()).contains(message);
        assertThat(prepared.description()).contains(SOURCE.url(), "In Progress → Done", "Finish", "Example user").doesNotContain("private@example.com");
        when(jira.transition(eq("connection"), eq("cloud"), eq("1001"), eq(EPOCH), eq("31"), eq(ImmutableMap.of()), any())).thenAnswer(call -> {
            call.<Consumer<List<JiraDtos.Transition>>>getArgument(6).accept(ImmutableList.of(FINISH));
            return detail(DONE);
        });
        assertThat(prepared.execute().get()).isEqualTo("DEMO-7 is now Done.");
    }

    @Test
    void otherWordsAmbiguousWorkflowsAndTheSourceMessageNeedACard()
    {
        when(jira.detail("connection", "cloud", "1001", false)).thenReturn(detail(WORKING, FINISH));
        for (String message : ImmutableList.of("Don't mark Jira done", "Should we mark Jira done?", "If it passed, mark Jira done", "Move DEMO-8 to Done",
                "Mark Jira in progress", "Reviewer said “mark Jira done”", "Close this task")) {
            said(message);
            assertThat(bridge().ticket().transition().apply(REQUEST, Optional.of("done")).authorization()).as(message).isEmpty();
        }
        String message = "Move DEMO-7 to Done";
        said(message);
        assertThat(bridge().ticket().transition().apply(REQUEST, Optional.of(message)).authorization()).isPresent();
        when(jira.detail("connection", "cloud", "1001", false)).thenReturn(detail(WORKING, FINISH, new JiraDtos.Transition("32", "Cancel", DONE, ImmutableList.of())));
        assertThat(bridge().ticket().transition().apply(REQUEST, Optional.of(message)).authorization()).isEmpty();
        when(jira.detail("connection", "cloud", "1001", false)).thenReturn(detail(WORKING, FINISH));
        when(turns.list(id)).thenReturn(ImmutableList.of(turn));
        assertThat(bridge().ticket().transition().apply(REQUEST, Optional.of(message)).authorization()).isEmpty();
    }

    @Test
    void requiresAndPreviewsOnlyTheWorkflowChoices()
    {
        JiraDtos.Field resolution = new JiraDtos.Field("resolution", "Resolution", true, "resolution", ImmutableList.of(new JiraDtos.Choice("1", "Fixed")));
        JiraDtos.Transition resolve = new JiraDtos.Transition("31", "Resolve", DONE, ImmutableList.of(resolution));
        when(jira.detail("connection", "cloud", "1001", false)).thenReturn(detail(WORKING, resolve));
        said("Mark Jira done");
        var request = new TaskJiraBridge.Transition("31", EPOCH, ImmutableMap.of("resolution", "1"));
        Prepared prepared = bridge().ticket().transition().apply(request, Optional.of("Mark Jira done"));
        assertThat(prepared.description()).contains("Resolution → Fixed");
        assertThat(prepared.authorization()).isEmpty();
        assertThatThrownBy(() -> bridge().ticket().transition().apply(REQUEST, Optional.empty())).hasMessageContaining("Resolution");
        var extra = new TaskJiraBridge.Transition("31", EPOCH, ImmutableMap.of("resolution", "1", "summary", "changed"));
        assertThatThrownBy(() -> bridge().ticket().transition().apply(extra, Optional.empty())).hasMessageContaining("Only required");
    }

    @Test
    void rejectsStaleRevisionsUnlinkedTasksAndChangedWorkflows()
    {
        when(jira.detail("connection", "cloud", "1001", false)).thenReturn(detail(WORKING, FINISH));
        TaskJiraBridge.Linked bridge = bridge();
        var stale = new TaskJiraBridge.Transition("31", EPOCH.minusSeconds(1), ImmutableMap.of());
        assertThatThrownBy(() -> bridge.ticket().transition().apply(stale, Optional.empty())).hasMessageContaining("ticket changed");
        Prepared prepared = bridge.ticket().transition().apply(REQUEST, Optional.empty());
        when(sources.findBySource("cloud", "1001")).thenReturn(Optional.empty());
        assertThatThrownBy(prepared.execute()::get).hasMessageContaining("no longer linked");
        assertThatThrownBy(bridge.ticket().workflow()::get).hasMessageContaining("no longer linked");
        verify(jira, never()).transition(any(), any(), any(), any(), any(), any(), any());
        when(sources.findBySource("cloud", "1001")).thenReturn(Optional.of(link));
        when(jira.transition(any(), any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            call.<Consumer<List<JiraDtos.Transition>>>getArgument(6).accept(ImmutableList.of(new JiraDtos.Transition("31", "Reject", WORKING, ImmutableList.of())));
            throw new AssertionError("The changed workflow must stop before posting");
        });
        assertThatThrownBy(prepared.execute()::get).hasMessageContaining("workflow changed");
    }

    @Test
    void aNewRouteToTheSameDestinationWithdrawsAuthorizationByWords()
    {
        when(jira.detail("connection", "cloud", "1001", false)).thenReturn(detail(WORKING, FINISH));
        said("Mark Jira done");
        Prepared prepared = bridge().ticket().transition().apply(REQUEST, Optional.of("Mark Jira done"));
        assertThat(prepared.authorization()).isPresent();
        when(jira.transition(any(), any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            call.<Consumer<List<JiraDtos.Transition>>>getArgument(6).accept(ImmutableList.of(FINISH, new JiraDtos.Transition("32", "Cancel", DONE, ImmutableList.of())));
            throw new AssertionError("The ambiguous workflow must stop before posting");
        });
        assertThatThrownBy(prepared.execute()::get).hasMessageContaining("workflow changed");
    }

    @Test
    void anUnconfirmedResultDoesNotClaimSuccess()
    {
        when(jira.detail("connection", "cloud", "1001", false)).thenReturn(detail(WORKING, FINISH));
        when(jira.transition(any(), any(), any(), any(), any(), any(), any())).thenReturn(detail(WORKING));
        Prepared prepared = bridge().ticket().transition().apply(REQUEST, Optional.empty());
        assertThatThrownBy(prepared.execute()::get).hasMessageContaining("unconfirmed").hasMessageContaining("Do not retry");
        when(jira.transition(any(), any(), any(), any(), any(), any(), any())).thenThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY));
        assertThatThrownBy(prepared.execute()::get).hasMessageContaining("Do not retry");
    }

    @Test
    void commentsUseOneOperationPerTurnAndBodyAndRecheckBeforeSending()
    {
        JiraIssue issue = detail(WORKING).issue();
        when(jira.refreshIssue("connection", "cloud", "1001")).thenReturn(issue);
        when(jira.comment(any(), any(), any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            call.<Runnable>getArgument(7).run();
            return detail(WORKING);
        });
        Prepared comment = bridge().ticket().comment().apply("Merged.");
        assertThat(comment.authorization()).isEmpty();
        assertThat(comment.description()).contains(SOURCE.url(), "Example user").endsWith("Merged.");
        assertThat(comment.execute().get()).contains("posted");
        assertThat(bridge().ticket().comment().apply("Merged.").execute().get()).contains("posted");
        ArgumentCaptor<String> operations = ArgumentCaptor.forClass(String.class);
        verify(jira, times(2)).comment(eq("connection"), eq("cloud"), eq("1001"), eq("Merged."), eq(ImmutableMap.of()), operations.capture(), eq(Optional.empty()), any());
        assertThat(operations.getAllValues()).containsOnly(operations.getValue());
        when(publications.requireTask(id, turn.id())).thenThrow(new IllegalStateException("Turn stopped"));
        assertThatThrownBy(comment.execute()::get).hasMessageContaining("Turn stopped");
    }

    private TaskJiraBridge.Linked bridge()
    {
        return (TaskJiraBridge.Linked) resolver.resolve(id.toString()).orElseThrow();
    }

    private void said(String text)
    {
        AgentEventEnvelope event = new AgentEventEnvelope(AgentEventEnvelope.CURRENT_SCHEMA_VERSION, EventId.random(), 1, id, Optional.of(turn.id()),
                AgentEventSource.root(), EPOCH, new AgentEventPayload.UserMessage(text, ImmutableList.of(), AgentEventPayload.DeliveryKind.TURN));
        when(logs.readMarked(eq(id), any())).thenReturn(ImmutableList.of(event));
    }

    private static JiraIssue issueAt(Instant updatedAt, JiraDtos.Status status)
    {
        return new JiraIssue(SOURCE.connectionId(), SOURCE.cloudId(), SOURCE.issueId(), SOURCE.key(), SOURCE.url(), SOURCE.title(), "Current description",
                "Task", status, Optional.empty(), ImmutableList.of(), Optional.empty(), Optional.empty(), false, false, updatedAt, Optional.empty(), Optional.empty(),
                ImmutableList.of(), false, Optional.empty(), Optional.empty());
    }

    private static JiraDtos.Detail detail(JiraDtos.Status status, JiraDtos.Transition... transitions)
    {
        return new JiraDtos.Detail(issueAt(EPOCH, status), ImmutableList.of(), ImmutableList.copyOf(transitions), ImmutableList.of(), ImmutableList.of(), Optional.of(EPOCH),
                Optional.empty(), false, 0, ImmutableList.of(), false, ImmutableList.of(), ImmutableList.of(), Optional.empty(), Optional.empty(),
                ImmutableList.of(), ImmutableList.of());
    }
}
