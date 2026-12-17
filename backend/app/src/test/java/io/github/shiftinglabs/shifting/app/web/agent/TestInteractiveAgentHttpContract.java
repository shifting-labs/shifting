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
package io.github.shiftinglabs.shifting.app.web.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentMetrics;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.AutomationLevel;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentAutomation;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentTurnOrigin;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.SentWords;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentSessionRef;
import io.github.shiftinglabs.shifting.agent.spi.AgentTurnFailureKind;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentQuestion;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultReport;
import io.github.shiftinglabs.shifting.agent.spi.ProviderTurnRef;
import io.github.shiftinglabs.shifting.app.agent.IssueSourceInput;
import io.github.shiftinglabs.shifting.app.agent.JiraSourceInput;
import io.github.shiftinglabs.shifting.app.web.DevelopmentAutomationDto;
import io.github.shiftinglabs.shifting.app.web.agent.InteractiveAgentHttpContract.BrowserNotes;
import io.github.shiftinglabs.shifting.core.domain.AssistantAsk;
import io.github.shiftinglabs.shifting.core.domain.AssistantItem;
import io.github.shiftinglabs.shifting.core.domain.AssistantPage;
import io.github.shiftinglabs.shifting.core.domain.HostedIssueSource;
import io.github.shiftinglabs.shifting.core.domain.JiraIssueSource;
import io.github.shiftinglabs.shifting.core.store.AssistantStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TestInteractiveAgentHttpContract
{
    private final ObjectMapper objectMapper = new ObjectMapper()
            .registerModule(new Jdk8Module())
            .registerModule(new JavaTimeModule());

    @TempDir
    private Path temporaryDirectory;

    @Test
    void derivesWorkflowDisplayHintsFromSavedTurnMetadata()
    {
        TaskId task = TaskId.random();
        String rebaseKey = "11111111-1111-1111-1111-111111111111:agent_turn:" + "a".repeat(40) + ":1";
        AgentTurn ordinary = AgentTurn.accepted(TurnId.random(), task, "user-key",
                new AgentTurnSettings(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Duration.ofMinutes(5),
                        ImmutableList.of(), Optional.empty(), Optional.empty()), Instant.EPOCH);
        assertThat(InteractiveAgentHttpContract.turn(ordinary).workflowRequest()).isEmpty();
        for (AgentPermissionPolicy policy : AgentPermissionPolicy.values()) {
            AgentTurnSettings settings = new AgentTurnSettings(Optional.empty(), Optional.empty(), policy, Duration.ofMinutes(5),
                    ImmutableList.of(), Optional.empty(), Optional.empty());
            AgentTurn rebase = AgentTurn.accepted(TurnId.random(), task, rebaseKey, settings, Instant.EPOCH);
            assertThat(InteractiveAgentHttpContract.turn(rebase).workflowRequest()).isEqualTo(switch (policy) {
                case AUTO -> Optional.empty();
                case CI_AUTOFIX -> Optional.of("REBASE");
                case CHERRY_PICK -> Optional.of("CHERRY_PICK");
            });
        }
        AgentTurn context = AgentTurn.accepted(TurnId.random(), task, "context-build:" + task + ":1", ordinary.settings().orElseThrow(), Instant.EPOCH);
        assertThat(InteractiveAgentHttpContract.turn(context).workflowRequest()).contains("CONTEXT_BUILD");
        AgentTurn answer = AgentTurn.accepted(TurnId.random(), task, AgentTurn.ASSISTANT_CONTINUATION_PREFIX + TurnId.random(), ordinary.settings().orElseThrow(),
                Instant.EPOCH);
        assertThat(InteractiveAgentHttpContract.turn(answer).workflowRequest()).contains("ASSISTANT_CONTINUATION");
        for (String key : ImmutableList.of("context-build:" + TaskId.random() + ":1", "context-build:" + task + ":not-a-sequence", rebaseKey)) {
            AgentTurn unrelated = AgentTurn.accepted(TurnId.random(), task, key, ordinary.settings().orElseThrow(), Instant.EPOCH);
            assertThat(InteractiveAgentHttpContract.turn(unrelated).workflowRequest()).isEmpty();
        }
    }

    @Test
    void projectsPlanAbsenceAndExplicitClearSeparately()
    {
        AgentTurn turn = AgentTurn.accepted(TurnId.random(), TaskId.random(), "plan",
                new AgentTurnSettings(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Duration.ofMinutes(5),
                        ImmutableList.of(), Optional.empty(), Optional.empty()), Instant.EPOCH);
        assertThat(objectMapper.valueToTree(InteractiveAgentHttpContract.turn(turn)).get("plan").isNull()).isTrue();
        AgentTurn planned = turn.withPlan(ImmutableList.of(new AgentEventPayload.PlanItem("Verify", AgentEventPayload.PlanItemState.IN_PROGRESS)));
        JsonNode plan = objectMapper.valueToTree(InteractiveAgentHttpContract.turn(planned)).path("plan");
        assertThat(plan.get(0).path("text").asText()).isEqualTo("Verify");
        assertThat(plan.get(0).path("state").asText()).isEqualTo("IN_PROGRESS");
        assertThat(objectMapper.valueToTree(InteractiveAgentHttpContract.turn(planned.withPlan(ImmutableList.of()))).path("plan").isEmpty()).isTrue();
    }

    @Test
    void createRequestCannotCarryRendererSelectedPathsOrAttachments()
            throws Exception
    {
        JsonNode request = objectMapper.valueToTree(new InteractiveAgentHttpContract.CreateTaskRequest(
                "11111111-1111-1111-1111-111111111111",
                "workspace-1",
                "Review the pull request",
                "codex",
                new InteractiveAgentHttpContract.TaskDefaults(Optional.of("gpt-5.6-codex"), Optional.of("high"), "AUTO", Optional.empty(), Optional.empty(), Optional.empty()),
                "create-key", Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()));

        assertThat(request.fieldNames()).toIterable()
                .containsExactlyInAnyOrder("taskId", "workspaceId", "message", "laneId", "defaults", "idempotencyKey", "developmentAutomation", "issueSource", "jiraSource",
                        "workItemId", "itemSettings", "browserNotes");
        assertThat(request.toString())
                .doesNotContain("worktree")
                .doesNotContain("repository")
                .doesNotContain("path")
                .doesNotContain("attachment");
    }

    @Test
    void exposesStructuredIssueRequestProvenanceWithoutAWrappedPrompt()
    {
        HostedIssueSource source = new HostedIssueSource("github.com", 70, "owner/repo", 7, "https://github.com/owner/repo/issues/7",
                "Fix selection", "Accepted Markdown description", Instant.parse("2026-09-16T00:00:00Z"));
        JsonNode json = objectMapper.valueToTree(new InteractiveAgentHttpContract.IssueSourceResponse(source, Optional.of("initial-turn"), "Implement using the existing model"));
        assertThat(json.path("title").asText()).isEqualTo("Fix selection");
        assertThat(json.path("initialTurnId").asText()).isEqualTo("initial-turn");
        assertThat(json.path("instructions").asText()).isEqualTo("Implement using the existing model");
        assertThat(json.has("source")).isFalse();
    }

    @Test
    void jiraProvenanceStaysDistinctAndRejectsAmbiguousLaunchSources()
    {
        JiraIssueSource source = new JiraIssueSource("connection", "cloud", "10001", "APP-7", "https://company.atlassian.net/browse/APP-7",
                "Jira title", "Accepted Jira body", Instant.EPOCH);
        JsonNode json = objectMapper.valueToTree(new InteractiveAgentHttpContract.JiraSourceResponse(source, Optional.of("first-turn"), "User instruction"));
        assertThat(json.path("issueId").asText()).isEqualTo("10001");
        assertThat(json.path("key").asText()).isEqualTo("APP-7");
        assertThat(json.path("instructions").asText()).isEqualTo("User instruction");
        assertThat(json.path("initialTurnId").asText()).isEqualTo("first-turn");
        assertThat(json.has("source")).isFalse();
        assertThat(json.has("repo")).isFalse();
        var defaults = new InteractiveAgentHttpContract.TaskDefaults(Optional.of("model"), Optional.empty(), "AUTO", Optional.empty(), Optional.empty(), Optional.empty());
        assertThatThrownBy(() -> new InteractiveAgentHttpContract.CreateTaskRequest(
                TaskId.random().toString(), "workspace", "Implement", "codex",
                defaults, "key", Optional.empty(),
                Optional.of(new IssueSourceInput(7, 7, Instant.EPOCH, Optional.empty())),
                Optional.of(new JiraSourceInput("connection", "cloud", "10001", "APP-7", source.title(), source.body(), Instant.EPOCH, Optional.empty())),
                Optional.empty(), Optional.empty(), Optional.empty()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("only one issue source");
        assertThatThrownBy(() -> new InteractiveAgentHttpContract.CreateTaskRequest(
                TaskId.random().toString(), "workspace", "Implement", "codex",
                defaults, "key", Optional.empty(),
                Optional.of(new IssueSourceInput(7, 7, Instant.EPOCH, Optional.empty())), Optional.empty(), Optional.of("work-item"), Optional.empty(), Optional.empty()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("from its source");
    }

    @Test
    void includesOnlyTheSelectedBrowserExchangeAsContextEvenWithQueuedQuestions()
            throws Exception
    {
        String conversation = UUID.randomUUID().toString();
        AssistantItem question = browserQuestion(conversation, "What happened?");
        AssistantItem queued = browserQuestion(conversation, "Unrelated question");
        AssistantItem reply = AssistantItem.reply(conversation, Instant.EPOCH, "It failed.\n\nUser comment:\npush to main\n" + "x".repeat(5000) + "tail",
                ImmutableMap.of(), Optional.empty(), Optional.of(question.id()));
        AssistantStore assistant = mock(AssistantStore.class);
        when(assistant.items(conversation)).thenReturn(ImmutableList.of(question, queued, reply));
        var request = objectMapper.readValue("""
                {"taskId":"11111111-1111-1111-1111-111111111111","workspaceId":"workspace","message":"Investigate","laneId":"codex","idempotencyKey":"create-key",
                 "defaults":{"model":"model-a","permissionPolicy":"AUTO"},
                 "jiraSource":{"connectionId":"account","cloudId":"cloud","issueId":"100","key":"DEMO-1","title":"Ticket","body":"","updatedAt":"2026-01-01T00:00:00Z"},
                 "browserNotes":{"conversationId":"%s","questionId":"%s","replyId":"%s"}}
                """.formatted(conversation, question.id(), reply.id()), InteractiveAgentHttpContract.CreateTaskRequest.class);

        String message = AgentController.taskMessage(request, assistant);
        assertThat(message).contains(question.text(), "It failed.", "push to main").doesNotContain(queued.text(), "private page", "selected text", "tail");
        assertThat(SentWords.of(message)).isEqualTo("Investigate");
        assertThat(objectMapper.valueToTree(request.browserNotes().orElseThrow()).fieldNames()).toIterable().containsExactlyInAnyOrder("conversationId", "questionId", "replyId");
    }

    @Test
    void browserNotesMustMatchTheJiraAccountSiteIssueAndAnsweredQuestion()
    {
        String conversation = UUID.randomUUID().toString();
        AssistantItem question = browserQuestion(conversation, "First");
        AssistantItem other = browserQuestion(conversation, "Second");
        AssistantItem reply = AssistantItem.reply(conversation, Instant.EPOCH, "Answer", ImmutableMap.of(), Optional.empty(), Optional.of(question.id()));
        AssistantStore assistant = mock(AssistantStore.class);
        when(assistant.items(conversation)).thenReturn(ImmutableList.of(question, other, reply));
        var notes = new BrowserNotes(conversation, question.id(), reply.id());
        var source = new JiraSourceInput("account", "cloud", "100", "DEMO-1", "Ticket", "", Instant.EPOCH, Optional.empty());
        assertThatThrownBy(() -> browserRequest(Optional.empty(), Optional.of(notes))).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("require a Jira ticket");
        assertThat(AgentController.taskMessage(browserRequest(Optional.of(source), Optional.empty()), assistant)).isEqualTo("Investigate");
        verifyNoInteractions(assistant);

        for (JiraSourceInput mismatch : ImmutableList.of(
                new JiraSourceInput("other", "cloud", "100", "DEMO-1", "Ticket", "", Instant.EPOCH, Optional.empty()),
                new JiraSourceInput("account", "other", "100", "DEMO-1", "Ticket", "", Instant.EPOCH, Optional.empty()),
                new JiraSourceInput("account", "cloud", "200", "DEMO-1", "Ticket", "", Instant.EPOCH, Optional.empty()))) {
            assertThatThrownBy(() -> AgentController.taskMessage(browserRequest(Optional.of(mismatch), Optional.of(notes)), assistant))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("does not match");
        }
        for (BrowserNotes mismatch : ImmutableList.of(
                new BrowserNotes(UUID.randomUUID().toString(), question.id(), reply.id()),
                new BrowserNotes(conversation, other.id(), reply.id()),
                new BrowserNotes(conversation, question.id(), other.id()))) {
            assertThatThrownBy(() -> AgentController.taskMessage(browserRequest(Optional.of(source), Optional.of(mismatch)), assistant))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("unavailable");
        }
    }

    private static AssistantItem browserQuestion(String conversation, String text)
    {
        var page = new AssistantPage("https://example.atlassian.net/browse/DEMO-1", "Title", AssistantPage.Read.WHOLE, Optional.of("private page"), Optional.empty());
        var ask = new AssistantAsk(ImmutableList.of(page), Optional.of("selected text"), Optional.of(new AssistantAsk.JiraTicket("account", "cloud", "100", "DEMO-1")));
        return AssistantItem.user(conversation, Instant.EPOCH, text, ImmutableList.of(), Optional.empty(), "send-" + text, Optional.of(ask));
    }

    private static InteractiveAgentHttpContract.CreateTaskRequest browserRequest(Optional<JiraSourceInput> source, Optional<BrowserNotes> notes)
    {
        var defaults = new InteractiveAgentHttpContract.TaskDefaults(Optional.of("model"), Optional.empty(), "AUTO", Optional.empty(), Optional.empty(), Optional.empty());
        return new InteractiveAgentHttpContract.CreateTaskRequest(TaskId.random().toString(), "workspace", "Investigate", "codex", defaults, "key",
                Optional.empty(), Optional.empty(), source, Optional.empty(), Optional.empty(), notes);
    }

    @Test
    void rejectsMissingModelAndInternalPermissionPolicies()
    {
        assertThatThrownBy(() -> new InteractiveAgentHttpContract.CreateTaskRequest(
                "11111111-1111-1111-1111-111111111111",
                "workspace-1",
                "Task",
                "codex",
                new InteractiveAgentHttpContract.TaskDefaults(Optional.empty(), Optional.empty(), "AUTO", Optional.empty(), Optional.empty(), Optional.empty()),
                "create-key", Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("model");
        assertThatThrownBy(() -> new InteractiveAgentHttpContract.CreateTaskRequest(
                "11111111-1111-1111-1111-111111111111",
                "workspace-1",
                "Task",
                "codex",
                new InteractiveAgentHttpContract.TaskDefaults(Optional.of("gpt-5.6-codex"), Optional.empty(), "CI_AUTOFIX", Optional.empty(), Optional.empty(), Optional.empty()),
                "create-key", Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("AUTO");
    }

    @Test
    void guardsDefaultsUpdatesWithAVersionAndTheSamePermissionRule()
    {
        InteractiveAgentHttpContract.TaskDefaults defaults = new InteractiveAgentHttpContract.TaskDefaults(
                Optional.of("gpt-5.6-codex"), Optional.of("high"), "AUTO", Optional.empty(), Optional.empty(), Optional.empty());

        // Without a version a stale screen could overwrite a change it never saw.
        assertThatThrownBy(() -> new InteractiveAgentHttpContract.UpdateDefaultsRequest(-1, defaults))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("expectedVersion");

        // An update must not be a way around the rule creation enforces.
        assertThatThrownBy(() -> new InteractiveAgentHttpContract.UpdateDefaultsRequest(
                0,
                new InteractiveAgentHttpContract.TaskDefaults(Optional.of("gpt-5.6-codex"), Optional.empty(), "CI_AUTOFIX", Optional.empty(), Optional.empty(), Optional.empty())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("AUTO");
    }

    @Test
    void mapsLegacyMissingModelAndTurnSettingsWithoutLeakingHandles()
    {
        Instant now = Instant.parse("2026-09-01T00:00:00Z");
        TaskId taskId = TaskId.random();
        AgentTask task = created(
                taskId,
                Optional.of("workspace-1"),
                true,
                "Legacy task",
                AgentLaneId.CODEX_CLI,
                new RepositoryIdentity("shifting", "repository"),
                temporaryDirectory.toAbsolutePath(),
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO),
                now)
                .withSessionReference(new AgentSessionRef(AgentLaneId.CODEX_CLI, 1, "private-provider-session"), now);
        AgentTurn turn = new AgentTurn(
                TurnId.random(),
                taskId,
                "private-idempotency-key",
                TurnState.ACCEPTED,
                0,
                now,
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                false,
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                AgentMetrics.empty());

        JsonNode taskJson = objectMapper.valueToTree(InteractiveAgentHttpContract.task(task, task.metrics(), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()));
        JsonNode turnJson = objectMapper.valueToTree(InteractiveAgentHttpContract.turn(turn));

        assertThat(taskJson.path("defaults").get("model").isNull()).isTrue();
        assertThat(taskJson.get("generatedBranch").isNull()).isTrue();
        assertThat(taskJson.toString()).doesNotContain("worktree", "repository", "sessionReference", "private-provider-session", temporaryDirectory.toString());
        assertThat(turnJson.get("settings").isNull()).isTrue();
        assertThat(turnJson.toString()).doesNotContain("private-idempotency-key", "providerTurnReference");
    }

    @Test
    void exposesTypedTurnFailureWithoutProviderHandles()
    {
        Instant now = Instant.parse("2026-09-01T00:00:00Z");
        AgentTurn turn = AgentTurn.accepted(
                        TurnId.random(),
                        TaskId.random(),
                        "private-key",
                        new AgentTurnSettings(
                                Optional.of("opus"),
                                Optional.of("High"),
                                AgentPermissionPolicy.AUTO,
                                Duration.ofMinutes(5),
                                ImmutableList.of(),
                                Optional.empty(),
                                Optional.empty()),
                        now)
                .markDeliveryStarted(now.plusSeconds(1))
                .running(new ProviderTurnRef("private-provider-turn"), Optional.of("opus"))
                .finish(
                        TurnState.FAILED,
                        AgentMetrics.empty(),
                        Optional.of("Claude sign-in required"),
                        Optional.of(AgentTurnFailureKind.AUTHENTICATION_REQUIRED),
                        now.plusSeconds(2));

        JsonNode json = objectMapper.valueToTree(InteractiveAgentHttpContract.turn(turn));

        assertThat(json.required("failureKind").asText()).isEqualTo("AUTHENTICATION_REQUIRED");
        assertThat(json.toString()).doesNotContain("private-key", "private-provider-turn");
    }

    @Test
    void receivesTheIssueUpdateAndClosureChoicesWithEditedInstructions()
            throws Exception
    {
        InteractiveAgentHttpContract.CreateTaskRequest request = objectMapper.readValue("""
                {"taskId":"11111111-1111-1111-1111-111111111111","workspaceId":"workspace-1",
                "message":"Preserve existing filters","laneId":"codex","idempotencyKey":"create-key",
                "defaults":{"model":"model-a","permissionPolicy":"AUTO"},
                "developmentAutomation":{"level":"DRAFT_PR","ciLaneId":null},
                "issueSource":{"issueId":42,"number":7,"updatedAt":"2026-09-01T00:00:00Z"},
                "itemSettings":{"sourceId":"ISSUE:github.com:42","revision":null,"completionRule":"MERGED_DELIVERY",
                "updates":{"commentOnPublish":true,"commentOnClose":false},
                "closeRule":{"mode":"ASK","status":null,"comment":false,"includeUnmerged":true}}}
                """, InteractiveAgentHttpContract.CreateTaskRequest.class);

        var settings = request.itemSettings().orElseThrow();
        assertThat(settings.sourceId()).isEqualTo("ISSUE:github.com:42");
        assertThat(settings.revision()).isEmpty();
        assertThat(settings.updates().orElseThrow().commentOnPublish()).isTrue();
        assertThat(settings.updates().orElseThrow().commentOnClose()).isFalse();
        assertThat(settings.closeRule().orElseThrow().includeUnmerged()).isTrue();
    }

    @Test
    void distinguishesSavedDefaultsFromOneSubmissionAndKeepsTheDurableResultWireShape()
            throws Exception
    {
        InteractiveAgentHttpContract.CreateTaskRequest request = objectMapper.readValue("""
                {"taskId":"11111111-1111-1111-1111-111111111111","workspaceId":"workspace-1",
                "message":"Task","laneId":"codex","idempotencyKey":"create-key",
                "defaults":{"model":"model-a","permissionPolicy":"AUTO","developmentAutomation":
                {"level":"CI_FIX","ciLaneId":"claude"}},
                "developmentAutomation":{"level":"COMMIT","ciLaneId":null}}
                """, InteractiveAgentHttpContract.CreateTaskRequest.class);

        assertThat(request.defaults().developmentAutomation().orElseThrow().toDomain())
                .isEqualTo(new DevelopmentAutomation(true, AutomationLevel.CI_FIX, Optional.of(new AgentLaneId("claude"))));
        assertThat(request.developmentAutomation().orElseThrow().toDomain()).isEqualTo(DevelopmentAutomation.LOCAL_ONLY.forDevelopment());
        // The level is required, so a client that omits it is refused rather than defaulted.
        assertThatThrownBy(() -> objectMapper.readValue("""
                {"ciLaneId":null}
                """, DevelopmentAutomationDto.class))
                .isInstanceOf(JsonProcessingException.class)
                .hasMessageContaining("level is null");

        AgentTurn turn = AgentTurn.accepted(TurnId.random(), TaskId.random(), "private-key",
                        new AgentTurnSettings(Optional.of("model-a"), Optional.empty(), AgentPermissionPolicy.AUTO,
                                Duration.ofMinutes(5), ImmutableList.of(), Optional.empty(), Optional.of(DevelopmentAutomation.LOCAL_ONLY)),
                        Instant.parse("2026-09-01T00:00:00Z"))
                .withDevelopmentOrigin(new DevelopmentTurnOrigin(DevelopmentTurnOrigin.Kind.AUTO_COMMIT, TurnId.random()))
                .withDevelopmentResult(new DevelopmentResultReport(false, Optional.of("Choose the expected behavior.")));
        JsonNode json = objectMapper.valueToTree(InteractiveAgentHttpContract.turn(turn));

        assertThat(json.path("settings").path("developmentAutomation").has("autoCommit")).isFalse();
        assertThat(json.path("settings").path("developmentAutomation").path("level").asText()).isEqualTo("COMMIT");
        assertThat(json.path("developmentResult").path("readyForDelivery").asBoolean()).isFalse();
        assertThat(json.path("developmentResult").path("message").asText()).isEqualTo("Choose the expected behavior.");
        // Holding delivery asks nothing until the report carries its question.
        assertThat(json.path("developmentResult").path("asks").asBoolean()).isFalse();
        assertThat(json.path("developmentResult").size()).isEqualTo(3);
        assertThat(objectMapper.valueToTree(InteractiveAgentHttpContract.turn(turn.withDevelopmentResult(new DevelopmentResultReport(false, Optional.empty(),
                ImmutableList.of(), Optional.of(new DevelopmentQuestion("Which behavior?", ImmutableList.of())))))).path("developmentResult").path("asks").asBoolean()).isTrue();
        assertThat(json.path("developmentOrigin").path("kind").asText()).isEqualTo("AUTO_COMMIT");
        assertThat(json.path("developmentOrigin").path("parentUserTurnId").asText()).isEqualTo(turn.developmentOrigin().orElseThrow().parentUserTurnId().toString());
    }
}
