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
package io.github.shiftinglabs.shifting.app.memory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.codej.Tool;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.SessionTools;
import io.github.shiftinglabs.shifting.agent.spi.TaskTools;
import io.github.shiftinglabs.shifting.app.review.ReviewToolAssignment;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRelationships;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.memory.Memory;
import io.github.shiftinglabs.shifting.core.memory.MemoryReport;
import io.github.shiftinglabs.shifting.core.memory.MemorySource;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.attended;
import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.tools;
import static io.github.shiftinglabs.shifting.app.memory.MemoryFixtures.NOW;
import static io.github.shiftinglabs.shifting.app.memory.MemoryFixtures.rule;
import static io.github.shiftinglabs.shifting.app.review.ReviewTestData.pullRequestReview;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestMemoryTools
{
    private final ObjectMapper mapper = new ObjectMapper();
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final AgentReviewStore reviews = mock(AgentReviewStore.class);
    private final InMemoryMemoryStore store = new InMemoryMemoryStore();
    private final MemoryService memories = new MemoryService(store, new InMemoryAppSettingsStore(), mapper, Clock.fixed(NOW, ZoneOffset.UTC));
    private final WorkspaceRelationships relationships = mock(WorkspaceRelationships.class);
    private final MemorySources sources = mock(MemorySources.class);
    private final ReviewToolAssignment assignments = mock(ReviewToolAssignment.class);
    private final ObjectProvider<MemoryAccess> access = mock();
    private final MemoryAccess allowed = mock(MemoryAccess.class);
    private final MemoryTools feature = new MemoryTools(tasks, reviews, memories, sources, mapper, relationships, assignments, access);

    @BeforeEach
    void setUp()
            throws Exception
    {
        when(access.getObject()).thenReturn(allowed);
        when(allowed.seen(anyString(), any())).thenAnswer(call -> Optional.of(call.getArgument(1)));
    }

    @Test
    void offersTheToolToDevelopmentTasksAndReviewsWithMemoryOnEvenBeforeAnythingIsRemembered()
            throws Exception
    {
        AgentTask development = task(true, "workspace");
        assertThat(feature.offer(attended(development.id().toString()))).isPresent();

        store.save(rule("m1", "workspace", "Keep refactors and behavior changes in separate commits.", ImmutableList.of()));
        assertThat(feature.offer(attended(development.id().toString()))).isPresent();

        AgentTask specCheck = task(false, "workspace");
        assertThat(feature.offer(attended(specCheck.id().toString()))).isEmpty();

        AgentTask review = task(false, "workspace");
        when(reviews.findReviewByTask(review.id().toString()))
                .thenReturn(Optional.of(pullRequestReview("review", "workspace", "owner/repository", 1, review.id().toString(), NOW)));
        assertThat(feature.offer(attended(review.id().toString()))).isPresent();

        AgentTask elsewhere = task(true, "other");
        memories.saveSwitches("other", new MemorySwitches(true, false));
        assertThat(feature.offer(attended(elsewhere.id().toString()))).isEmpty();

        when(tasks.find(development.id())).thenReturn(Optional.of(development.fail("Failed", NOW, NOW.plus(Duration.ofDays(7)))));
        assertThat(feature.offer(attended(development.id().toString()))).isEmpty();
        assertThat(feature.offer(attended(TaskId.random().toString()))).isEmpty();
    }

    @Test
    void theWorkspaceSwitchesWithdrawTheTool()
            throws Exception
    {
        store.save(rule("m1", "workspace", "Keep refactors and behavior changes in separate commits.", ImmutableList.of()));
        AgentTask development = task(true, "workspace");
        AgentTask review = task(false, "workspace");
        when(reviews.findReviewByTask(review.id().toString()))
                .thenReturn(Optional.of(pullRequestReview("review", "workspace", "owner/repository", 1, review.id().toString(), NOW)));

        memories.saveSwitches("workspace", new MemorySwitches(true, false));
        assertThat(feature.offer(attended(development.id().toString()))).isEmpty();
        assertThat(feature.offer(attended(review.id().toString()))).isPresent();

        memories.saveSwitches("workspace", new MemorySwitches(false, true));
        assertThat(feature.offer(attended(development.id().toString()))).isPresent();
        assertThat(feature.offer(attended(review.id().toString()))).isEmpty();
    }

    @Test
    void searchesByPathAndTextReadsSourcesAndReportsWithoutEditing()
            throws Exception
    {
        store.save(rule("m1", "workspace", "Keep refactors and behavior changes in separate commits.", ImmutableList.of()));
        store.save(rule("m2", "workspace", "Adding connector table properties", "Document every new table property on the connector's page.",
                ImmutableList.of("plugin/"), 31201, 30877));
        store.save(rule("m3", "workspace", "Leave cleanup of unfinished output to abort().", ImmutableList.of("plugin/storage/")));
        store.save(rule("m4", "workspace", "Catalog rule", ImmutableList.of("plugin/catalog/")));
        store.save(rule("m5", "other", "Another workspace", ImmutableList.of()));
        AgentTask task = task(true, "workspace");
        Map<String, Tool> tools = tools(feature, attended(task.id().toString()));

        JsonNode byPath = call(tools, "{\"action\":\"SEARCH\",\"path\":\"plugin/storage/src/main/java/TableWriter.java\"}");
        assertThat(byPath.path("memories").findValuesAsText("id")).containsExactly("m3", "m2", "m1");
        assertThat(byPath.path("memories").get(1).path("source").asText()).isEqualTo("PR #31201 @alice · 2 PRs");
        assertThat(byPath.path("memories").get(1).path("title").asText()).isEqualTo("Adding connector table properties");
        assertThat(byPath.path("memories").findValues("text")).isEmpty();
        assertThat(byPath.path("memories").findValues("sources")).isEmpty();
        assertThat(byPath.path("memories").get(2).path("scope").asText()).isEqualTo("repository");
        assertThat(byPath.path("activityLine").asText()).isEqualTo("Searched memory in plugin/storage/src/main/java/TableWriter.java · 3 memories");

        JsonNode byDirectory = call(tools, "{\"action\":\"SEARCH\",\"path\":\"plugin\",\"query\":\"RULE\"}");
        assertThat(byDirectory.path("memories").findValuesAsText("id")).containsExactly("m4");

        JsonNode read = call(tools, "{\"action\":\"READ\",\"id\":\"m2\"}");
        assertThat(read.path("sources").findValuesAsText("quote")).containsExactly("Please document the new property.", "Please document the new property.");
        assertThat(read.path("sources").get(1).path("pullRequest").asInt()).isEqualTo(30877);
        assertThat(read.path("title").asText()).isEqualTo("Adding connector table properties");
        assertThat(read.path("text").asText()).isEqualTo("Document every new table property on the connector's page.");
        assertThat(read.path("activityLine").asText()).isEqualTo("Read memory m2");
        assertThat(call(tools, "{\"action\":\"SEARCH\",\"query\":\"document\"}").path("memories").findValuesAsText("id")).containsExactly("m2");

        JsonNode reported = call(tools, "{\"action\":\"REPORT\",\"id\":\"m3\",\"reason\":\"The writer now encodes partition values\",\"quote\":\"path(partition)\"}");
        assertThat(reported.path("activityLine").asText()).isEqualTo("Reported memory m3 as wrong");
        assertThat(store.find("m3").orElseThrow().reports()).singleElement()
                .satisfies(report -> assertThat(report.taskId()).isEqualTo(task.id().toString()));
        assertThat(store.find("m3").orElseThrow().text()).isEqualTo("Leave cleanup of unfinished output to abort().");
        assertThat(call(tools, "{\"action\":\"SEARCH\",\"query\":\"abort\"}").path("memories").get(0).path("flag").asText())
                .isEqualTo("reported wrong: The writer now encodes partition values");

        assertThatThrownBy(() -> raw(tools, "{\"action\":\"READ\",\"id\":\"m5\"}")).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Memory m5 is not in this workspace");
        assertThatThrownBy(() -> raw(tools, "{\"action\":\"EDIT\",\"id\":\"m1\"}")).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("repository_memory takes only SEARCH or READ");
        assertThatThrownBy(() -> raw(tools, "{\"action\":\"REPORT\",\"id\":\"m1\"}")).hasMessage("REPORT needs a reason");
    }

    @Test
    void aReplaySearchesAndReadsOnlyWhatItCouldHaveKnownAndReportsNothing()
            throws Exception
    {
        store.save(rule("m1", "workspace", "Rule from an earlier pull request.", ImmutableList.of(), 30000));
        store.save(rule("m2", "workspace", "Rule from the replayed pull request.", ImmutableList.of(), 31188));
        store.save(rule("m3", "workspace", "Rule reported after the first review.", ImmutableList.of(), 30001)
                .reported(new MemoryReport("The replayed pull request asks otherwise", "", "task", NOW.plusSeconds(7200))));
        AgentTask replay = task(false, "workspace");
        when(reviews.findReviewByTask(replay.id().toString())).thenReturn(Optional.of(replay(replay, false)));
        assertThat(feature.offer(attended(replay.id().toString()))).isEmpty();

        when(reviews.findReviewByTask(replay.id().toString())).thenReturn(Optional.of(replay(replay, true)));
        memories.saveSwitches("workspace", new MemorySwitches(false, false));
        Map<String, Tool> tools = tools(feature, attended(replay.id().toString()));
        JsonNode found = call(tools, "{\"action\":\"SEARCH\",\"query\":\"rule\"}").path("memories");
        assertThat(found.findValuesAsText("id")).containsExactlyInAnyOrder("m1", "m3");
        // A report written after the first review is left out: it could name the replayed pull request's answer.
        assertThat(found.findValues("flag")).isEmpty();
        assertThat(call(tools, "{\"action\":\"READ\",\"id\":\"m1\"}").path("id").asText()).isEqualTo("m1");
        assertThat(call(tools, "{\"action\":\"READ\",\"id\":\"m3\"}").path("reports")).isEmpty();
        assertThatThrownBy(() -> raw(tools, "{\"action\":\"READ\",\"id\":\"m2\"}")).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Memory m2 is not in this workspace");
        assertThatThrownBy(() -> raw(tools, "{\"action\":\"REPORT\",\"id\":\"m1\",\"reason\":\"Old\"}"))
                .hasMessage("A replay reviews past code and cannot report memories");
        assertThatThrownBy(() -> raw(tools, "{\"action\":\"REMEMBER\",\"kind\":\"RULE\",\"text\":\"Rule\"}"))
                .hasMessage("A replay reviews past code and cannot remember anything");
        assertThat(store.find("m1").orElseThrow().reports()).isEmpty();
    }

    @Test
    void remembersRulesOnTheUsersWordsAndRecipesOnPassingCommandsAndUndoesThem()
            throws Exception
    {
        AgentTask task = task(true, "workspace");
        TurnId turn = TurnId.random();
        when(assignments.capture(task.id().toString())).thenReturn(Optional.of(turn));
        MemorySource words = MemorySource.user("Keep refactors in their own commits.", NOW,
                new MemorySource.UserPart(MemorySource.Where.TASK_MESSAGE, task.id().toString(), "event-1"));
        when(sources.userWords(task, turn, Optional.of("Keep refactors in their own commits."))).thenReturn(words);
        MemorySource command = MemorySource.command("./mvnw -pl core test", NOW,
                new MemorySource.CommandPart(task.id().toString(), turn.toString(), "./mvnw -pl core test", ".", "a".repeat(40)));
        when(sources.passingCommand(task, turn, "./mvnw -pl core test", "Run the core tests with `./mvnw -pl core test`.")).thenReturn(command);
        store.save(new Memory("m9", "workspace", Memory.Kind.RULE, "Own rule", "The user's own rule.", ImmutableList.of(), ImmutableList.of(words), Memory.Origin.USER_EDIT,
                1, Optional.empty(), 0, 0, ImmutableList.of(), NOW, NOW));
        Map<String, Tool> tools = tools(feature, attended(task.id().toString()));

        assertThatThrownBy(() -> raw(tools, "{\"action\":\"REMEMBER\",\"kind\":\"RULE\",\"text\":\"Keep refactors in their own commits.\","
                + "\"quote\":\"Keep refactors in their own commits.\"}")).hasMessage("REMEMBER needs a title: the situation it covers, in at most 80 characters");
        JsonNode rule = call(tools, "{\"action\":\"REMEMBER\",\"kind\":\"RULE\",\"title\":\"Refactor commits\",\"text\":\"Keep refactors\\nin their own commits.\","
                + "\"quote\":\"Keep refactors in their own commits.\"}");
        String ruleId = rule.path("id").asText();
        assertThat(rule.path("activityLine").asText()).isEqualTo("Remembered " + ruleId + " · Refactor commits");
        Memory saved = store.find(ruleId).orElseThrow();
        assertThat(saved.sources()).containsExactly(words);
        assertThat(saved.origin()).isEqualTo(new Memory.Origin(false, "Remembered in a task", Optional.of(task.id().toString())));

        JsonNode recipe = call(tools, "{\"action\":\"REMEMBER\",\"kind\":\"RECIPE\",\"title\":\"Core tests\",\"text\":\"Run the core tests with `./mvnw -pl core test`.\","
                + "\"command\":\"./mvnw -pl core test\",\"scope\":[\"core/\"]}");
        Memory remembered = store.find(recipe.path("id").asText()).orElseThrow();
        assertThat(remembered.kind()).isEqualTo(Memory.Kind.RECIPE);
        assertThat(remembered.scope()).containsExactly("core/");
        assertThat(remembered.sources()).containsExactly(command);

        JsonNode updated = call(tools, "{\"action\":\"REMEMBER\",\"id\":\"" + ruleId + "\",\"kind\":\"RULE\",\"title\":\"Refactors and behavior changes\","
                + "\"text\":\"Keep refactors and behavior changes in separate commits.\",\"quote\":\"Keep refactors in their own commits.\"}");
        assertThat(updated.path("activityLine").asText()).isEqualTo("Updated " + ruleId + " · Refactors and behavior changes");
        assertThat(store.find(ruleId).orElseThrow().previous()).map(Memory.Previous::title).contains("Refactor commits");
        assertThat(store.find(ruleId).orElseThrow().origin().taskId()).contains(task.id().toString());
        assertThat(store.find(ruleId).orElseThrow().previous()).map(Memory.Previous::text).contains("Keep refactors in their own commits.");
        // The new words may keep some of the old ones.
        verify(allowed).told(task.id(), "workspace", saved);
        assertThatThrownBy(() -> raw(tools, "{\"action\":\"REMEMBER\",\"id\":\"" + ruleId + "\",\"kind\":\"RECIPE\",\"title\":\"x\",\"text\":\"x\","
                + "\"command\":\"./mvnw -pl core test\"}")).hasMessage("Memory " + ruleId + " is a RULE; remember a RECIPE as a new memory");
        assertThatThrownBy(() -> raw(tools, "{\"action\":\"REMEMBER\",\"id\":\"m9\",\"kind\":\"RULE\",\"title\":\"x\",\"text\":\"x\","
                + "\"quote\":\"Keep refactors in their own commits.\"}"))
                .hasMessageContaining("Memory m9 is the user's; agents never change it");
        assertThatThrownBy(() -> raw(tools, "{\"action\":\"REMEMBER\",\"kind\":\"RECIPE\",\"title\":\"x\",\"text\":\"x\"}"))
                .hasMessage("A RECIPE needs the command that passed");
        assertThatThrownBy(() -> raw(tools, "{\"action\":\"REMEMBER\",\"kind\":\"SPEC\",\"text\":\"x\"}")).hasMessage("kind must be RULE or RECIPE");

        memories.undoRemember("workspace", ruleId);
        assertThat(store.find(ruleId).orElseThrow().text()).isEqualTo("Keep refactors in their own commits.");
        assertThat(store.find(ruleId).orElseThrow().origin().user()).isTrue();
        assertThatThrownBy(() -> memories.undoRemember("workspace", ruleId)).hasMessageContaining("is yours now");
        memories.undoRemember("workspace", remembered.id());
        assertThat(store.find(remembered.id())).isEmpty();
        assertThat(memories.undoDelete("workspace", remembered.id()).id()).isEqualTo(remembered.id());
    }

    @Test
    void pagesSearchResults()
            throws Exception
    {
        for (int number = 1; number <= 25; number++) {
            store.save(rule("m" + number, "workspace", "Situation " + number, "Full rule " + number, ImmutableList.of("plugin/")));
        }
        Map<String, Tool> tools = tools(feature, attended(task(true, "workspace").id().toString()));
        JsonNode second = call(tools, "{\"action\":\"SEARCH\",\"path\":\"plugin/\",\"page\":2}");
        assertThat(second.path("memories")).hasSize(5);
        assertThat(second.path("memories").findValuesAsText("title")).allMatch(title -> title.startsWith("Situation "));
        assertThat(second.path("memories").findValues("text")).isEmpty();
        assertThat(second.path("pages").asInt()).isEqualTo(2);
        assertThat(second.path("total").asInt()).isEqualTo(25);
    }

    @Test
    void aMemoryFromSomethingThatTheRepositoryMayNotHaveReadsAsMissing()
            throws Exception
    {
        store.save(rule("m1", "workspace", "Uploads stop at 10 MB", ImmutableList.of()));
        store.save(rule("m2", "workspace", "Uploads go through the proxy", ImmutableList.of()));
        when(allowed.seen(eq("workspace"), argThat(memory -> memory.id().equals("m1")))).thenReturn(Optional.empty());
        AgentTask task = task(true, "workspace");
        when(assignments.capture(task.id().toString())).thenReturn(Optional.of(TurnId.random()));
        Map<String, Tool> tools = tools(feature, attended(task.id().toString()));

        JsonNode found = call(tools, "{\"action\":\"SEARCH\",\"query\":\"uploads\"}");
        assertThat(found.path("total").asInt()).isEqualTo(1);
        assertThat(found.path("memories").get(0).path("id").asText()).isEqualTo("m2");
        assertThatThrownBy(() -> call(tools, "{\"action\":\"READ\",\"id\":\"m1\"}")).hasMessageContaining("Memory m1 is not in this workspace");
        assertThatThrownBy(() -> call(tools, "{\"action\":\"REMEMBER\",\"id\":\"m1\",\"kind\":\"RULE\",\"title\":\"x\",\"text\":\"x\",\"quote\":\"Keep refactors\"}"))
                .hasMessageContaining("Memory m1 is not in this workspace");
        verify(allowed, never()).told(any(), any(), any());
        call(tools, "{\"action\":\"READ\",\"id\":\"m2\"}");
        verify(allowed).told(any(), any(), argThat(memory -> memory.id().equals("m2")));

        // A search tells why a memory was reported wrong, which may be more than its title.
        Memory reported = rule("m3", "workspace", "Uploads retry once", ImmutableList.of())
                .withReports(ImmutableList.of(new MemoryReport("The ticket says twice", "", TaskId.random().toString(), Instant.EPOCH)));
        store.save(reported);
        assertThat(call(tools, "{\"action\":\"SEARCH\",\"query\":\"uploads\"}").toString()).contains("The ticket says twice");
        verify(allowed).listed(task.id(), "workspace", reported);
    }

    @Test
    void readsAllRelatedMemoryWithoutOwnMemoriesAndRechecksEachCall()
            throws Exception
    {
        Workspace destination = new Workspace("warehouse", "Warehouse", 2, RepoRef.of("upstream", "repository"), Optional.empty(), Optional.empty(),
                2, RepoRef.of("upstream", "repository"), Workspace.Topology.DIRECT, "main", "https://github.com/upstream/repository.git",
                Optional.empty(), Optional.empty(), "/managed/warehouse", Optional.empty(), Optional.empty(), 0, Instant.EPOCH, Instant.EPOCH,
                HostingServer.GITHUB_COM);
        when(relationships.requireReadable("workspace", "warehouse")).thenReturn(destination);
        for (int number = 1; number <= 25; number++) {
            store.save(rule("m" + number, "warehouse", "Rule " + number, ImmutableList.of()));
        }
        AgentTask task = task(true, "workspace");
        Map<String, Tool> tools = tools(feature, attended(task.id().toString()));
        JsonNode page = call(tools, "{\"action\":\"SEARCH\",\"workspaceId\":\"warehouse\",\"page\":2}");
        assertThat(page.path("memories")).hasSize(5);
        assertThat(page.path("workspaceId").asText()).isEqualTo("warehouse");
        assertThat(page.path("repository").asText()).isEqualTo("upstream/repository");
        assertThat(page.path("memories").get(0).path("version").asInt()).isEqualTo(1);
        JsonNode memory = call(tools, "{\"action\":\"READ\",\"workspaceId\":\"warehouse\",\"id\":\"m1\"}");
        assertThat(memory.path("sources").isArray()).isTrue();
        assertThat(memory.path("version").asInt()).isEqualTo(1);
        assertThatThrownBy(() -> call(tools, "{\"action\":\"REPORT\",\"workspaceId\":\"warehouse\",\"id\":\"m1\",\"reason\":\"bad\"}"))
                .hasMessageContaining("Only SEARCH and READ");
        when(allowed.refusal(task, "warehouse")).thenReturn(Optional.of("upstream/repository is private"));
        assertThatThrownBy(() -> call(tools, "{\"action\":\"READ\",\"workspaceId\":\"warehouse\",\"id\":\"m1\"}")).hasMessage("upstream/repository is private");
        when(allowed.refusal(task, "warehouse")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> call(tools, "{\"action\":\"REMEMBER\",\"workspaceId\":\"warehouse\",\"kind\":\"RULE\",\"text\":\"Keep private\"}"))
                .hasMessageContaining("Only SEARCH and READ");
        assertThat(memories.list("workspace")).isEmpty();
        memories.saveSwitches("warehouse", new MemorySwitches(true, false));
        assertThatThrownBy(() -> call(tools, "{\"action\":\"SEARCH\",\"workspaceId\":\"warehouse\"}"))
                .hasMessageContaining("Related workspace memory is disabled");
        assertThat(feature.offer(attended(task.id().toString()))).isPresent(); // Local REMEMBER remains available.
        memories.saveSwitches("warehouse", new MemorySwitches(true, true));
        when(relationships.requireReadable("workspace", "warehouse")).thenThrow(new IllegalArgumentException("Related workspace is unavailable"));
        assertThatThrownBy(() -> call(tools, "{\"action\":\"SEARCH\",\"workspaceId\":\"warehouse\"}"))
                .hasMessageContaining("unavailable");
        when(tasks.find(task.id())).thenReturn(Optional.of(task.fail("Failed", NOW, NOW.plus(Duration.ofDays(7)))));
        assertThatThrownBy(() -> call(tools, "{\"action\":\"SEARCH\"}")).hasMessage("Repository memory is no longer available");
    }

    private static AgentReview replay(AgentTask task, boolean memory)
    {
        return new AgentReview("replay-review", "workspace", "owner/repository", OptionalInt.empty(), OptionalLong.empty(), task.id().toString(), Optional.empty(),
                AgentReview.State.OPEN, false, Optional.empty(), Optional.empty(), Optional.empty(), 0, NOW, NOW, Optional.empty(),
                Optional.of(new AgentReview.Replay("replay", 31188, memory, NOW.plusSeconds(3600))));
    }

    @Test
    void everyAgentReadsAndOnlyTheMainOneSaves()
            throws Exception
    {
        AgentTask task = task(true, "workspace");
        SessionTools offered = feature.offer(attended(task.id().toString())).orElseThrow();
        assertThat(offered.instructions()).contains("Before changing code in an area you don't know, search repository_memory");
        assertThat(offered.tools()).extracting(Tool::name).containsExactly("repository_memory", "repository_memory_save");
        assertThat(offered.tools()).extracting(Tool::subagents).containsExactly(true, false);
        assertThat(mapper.readTree(offered.tools().get(0).inputSchema()).at("/properties/action/enum").toString()).isEqualTo("[\"SEARCH\",\"READ\"]");
        assertThat(mapper.readTree(offered.tools().get(1).inputSchema()).at("/properties/action/enum").toString()).isEqualTo("[\"REPORT\",\"REMEMBER\"]");
        // Each tool keeps to its own actions, whatever the provider let through its schema.
        assertThatThrownBy(() -> offered.tools().get(0).call("{\"action\":\"REMEMBER\"}")).hasMessage("repository_memory takes only SEARCH or READ");
        assertThatThrownBy(() -> offered.tools().get(1).call("{\"action\":\"READ\"}")).hasMessage("repository_memory_save takes only REPORT or REMEMBER");

        // Every later task of the repository reads what is saved, so a task that holds something private saves nothing.
        TaskTools.Session open = attended(task.id().toString());
        TaskTools.Session closed = new TaskTools.Session(open.taskId(), open.scope().withPublicationProtected(true).withReviewSandboxedCommands(true), open.approvals());
        assertThat(tools(feature, closed)).containsOnlyKeys("repository_memory");

        memories.saveSwitches("workspace", new MemorySwitches(true, false));
        assertThatThrownBy(() -> offered.tools().get(0).call("{\"action\":\"SEARCH\"}")).hasMessage("Repository memory is no longer available");
    }

    /** Calls the tool this action belongs to. */
    private static String raw(Map<String, Tool> tools, String arguments)
            throws Exception
    {
        boolean saves = arguments.contains("\"REPORT\"") || arguments.contains("\"REMEMBER\"");
        return tools.get(saves ? "repository_memory_save" : "repository_memory").call(arguments);
    }

    private JsonNode call(Map<String, Tool> tools, String arguments)
            throws Exception
    {
        return mapper.readTree(raw(tools, arguments));
    }

    private AgentTask task(boolean interactive, String workspaceId)
    {
        AgentTask task = created(TaskId.random(), Optional.of(workspaceId), interactive, "Task", new AgentLaneId("codex"),
                new RepositoryIdentity("owner", "repository"), Path.of("/tmp/memory-worktree"),
                new AgentTaskDefaults(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Optional.empty(), Optional.empty()), NOW);
        when(tasks.find(task.id())).thenReturn(Optional.of(task));
        return task;
    }
}
