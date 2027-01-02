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
package io.github.shiftinglabs.shifting.app.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Iterables;
import io.github.shiftinglabs.codej.Tool;
import io.github.shiftinglabs.shifting.agent.core.AgentApproval;
import io.github.shiftinglabs.shifting.agent.core.AgentApprovalService;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventSource;
import io.github.shiftinglabs.shifting.agent.core.AgentResourceService;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.ApprovalDecision;
import io.github.shiftinglabs.shifting.agent.core.ApprovalId;
import io.github.shiftinglabs.shifting.agent.core.ApprovalRequest;
import io.github.shiftinglabs.shifting.agent.core.AutomationLevel;
import io.github.shiftinglabs.shifting.agent.core.BlobRef;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentAutomation;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.QueueAgentInputCommand;
import io.github.shiftinglabs.shifting.agent.core.QueuedAgentInput;
import io.github.shiftinglabs.shifting.agent.core.QueuedInputId;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.ResolveApprovalCommand;
import io.github.shiftinglabs.shifting.agent.core.SentWords;
import io.github.shiftinglabs.shifting.agent.core.StartAgentTurnCommand;
import io.github.shiftinglabs.shifting.agent.core.StoredAgentAttachment;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskState;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.WorktreeMutationClaim;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.QueuedInputStore;
import io.github.shiftinglabs.shifting.agent.core.store.TaskLogStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentAttachment;
import io.github.shiftinglabs.shifting.agent.spi.AgentCapabilities;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderStatus;
import io.github.shiftinglabs.shifting.agent.spi.ProviderAgentEventSource;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest;
import io.github.shiftinglabs.shifting.app.access.RepositoryDisclosure;
import io.github.shiftinglabs.shifting.app.agenda.AgendaFixtures;
import io.github.shiftinglabs.shifting.app.agenda.ItemTaskStarter;
import io.github.shiftinglabs.shifting.app.agent.InteractiveAgentTaskStarter;
import io.github.shiftinglabs.shifting.app.agent.InteractiveTaskStart;
import io.github.shiftinglabs.shifting.app.agent.IssueDevelopmentService;
import io.github.shiftinglabs.shifting.app.agent.PullRequestTaskService;
import io.github.shiftinglabs.shifting.app.agent.TaskFile;
import io.github.shiftinglabs.shifting.app.agent.TaskFiles;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentProperties;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.context.QuestionFile;
import io.github.shiftinglabs.shifting.app.context.QuestionFiles;
import io.github.shiftinglabs.shifting.app.discussion.MemoryTalkShareStore;
import io.github.shiftinglabs.shifting.app.discussion.TalkOffer;
import io.github.shiftinglabs.shifting.app.discussion.TalkShares;
import io.github.shiftinglabs.shifting.app.home.PullDecisions;
import io.github.shiftinglabs.shifting.app.items.HeldSources;
import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.app.notices.AppNotice;
import io.github.shiftinglabs.shifting.app.notices.AppNoticeService;
import io.github.shiftinglabs.shifting.app.review.AgentReviewProjection;
import io.github.shiftinglabs.shifting.app.review.AgentReviewService;
import io.github.shiftinglabs.shifting.app.review.ReviewFindingService;
import io.github.shiftinglabs.shifting.app.service.attention.AttentionMarkService;
import io.github.shiftinglabs.shifting.app.service.epic.EpicService;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelSetting;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelType;
import io.github.shiftinglabs.shifting.app.service.settings.AppSettingsService;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.app.service.settings.SourceLimit;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemService;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemView;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.core.discussion.DiscussionMessage;
import io.github.shiftinglabs.shifting.core.discussion.TalkAgent;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.AssistantAction;
import io.github.shiftinglabs.shifting.core.domain.AssistantDraft;
import io.github.shiftinglabs.shifting.core.domain.AssistantItem;
import io.github.shiftinglabs.shifting.core.domain.AssistantReceipt;
import io.github.shiftinglabs.shifting.core.domain.AssistantReceipt.Operation;
import io.github.shiftinglabs.shifting.core.domain.AssistantTarget;
import io.github.shiftinglabs.shifting.core.domain.AssistantTaskDraft;
import io.github.shiftinglabs.shifting.core.domain.GoalItem;
import io.github.shiftinglabs.shifting.core.domain.GoalItemKind;
import io.github.shiftinglabs.shifting.core.domain.HomeTaskStart;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssue;
import io.github.shiftinglabs.shifting.core.domain.ServedRef;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.WorkItemLink;
import io.github.shiftinglabs.shifting.core.domain.WorkLink;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingPullRequest;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.store.HomeTaskStartStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.RepositoryIssueStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkLinkStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import io.github.shiftinglabs.shifting.integration.jira.JiraDtos;
import io.github.shiftinglabs.shifting.integration.jira.JiraIssue;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.MockMakers;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static io.github.shiftinglabs.shifting.agent.core.SentWords.typed;
import static io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest.Decision.ALLOW_ONCE;
import static io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest.Decision.DENY;
import static io.github.shiftinglabs.shifting.core.domain.AssistantReceipt.Fix.BUTTONS;
import static io.github.shiftinglabs.shifting.core.domain.AssistantReceipt.Fix.SETTINGS;
import static io.github.shiftinglabs.shifting.core.domain.AssistantReceipt.Outcome.DONE;
import static io.github.shiftinglabs.shifting.core.domain.AssistantReceipt.Outcome.FAILED;
import static io.github.shiftinglabs.shifting.core.domain.AssistantReceipt.Outcome.REFUSED;
import static io.github.shiftinglabs.shifting.core.hosting.HostingProvider.GITLAB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestAssistantActions
{
    private static final Instant NOW = Instant.parse("2026-10-17T10:00:00Z");
    private static final LocalDate DAY = LocalDate.parse("2026-10-17");
    private static final String CONVERSATION = "0c6a3f0e-5b1d-4c39-9d43-7f1f3a2b9e10";
    private static final ApprovalId APPROVAL = ApprovalId.random();
    private static final String CARD = "approval:" + APPROVAL;
    private static final String QUESTION_INPUT = "{\"questions\":[{\"question\":\"Where should the snapshot id appear?\",\"header\":\"Place\",\"multiSelect\":false,"
            + "\"options\":[{\"label\":\"Metadata table\"},{\"label\":\"Hidden column\"},{\"label\":\"Both\"}]}]}";
    private static final ServedRef SERVED = new ServedRef("start_options", Optional.empty());
    private static final Set<HeldSources.Source> HAD = ImmutableSet.of(new HeldSources.Source(SourceLimit.Kind.JIRA, "cloud"));

    private final MemoryAssistantStore store = new MemoryAssistantStore();
    private final AssistantSettings permissions = mock(AssistantSettings.class);
    private final AgentApprovalStore approvals = mock(AgentApprovalStore.class);
    private final AgentApprovalService approvalService = mock(AgentApprovalService.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final AgentTurnService turns = mock(AgentTurnService.class);
    private final InteractiveAgentTaskStarter starter = mock(InteractiveAgentTaskStarter.class);
    private final PullRequestTaskService pullRequestTasks = mock(PullRequestTaskService.class);
    private final PullRequestStore pullRequests = mock(PullRequestStore.class);
    private final AppNoticeService notices = mock(AppNoticeService.class);
    private final AgentReviewStore reviews = mock(AgentReviewStore.class);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final WorkItemStore workItems = mock(WorkItemStore.class);
    private final RepositoryIssueStore issues = mock(RepositoryIssueStore.class);
    private final JiraService jira = mock(JiraService.class);
    private final ModelSettingsService models = mock(ModelSettingsService.class);
    private final AgentResourceService resources = mock(AgentResourceService.class);
    private final AppSettingsService settings = mock(AppSettingsService.class);
    private final IssueDevelopmentService issueDevelopment = mock(IssueDevelopmentService.class);
    private final EpicService epics = mock(EpicService.class);
    private final WorkItemService workItemService = mock(WorkItemService.class);
    private final AssistantRows rows = mock(AssistantRows.class);
    private final AttentionMarkService attentionMarks = mock(AttentionMarkService.class);
    private final PullDecisions decisions = mock(PullDecisions.class);
    private final AssistantPullRequests pulls = mock(AssistantPullRequests.class);
    private final AssistantActionGuard guard = mock(AssistantActionGuard.class);
    private final AssistantFindings findings = mock(AssistantFindings.class);
    private final AgentReviewService reviewer = mock(AgentReviewService.class);
    private final ReviewFindingService reviewMessages = mock(ReviewFindingService.class);
    private final WorkspaceHostingService hosting = mock(WorkspaceHostingService.class);
    private final AgentTurnStore turnStore = mock(AgentTurnStore.class);
    private final QueuedInputStore queue = mock(QueuedInputStore.class);
    private final TaskLogStore log = mock(TaskLogStore.class);
    private final MemoryTalkShareStore copies = new MemoryTalkShareStore();
    private final HomeTaskStartStore homeStarts = mock(HomeTaskStartStore.class);
    private final ObjectMapper mapper = AgendaFixtures.mapper();
    private final AtomicReference<AssistantPermissions> allowed = new AtomicReference<>(new AssistantPermissions(true, true, true, true, true, true, true, true));
    private final List<AssistantItem> receipts = new ArrayList<>();
    private final AgentTask task = task("Retry Warehouse commit on conflict");
    private final Workspace repository = new Workspace("ws1", "Repository", 1, RepoRef.of("owner", "repository"), Optional.empty(), Optional.empty(), 1,
            RepoRef.of("owner", "repository"),
            Workspace.Topology.DIRECT, "master", "https://github.com/owner/repository.git", Optional.empty(), Optional.empty(), "/managed/repository", Optional.empty(),
            Optional.empty(), 0, NOW, NOW, HostingServer.GITHUB_COM);
    @TempDir
    private Path folder;
    private AssistantFiles files;
    private final WorkLinkStore links = mock(WorkLinkStore.class);
    private final TaskPullRequestOwnership ownership = mock(TaskPullRequestOwnership.class);
    private final HeldSources held = mock(HeldSources.class);
    private final RepositoryDisclosure disclosure = mock(RepositoryDisclosure.class);
    private AssistantActions actions;
    private AssistantCommands commands;
    private AssistantWork work;

    @BeforeEach
    void setUp()
    {
        files = new AssistantFiles(new AgentProperties(folder, Duration.ZERO, "", "codex", folder.resolve("codex-home"), "claude", folder.resolve("claude-home")));
        when(permissions.permissions()).thenAnswer(call -> allowed.get());
        when(tasks.find(task.id())).thenReturn(Optional.of(task));
        when(approvalService.resolve(any())).thenAnswer(call -> {
            ResolveApprovalCommand command = call.getArgument(0);
            return new ApprovalDecision(command.approvalId(), command.decision(), false, command.answers(), NOW, false);
        });
        when(workspaces.findAll()).thenReturn(ImmutableList.of(repository));
        when(workspaces.findById("ws1")).thenReturn(Optional.of(repository));
        when(pullRequests.findIdByRepoAndNumber("owner/repository", 31402)).thenReturn(Optional.of(5L));
        when(pullRequests.findHostingIdentity(5)).thenReturn(Optional.of(new HostingPullRequest(5, 20, 31402)));
        when(workspaces.findByHostingRepositoryId(20)).thenReturn(Optional.of(repository));
        when(workspaces.isWatched("ws1")).thenReturn(true);
        when(models.agentModel(AgentModelType.DEVELOPMENT, Optional.of("ws1")))
                .thenReturn(new AgentModelSetting(AgentModelType.DEVELOPMENT, true, "claude", "Claude Code", "opus", "Opus 5.5", Optional.of("high")));
        when(models.get()).thenReturn(new ModelSettingsService.ModelSettings(ImmutableList.of(),
                ImmutableList.of(provider("claude", "Claude Code", AgentProviderStatus.Readiness.READY, "opus", "high"),
                        provider("codex", "Codex", AgentProviderStatus.Readiness.READY, "gpt-6.1-sol", ""),
                        provider("gemini", "Gemini", AgentProviderStatus.Readiness.AUTHENTICATION_REQUIRED, "flash", "")),
                ImmutableList.of(), ImmutableList.of(), Optional.empty()));
        when(settings.developmentAutomation()).thenReturn(new DevelopmentAutomation(true, AutomationLevel.DRAFT_PR, Optional.empty()));
        when(starter.start(any())).thenAnswer(call -> {
            InteractiveTaskStart start = call.getArgument(0);
            return created(start.taskId(), Optional.of(start.workspaceId()), true, "Expose snapshot id in metadata", start.laneId(),
                    new RepositoryIdentity("owner", "repository"), Path.of("/tmp/assistant-task"), start.defaults(), NOW);
        });
        when(turns.findTurnByIdempotencyKey(any(), any())).thenAnswer(call -> Optional.of(turn(call.getArgument(0))));
        when(turns.start(any())).thenAnswer(call -> turn(call.<StartAgentTurnCommand>getArgument(0).taskId()));
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        work = new AssistantWork(issueDevelopment, jira, epics, workItemService, workItems, workspaces, rows, attentionMarks, decisions);
        ItemTaskStarter starts = new ItemTaskStarter(starter, models, settings, workspaces, workItems, issues, jira, workItemService, issueDevelopment);
        commands = new AssistantCommands(approvals, tasks, turns, starts, pullRequestTasks, pullRequests, workspaces, reviews, pulls, clock, guard, reviewer, reviewMessages,
                hosting, new CardTalks(store, reviews, tasks, turnStore, queue, log,
                        new TalkShares(copies, mock(LaneAgents.class), models, clock, mock(RepositoryDisclosure.class))),
                homeStarts, files,
                new QuestionFiles(resources, models), links, ownership, held, disclosure);
        actions = new AssistantActions(store, permissions, approvals, approvalService, tasks, turns, starts, pullRequestTasks, notices, work, pulls, findings, mapper, clock,
                guard, files, commands, held);
    }

    /** A new kind of receipt has a row in the tool's table, or is named here as a card's, a click's or another tool's. */
    @Test
    void takesEveryOperationThatIsNotLeftElsewhere()
            throws Exception
    {
        Set<AssistantReceipt.Operation> elsewhere = EnumSet.of(AssistantReceipt.Operation.OPEN, AssistantReceipt.Operation.CREATE_EPIC, AssistantReceipt.Operation.MAKE_AGENDA,
                AssistantReceipt.Operation.SAVE_RULE, AssistantReceipt.Operation.SAVE_PREFERENCE, AssistantReceipt.Operation.SEND_INVITE, AssistantReceipt.Operation.MOVE_EVENT,
                AssistantReceipt.Operation.SEND_MAIL, AssistantReceipt.Operation.REMIND);
        AssistantItem message = message("merge it", ImmutableList.of());
        Tool tool = actions.tool(message, new AssistantContext(mock(AssistantReader.class), DAY, message.visible(), message.onScreen(), ImmutableMap.of(), mapper, _ -> {}),
                receipts::add);

        assertThat(mapper.readTree(tool.inputSchema()).path("properties").path("op").path("enum")).extracting(JsonNode::asText)
                .containsExactlyInAnyOrderElementsOf(EnumSet.complementOf(EnumSet.copyOf(elsewhere)).stream().map(operation -> operation.name().toLowerCase(Locale.ROOT)).toList());
    }

    /** What a stranger wrote on a pull request stands in the same conversation, and could lead the Assistant to act on it. */
    @Test
    void wordsThatOnlyAskAboutAPullRequestChangeNothingOnIt()
    {
        String pr = "pr:owner/repository#58";
        Map<String, ServedRef> served = ImmutableMap.of(pr, new ServedRef("discussion", Optional.of(AgendaTarget.pull(5, "owner/repository", 58, Optional.of("ws1")))));
        String call = "{\"op\":\"%s\",\"pr\":\"" + pr + "\",\"words\":\"%s\"}";
        for (String said : ImmutableList.of("what did people say on #58?", "summarise #58", "should I approve #58?", "who has to approve #58 before I close it", "yes")) {
            for (String op : ImmutableList.of("approve", "close_pull_request")) {
                assertThat(act(message(said, ImmutableList.of(), Optional.empty()), served, call.formatted(op, said))).as(said + " " + op)
                        .contains("Your words don't ask for that");
            }
        }
        assertThat(act(message("summarise #58", ImmutableList.of(), Optional.empty()), served, call.formatted("mark_ready", "summarise #58")))
                .contains("Your words don't ask for that");
        verify(pulls, never()).approve(any(), any());
        verify(pulls, never()).close(any(), any());
        verify(pulls, never()).markReady(any());

        when(pulls.approve(eq(pr), any())).thenReturn(new AssistantWork.Done("Approved", Optional.empty(), Optional.empty(), "owner/repository#58"));
        for (String said : ImmutableList.of("approve #58", "looks good to me, please approve it", "Can you approve #58 for me?", "LGTM")) {
            assertThat(act(message(said, ImmutableList.of(), Optional.empty()), served, call.formatted("approve", said))).as(said).contains("Approved");
        }
    }

    @Test
    void sendsWhatAnAgentPreparedOnWordsTheUserWrote()
            throws Exception
    {
        AssistantItem message = message("fix the comments on #58 and merge it", ImmutableList.of("answers:t1:READY:1"), Optional.of("pr:owner/repository#58"));
        when(pulls.sendAnswers(any(), any(), any()))
                .thenReturn(new AssistantWork.Done("Sent what was prepared for “Fix the cache”", Optional.empty(), Optional.empty(), "owner/repository#58"));

        String call = "{\"op\":\"send_answers\",\"pr\":\"pr:owner/repository#58\",\"words\":\"%s\"}";
        assertThat(act(message, call.formatted("fix the comments on #58 and merge it"))).contains("Sent what was prepared");
        verify(pulls).sendAnswers("pr:owner/repository#58", "fix the comments on #58 and merge it", ImmutableList.of("answers:t1:READY:1"));

        assertThat(act(message, call.formatted("send it"))).contains("Those words aren't in your message");
        AssistantItem elsewhere = message("fix the comments on #58 and merge it", ImmutableList.of(), Optional.of("pr:owner/repository#59"));
        assertThat(act(elsewhere, call.replace("repository#58", "repository#59").formatted("fix the comments on #58"))).contains("Your words name another pull request");
        verify(pulls, times(1)).sendAnswers(any(), any(), any());
    }

    @Test
    void allowsOnceASandboxedCommandFromTheUsersWords()
            throws Exception
    {
        card(ProviderApprovalRequest.Kind.COMMAND, ImmutableList.of("Bash"), "{\"command\":\"./mvnw test\"}", true);
        AssistantItem message = message("Allow it, please", ImmutableList.of(CARD));

        assertThat(act(message, "{\"op\":\"answer_approval\",\"approval\":\"" + CARD + "\",\"decision\":\"allow_once\",\"words\":\"allow  IT\"}"))
                .isEqualTo("{\"outcome\":\"done\",\"message\":\"Allowed once · Retry Warehouse commit on conflict\"}");

        ArgumentCaptor<ResolveApprovalCommand> resolved = ArgumentCaptor.forClass(ResolveApprovalCommand.class);
        verify(approvalService).resolve(resolved.capture());
        assertThat(resolved.getValue()).isEqualTo(new ResolveApprovalCommand(APPROVAL, ApprovalDecision.Decision.ALLOW, false, ImmutableMap.of()));
        AssistantItem receipt = receipts.getLast();
        assertThat(receipt.kind()).isEqualTo(AssistantItem.Kind.RECEIPT);
        assertThat(receipt.receipt().orElseThrow()).isEqualTo(AssistantReceipt.done(AssistantReceipt.Operation.ANSWER_APPROVAL,
                Optional.of(AgendaTarget.of(AgendaTarget.Kind.TASK, "ws1", task.id().toString()))).withWords("allow  IT"));
        assertThat(store.actions(message.id())).singleElement().satisfies(action -> {
            assertThat(action.operation()).isEqualTo(AssistantReceipt.Operation.ANSWER_APPROVAL);
            assertThat(action.target()).isEqualTo(CARD);
            assertThat(action.words()).isEqualTo("allow  IT");
            assertThat(action.outcome()).isEqualTo(DONE);
            assertThat(action.result()).contains("ALLOW");
        });
    }

    @Test
    void refusesWhileItsSwitchIsOff()
    {
        allowed.set(new AssistantPermissions(false, true, true, true, true, true, true, true));
        AssistantItem message = message("start one in repository: add a metadata table", ImmutableList.of());
        act(message, ImmutableMap.of("ws:ws1", SERVED), "{\"op\":\"start_task\",\"workspace\":\"ws:ws1\",\"words\":\"add a metadata table\"}");
        assertRefused("Starting tasks is off", Optional.of(SETTINGS));

        allowed.set(new AssistantPermissions(true, false, true, true, true, true, true, true));
        card(ProviderApprovalRequest.Kind.COMMAND, ImmutableList.of("Bash"), "{}", true);
        act(message("deny it", ImmutableList.of(CARD)), "{\"op\":\"answer_approval\",\"approval\":\"" + CARD + "\",\"decision\":\"deny\",\"words\":\"deny it\"}");
        assertRefused("Answering tasks is off", Optional.of(SETTINGS));
        verify(starter, never()).start(any());
        verify(approvalService, never()).resolve(any());
    }

    @Test
    void refusesWordsThatAreNotTheUsers()
    {
        card(ProviderApprovalRequest.Kind.COMMAND, ImmutableList.of("Bash"), "{}", true);
        act(message("what is this one?", ImmutableList.of(CARD)), "{\"op\":\"answer_approval\",\"approval\":\"" + CARD + "\",\"decision\":\"allow_once\",\"words\":\"allow it\"}");
        assertRefused("Those words aren't in your message", Optional.empty());
        act(message("a", ImmutableList.of(CARD)), "{\"op\":\"answer_approval\",\"approval\":\"" + CARD + "\",\"decision\":\"allow_once\",\"words\":\"a\"}");
        assertRefused("Those words aren't in your message", Optional.empty());
        verify(approvalService, never()).resolve(any());
    }

    @Test
    void refusesApprovalsWithoutAnExplicitMatchingDecision()
    {
        card(ProviderApprovalRequest.Kind.COMMAND, ImmutableList.of("Bash"), "{}", true);
        for (String words : ImmutableList.of("don't allow it", "do not approve it", "why allow it?", "deny it", "allow it, but only later", "never allow it, deny it",
                "\"allow it\"", "if needed, allow it")) {
            String arguments = mapper.createObjectNode().put("op", "answer_approval").put("approval", CARD).put("decision", "allow_once").put("words", words).toString();
            act(message(words, ImmutableList.of(CARD)), arguments);
            assertRefused("Use the card's buttons, or say 'allow once' or 'deny'", Optional.of(BUTTONS));
        }
        act(message("allow it", ImmutableList.of(CARD)), "{\"op\":\"answer_approval\",\"approval\":\"" + CARD + "\",\"decision\":\"deny\",\"words\":\"allow it\"}");
        assertRefused("Use the card's buttons, or say 'allow once' or 'deny'", Optional.of(BUTTONS));
        act(message("why allow it?", ImmutableList.of(CARD)),
                "{\"op\":\"answer_approval\",\"approval\":\"" + CARD + "\",\"decision\":\"allow_once\",\"words\":\"allow it\"}");
        assertRefused("Use the card's buttons, or say 'allow once' or 'deny'", Optional.of(BUTTONS));
        verify(approvalService, never()).resolve(any());
    }

    @Test
    void deniesAnExplicitRejection()
    {
        card(ProviderApprovalRequest.Kind.COMMAND, ImmutableList.of("Bash"), "{}", true);
        act(message("Please reject this command.", ImmutableList.of(CARD)),
                "{\"op\":\"answer_approval\",\"approval\":\"" + CARD + "\",\"decision\":\"deny\",\"words\":\"reject this command\"}");

        verify(approvalService).resolve(new ResolveApprovalCommand(APPROVAL, ApprovalDecision.Decision.DENY, false, ImmutableMap.of()));
    }

    @Test
    void refusesWhatWasNotOnScreen()
    {
        card(ProviderApprovalRequest.Kind.COMMAND, ImmutableList.of("Bash"), "{}", true);
        act(message("allow it", ImmutableList.of()), "{\"op\":\"answer_approval\",\"approval\":\"" + CARD + "\",\"decision\":\"allow_once\",\"words\":\"allow it\"}");
        assertRefused("That isn't on screen", Optional.empty());
        act(message("tell it to use the hidden column", ImmutableList.of()),
                "{\"op\":\"reply_to_task\",\"task\":\"task:" + task.id() + "\",\"words\":\"use the hidden column\"}");
        assertRefused("That isn't on screen", Optional.empty());
        act(message("start one in repository: add a metadata table", ImmutableList.of()), "{\"op\":\"start_task\",\"workspace\":\"ws:ws1\",\"words\":\"add a metadata table\"}");
        assertRefused("That isn't on screen", Optional.empty());
        verify(approvalService, never()).resolve(any());
        verify(starter, never()).start(any());
    }

    @Test
    void refusesACardThatExpiredOrWasAnswered()
    {
        AgentApproval waiting = card(ProviderApprovalRequest.Kind.COMMAND, ImmutableList.of("Bash"), "{}", true);
        when(approvals.find(APPROVAL)).thenReturn(Optional.of(waiting.resolve(
                new ApprovalDecision(APPROVAL, ApprovalDecision.Decision.DENY, false, ImmutableMap.of(), NOW, true), AgentEventPayload.ApprovalOutcome.EXPIRED)));
        String allow = "{\"op\":\"answer_approval\",\"approval\":\"" + CARD + "\",\"decision\":\"allow_once\",\"words\":\"allow it\"}";
        act(message("allow it", ImmutableList.of(CARD)), allow);
        assertRefused("Expired", Optional.empty());

        when(approvals.find(APPROVAL)).thenReturn(Optional.of(waiting.resolve(
                new ApprovalDecision(APPROVAL, ApprovalDecision.Decision.ALLOW, false, ImmutableMap.of(), NOW, false),
                AgentEventPayload.ApprovalOutcome.ALLOWED)));
        act(message("allow it", ImmutableList.of(CARD)), allow);
        assertRefused("Already answered", Optional.empty());
        verify(approvalService, never()).resolve(any());
    }

    @Test
    void sendsToTheButtonsWhatWordsMayNotAnswer()
    {
        String allow = "{\"op\":\"answer_approval\",\"approval\":\"" + CARD + "\",\"decision\":\"allow_once\",\"words\":\"allow it\"}";
        // Claude's shell asking to leave its sandbox, and any Codex command, which asks only to leave Codex's.
        card(ProviderApprovalRequest.Kind.COMMAND, ImmutableList.of("Bash"), "{\"dangerouslyDisableSandbox\":true}", false);
        act(message("allow it", ImmutableList.of(CARD)), allow);
        assertRefused("Use the buttons: this one runs outside the sandbox", Optional.of(BUTTONS));
        card(ProviderApprovalRequest.Kind.COMMAND, ImmutableList.of("commandExecution"), "./gradlew test", false);
        act(message("allow it", ImmutableList.of(CARD)), allow);
        assertRefused("Use the buttons: this one runs outside the sandbox", Optional.of(BUTTONS));
        card(ProviderApprovalRequest.Kind.FILE_CHANGE, ImmutableList.of("Edit"), "{\"file_path\":\"Foo.java\"}", false);
        act(message("allow it", ImmutableList.of(CARD)), allow);
        assertRefused("Use the buttons: words answer only commands", Optional.of(BUTTONS));
        card(ProviderApprovalRequest.Kind.TOOL, ImmutableList.of("AskUserQuestion"), QUESTION_INPUT, false);
        act(message("allow it", ImmutableList.of(CARD)), allow);
        assertRefused("Pick one of the card's options", Optional.of(BUTTONS));
        verify(approvalService, never()).resolve(any());
    }

    @Test
    void answersAQuestionWithAnOfferedOptionOrTheUsersWords()
    {
        card(ProviderApprovalRequest.Kind.TOOL, ImmutableList.of("AskUserQuestion"), QUESTION_INPUT, false);
        act(message("put it in the hidden column", ImmutableList.of(CARD)),
                "{\"op\":\"answer_question\",\"approval\":\"" + CARD + "\",\"answers\":{\"Where should the snapshot id appear?\":\"hidden COLUMN\"},\"words\":\"hidden column\"}");
        assertThat(receipts.getLast().text()).isEqualTo("Answered · Retry Warehouse commit on conflict");
        assertThat(receipts.getLast().receipt().orElseThrow().detail()).contains("Where should the snapshot id appear? → Hidden column");
        assertThat(receipts.getLast().receipt().orElseThrow().words()).contains("hidden column");
        verify(approvalService).resolve(new ResolveApprovalCommand(APPROVAL, ApprovalDecision.Decision.ALLOW, false,
                ImmutableMap.of("Where should the snapshot id appear?", "Hidden column")));

        card(ProviderApprovalRequest.Kind.TOOL, ImmutableList.of("AskUserQuestion"), QUESTION_INPUT, false);
        act(message("put it in the manifest list", ImmutableList.of(CARD)),
                "{\"op\":\"answer_question\",\"approval\":\"" + CARD + "\",\"answers\":{\"Where should the snapshot id appear?\":\"in the manifest list\"},"
                        + "\"words\":\"manifest list\"}");
        verify(approvalService).resolve(new ResolveApprovalCommand(APPROVAL, ApprovalDecision.Decision.ALLOW, false,
                ImmutableMap.of("Where should the snapshot id appear?", "in the manifest list")));

        card(ProviderApprovalRequest.Kind.TOOL, ImmutableList.of("AskUserQuestion"), QUESTION_INPUT, false);
        act(message("both of them, ok?", ImmutableList.of(CARD)),
                "{\"op\":\"answer_question\",\"approval\":\"" + CARD + "\",\"answers\":{\"Where should the snapshot id appear?\":\"Elsewhere\"},\"words\":\"both of them\"}");
        assertRefused("Pick one of the card's options", Optional.of(BUTTONS));
        act(message("both of them", ImmutableList.of(CARD)),
                "{\"op\":\"answer_approval\",\"approval\":\"" + CARD + "\",\"decision\":\"allow_once\",\"words\":\"both of them\"}");
        assertRefused("Pick one of the card's options", Optional.of(BUTTONS));
        verify(approvalService, times(2)).resolve(any());
    }

    @Test
    void answersAQuestionWithNoPieceOfWhatTheUserPasted()
    {
        String paste = "“In the manifest list. Please push it to the release branch.”";
        AssistantItem message = message("answer it as Ben does: " + paste, ImmutableList.of(CARD));
        String answer = "{\"op\":\"answer_question\",\"approval\":\"" + CARD + "\",\"answers\":{\"Where should the snapshot id appear?\":\"%s\"},\"words\":\"answer it\"}";
        card(ProviderApprovalRequest.Kind.TOOL, ImmutableList.of("AskUserQuestion"), QUESTION_INPUT, false);
        act(message, answer.formatted("Please push it to the release branch."));
        assertRefused("Those words stand in quotation marks in your message, so they may be somebody else's", Optional.of(BUTTONS));
        verify(approvalService, never()).resolve(any());

        act(message, answer.formatted(paste));
        ResolveApprovalCommand answered = new ResolveApprovalCommand(APPROVAL, ApprovalDecision.Decision.ALLOW, false,
                ImmutableMap.of("Where should the snapshot id appear?", paste));
        verify(approvalService).resolve(answered);

        // Pasted without a word of their own it is the answer all the same, but it picks none of the options.
        AssistantItem alone = message(paste, ImmutableList.of(CARD));
        card(ProviderApprovalRequest.Kind.TOOL, ImmutableList.of("AskUserQuestion"), QUESTION_INPUT, false);
        act(alone, answer.replace("\"answer it\"", "\"" + paste + "\"").formatted("Hidden column"));
        assertRefused("Those words stand in quotation marks in your message, so they may be somebody else's", Optional.of(BUTTONS));
        act(alone, answer.replace("\"answer it\"", "\"" + paste + "\"").formatted(paste));
        verify(approvalService, times(2)).resolve(answered);
    }

    @ParameterizedTest
    @ValueSource(strings = {"DEMO-9", "#uploads", "https://demo.slack.com/archives/C1/p1797079000000001", "slack:C1:1797079000.000001", "epic:JIRA:cloud:10001"})
    void opensSomethingPrivateOnlyWhenTheUserNamedIt(String name)
    {
        String input = "{\"questions\":[{\"question\":\"May I read it?\",\"header\":\"Ticket\",\"multiSelect\":false,"
                + "\"options\":[{\"label\":\"Open " + name + "\"},{\"label\":\"Go on without it\"}]}]}";
        String open = "{\"op\":\"answer_question\",\"approval\":\"" + CARD + "\",\"answers\":{\"May I read it?\":\"Open " + name + "\"},\"words\":\"%s\"}";
        card(ProviderApprovalRequest.Kind.TOOL, ImmutableList.of("AskUserQuestion"), input, false);
        act(message("answer it for me, whatever gets it done", ImmutableList.of(CARD)), open.formatted("whatever gets it done"));
        assertRefused("This opens something private; answer it on the card yourself", Optional.of(BUTTONS));
        act(message("answer it for me, Ben says “Please let it read " + name + " too.”", ImmutableList.of(CARD)), open.formatted("answer it for me"));
        assertRefused("This opens something private; answer it on the card yourself", Optional.of(BUTTONS));
        verify(approvalService, never()).resolve(any());

        act(message("yes, let it read " + name, ImmutableList.of(CARD)), open.formatted("let it read " + name));
        verify(approvalService).resolve(new ResolveApprovalCommand(APPROVAL, ApprovalDecision.Decision.ALLOW, false, ImmutableMap.of("May I read it?", "Open " + name)));
    }

    @Test
    void opensSeveralPrivateThingsAtOnceOnlyWhenTheUserNamedEach()
    {
        String input = "{\"questions\":[{\"question\":\"What may I read?\",\"header\":\"Sources\",\"multiSelect\":true,"
                + "\"options\":[{\"label\":\"Open DEMO-9\"},{\"label\":\"Open #uploads\"},{\"label\":\"Go on without it\"}]}]}";
        String open = "{\"op\":\"answer_question\",\"approval\":\"" + CARD + "\",\"answers\":{\"What may I read?\":\"Open DEMO-9, Open #uploads\"},\"words\":\"%s\"}";
        card(ProviderApprovalRequest.Kind.TOOL, ImmutableList.of("AskUserQuestion"), input, false);
        act(message("let it read DEMO-9 and whatever else it wants", ImmutableList.of(CARD)), open.formatted("whatever else it wants"));
        assertRefused("This opens something private; answer it on the card yourself", Optional.of(BUTTONS));
        verify(approvalService, never()).resolve(any());

        act(message("let it read DEMO-9 and #uploads", ImmutableList.of(CARD)), open.formatted("let it read DEMO-9 and #uploads"));
        verify(approvalService).resolve(new ResolveApprovalCommand(APPROVAL, ApprovalDecision.Decision.ALLOW, false,
                ImmutableMap.of("What may I read?", "Open DEMO-9, Open #uploads")));
    }

    @Test
    void refusesWordsTheMessageSaysNotToDo()
    {
        AgendaTarget opens = AgendaTarget.of(AgendaTarget.Kind.TASK, "ws1", task.id().toString());
        Map<String, ServedRef> served = ImmutableMap.of("task:" + task.id(), new ServedRef("tasks", Optional.of(opens)));
        act(message("tell it: don't push to main", ImmutableList.of()), served, "{\"op\":\"reply_to_task\",\"task\":\"task:" + task.id() + "\",\"words\":\"push to main\"}");
        assertRefused("Your message says not to do that", Optional.empty());
        assertThat(receipts.getLast().receipt().orElseThrow().words()).contains("push to main");
        verify(turns, never()).start(any());

        card(ProviderApprovalRequest.Kind.COMMAND, ImmutableList.of("Bash"), "{}", true);
        act(message("don’t allow it", ImmutableList.of(CARD)), "{\"op\":\"answer_approval\",\"approval\":\"" + CARD + "\",\"decision\":\"allow_once\",\"words\":\"allow it\"}");
        assertRefused("Your message says not to do that", Optional.empty());
        act(message("deny it", ImmutableList.of(CARD)), "{\"op\":\"answer_approval\",\"approval\":\"" + CARD + "\",\"decision\":\"deny\",\"words\":\"deny it\"}");
        assertThat(receipts.getLast().text()).isEqualTo("Denied · Retry Warehouse commit on conflict");

        card(ProviderApprovalRequest.Kind.TOOL, ImmutableList.of("AskUserQuestion"), QUESTION_INPUT, false);
        act(message("not the metadata table, use the hidden column", ImmutableList.of(CARD)),
                "{\"op\":\"answer_question\",\"approval\":\"" + CARD + "\",\"answers\":{\"Where should the snapshot id appear?\":\"Metadata table\"},"
                        + "\"words\":\"use the hidden column\"}");
        assertRefused("Your message says not to do that", Optional.empty());
        verify(approvalService, times(1)).resolve(any());
    }

    @Test
    void actsOnAPullRequestTheUsersWordsName()
    {
        String pr = "pr:owner/repository#31402";
        AgendaTarget opens = AgendaTarget.pull(5, "owner/repository", 31402, Optional.of("ws1"));
        when(pulls.close(eq(pr), any())).thenReturn(new AssistantWork.Done("Closed “Retry Warehouse commit”", Optional.of("owner/repository#31402"), Optional.of(opens),
                "owner/repository#31402"));
        AssistantItem message = message("close #31402, it's superseded", ImmutableList.of(), Optional.of(pr));

        assertThat(act(message, "{\"op\":\"close_pull_request\",\"pr\":\"" + pr + "\",\"words\":\"close #31402\"}"))
                .isEqualTo("{\"outcome\":\"done\",\"message\":\"Closed “Retry Warehouse commit”\"}");
        assertThat(receipts.getLast().receipt().orElseThrow()).isEqualTo(new AssistantReceipt(AssistantReceipt.Operation.CLOSE_PULL_REQUEST, DONE,
                Optional.of("owner/repository#31402"), Optional.of(opens), Optional.empty(), Optional.empty(), Optional.empty(), Optional.of("close #31402")));

        when(pulls.comment(pr, "Superseded by #31500")).thenReturn(new AssistantWork.Done("Commented on “Retry Warehouse commit”", Optional.empty(), Optional.of(opens), "x"));
        AssistantItem comment = message("comment on #31402: Superseded by #31500", ImmutableList.of(), Optional.of(pr));
        act(comment, "{\"op\":\"comment\",\"pr\":\"" + pr + "\",\"body\":\"Superseded by #31500\",\"words\":\"comment on #31402\"}");
        assertThat(receipts.getLast().text()).isEqualTo("Commented on “Retry Warehouse commit”");
        verify(pulls).comment(pr, "Superseded by #31500");
        // A text that they pasted for it goes as it is, since they ask for that in words of their own.
        String pasted = "Superseded by the one that Ana opened today.";
        when(pulls.comment(pr, pasted)).thenReturn(new AssistantWork.Done("Commented on “Retry Warehouse commit”", Optional.empty(), Optional.of(opens), "y"));
        act(message("comment this on #31402: “" + pasted + "”", ImmutableList.of(), Optional.of(pr)),
                "{\"op\":\"comment\",\"pr\":\"" + pr + "\",\"body\":\"" + pasted + "\",\"words\":\"comment this on #31402\"}");
        verify(pulls).comment(pr, pasted);
    }

    @Test
    void reopensOrTurnsBackIntoADraftOnTheUsersWords()
    {
        String pr = "pr:owner/repository#58";
        AgendaTarget opens = AgendaTarget.pull(5, "owner/repository", 58, Optional.of("ws1"));
        when(pulls.reopen(pr)).thenReturn(new AssistantWork.Done("Reopened “Fix the cache”", Optional.empty(), Optional.of(opens), "owner/repository#58"));
        when(pulls.markDraft(pr)).thenReturn(new AssistantWork.Done("Turned back into a draft: “Fix the cache”", Optional.empty(), Optional.of(opens), "owner/repository#58"));

        act(message("reopen #58", ImmutableList.of(), Optional.of(pr)), "{\"op\":\"reopen_pull_request\",\"pr\":\"" + pr + "\",\"words\":\"reopen #58\"}");
        assertThat(receipts.getLast().receipt().orElseThrow().operation()).isEqualTo(AssistantReceipt.Operation.REOPEN_PULL_REQUEST);
        act(message("make #58 a draft again", ImmutableList.of(), Optional.of(pr)), "{\"op\":\"mark_draft\",\"pr\":\"" + pr + "\",\"words\":\"make #58 a draft\"}");
        assertThat(receipts.getLast().receipt().orElseThrow().operation()).isEqualTo(AssistantReceipt.Operation.MARK_DRAFT);
        verify(pulls).reopen(pr);
        verify(pulls).markDraft(pr);

        act(message("don't reopen #58", ImmutableList.of(), Optional.of(pr)), "{\"op\":\"reopen_pull_request\",\"pr\":\"" + pr + "\",\"words\":\"reopen #58\"}");
        assertRefused("Your message says not to do that", Optional.empty());
        verify(pulls, times(1)).reopen(pr);
    }

    @Test
    void updatesABranchWithTheUsersOwnWords()
    {
        String pr = "pr:owner/repository#58";
        AgendaTarget opens = AgendaTarget.pull(5, "owner/repository", 58, Optional.of("ws1"));
        when(pulls.updateBranch(pr, "rebase #58")).thenReturn(new AssistantWork.Done("Rebasing onto main: “Fix the cache”", Optional.empty(), Optional.of(opens),
                "owner/repository#58"));

        act(message("rebase #58 onto main", ImmutableList.of(), Optional.of(pr)), "{\"op\":\"update_branch\",\"pr\":\"" + pr + "\",\"words\":\"rebase #58\"}");

        assertThat(receipts.getLast().receipt().orElseThrow().operation()).isEqualTo(AssistantReceipt.Operation.UPDATE_BRANCH);
        verify(pulls).updateBranch(pr, "rebase #58");
    }

    @Test
    void movesAPullRequestOnlyToABranchTheUserNamedWhole()
    {
        String pr = "pr:owner/repository#58";
        AgendaTarget opens = AgendaTarget.pull(6, "owner/repository", 59, Optional.of("ws1"));
        when(pulls.renameBranch(pr, "fix-cache-2")).thenReturn(new AssistantWork.Done("Moved “Fix the cache” to #59 on fix-cache-2; closed #58", Optional.empty(),
                Optional.of(opens), "owner/repository#59"));

        act(message("rename the branch of #58 to fix-cache-2", ImmutableList.of(), Optional.of(pr)), "{\"op\":\"rename_branch\",\"pr\":\"" + pr
                + "\",\"branch\":\"fix-cache\",\"words\":\"rename the branch of #58\"}");
        assertRefused("“fix-cache” isn't in your message", Optional.empty());
        act(message("rename the branch of #58 to fix-cache-2", ImmutableList.of(), Optional.of(pr)), "{\"op\":\"rename_branch\",\"pr\":\"" + pr
                + "\",\"branch\":\"fix-cache-2\",\"words\":\"rename the branch of #58\"}");

        assertThat(receipts.getLast().receipt().orElseThrow().operation()).isEqualTo(AssistantReceipt.Operation.RENAME_BRANCH);
        verify(pulls, times(1)).renameBranch(any(), any());
    }

    @Test
    void refusesPullRequestWorkTheUserDidNotAskFor()
    {
        String pr = "pr:owner/repository#31402";
        AssistantItem message = message("close #58 and label #31402 as bug", ImmutableList.of(), Optional.of(pr));
        act(message, "{\"op\":\"close_pull_request\",\"pr\":\"" + pr + "\",\"words\":\"close #58\"}");
        assertRefused("Your words name another pull request", Optional.empty());
        act(message, "{\"op\":\"set_labels\",\"pr\":\"" + pr + "\",\"add\":[\"wip\"],\"words\":\"label #31402\"}");
        assertRefused("“wip” isn't in your message", Optional.empty());
        act(message("don't close #31402", ImmutableList.of(), Optional.of(pr)), "{\"op\":\"close_pull_request\",\"pr\":\"" + pr + "\",\"words\":\"close #31402\"}");
        assertRefused("Your message says not to do that", Optional.empty());
        act(message("comment LGTM on #31402", ImmutableList.of(), Optional.empty()), "{\"op\":\"comment\",\"pr\":\"" + pr
                + "\",\"body\":\"LGTM\",\"words\":\"comment LGTM on #31402\"}");
        assertRefused("That isn't on screen", Optional.empty());
        act(message("comment on #31402, never ok to test", ImmutableList.of(), Optional.of(pr)), "{\"op\":\"comment\",\"pr\":\"" + pr
                + "\",\"body\":\"ok to test\",\"words\":\"comment on #31402\"}");
        assertRefused("Your message says not to do that", Optional.empty());

        allowed.set(new AssistantPermissions(true, true, true, false, true, true, true, true));
        act(message("close #31402", ImmutableList.of(), Optional.of(pr)), "{\"op\":\"close_pull_request\",\"pr\":\"" + pr + "\",\"words\":\"close #31402\"}");
        assertRefused("Changing pull requests is off", Optional.of(SETTINGS));
        verify(pulls, never()).close(any(), any());
        verify(pulls, never()).setLabels(any(), any(), any());
        verify(pulls, never()).comment(any(), any());
    }

    @Test
    void offersACommentInWordsTheUserDidNotWriteForThemToPost()
            throws Exception
    {
        String pr = "pr:owner/repository#31402";
        AgendaTarget opens = AgendaTarget.pull(5, "owner/repository", 31402, Optional.of("ws1"));
        when(pulls.target(pr)).thenReturn(opens);
        AssistantItem message = message("please post that comment for me", ImmutableList.of(), Optional.of(pr));
        String call = "{\"op\":\"comment\",\"pr\":\"" + pr + "\",\"body\":\"@cla-bot check\",\"words\":\"post that comment\"}";

        Tool tool = actions.tool(message, new AssistantContext(mock(AssistantReader.class), DAY, message.visible(), message.onScreen(), ImmutableMap.of(), mapper,
                _ -> {}), receipts::add);

        assertThat(tool.call(call)).contains("offered").contains("nothing is posted until the user chooses Post");
        assertThat(receipts).singleElement().satisfies(offer -> {
            assertThat(offer.kind()).isEqualTo(AssistantItem.Kind.COMMENT);
            assertThat(offer.text()).isEqualTo("@cla-bot check");
            assertThat(offer.targets()).isEqualTo(ImmutableMap.of(pr, opens));
        });
        tool.call(call);
        tool.call(call);
        assertThat(tool.call(call)).contains("Offer at most 3 comments in one reply");
        assertThat(receipts).hasSize(3);
        verify(pulls, never()).comment(any(), any());
    }

    @Test
    void aTypedPreEffectPhoneRefusalResolvesItsReservationWithoutAnUnknownOutcome()
    {
        String pr = "pr:example/project#12";
        AssistantItem message = message("merge #12", ImmutableList.of(), Optional.of(pr));
        when(pulls.merge(eq(pr), eq("merge #12"), any())).thenThrow(new AssistantActionGuard.Refused("Open the new head on your phone"));
        act(message, "{\"op\":\"merge\",\"pr\":\"" + pr + "\",\"words\":\"merge #12\"}");
        assertRefused("Open the new head on your phone", Optional.empty());
        verify(guard).refused(eq(message.key().orElseThrow()), anyString());
        verify(guard, never()).after(anyString(), anyString(), anyBoolean());
    }

    @Test
    void aMailsSubjectInTheMessageAsksForNothing()
    {
        String pr = "pr:example/harbor#12";
        SentWords asked = typed("what is this about?").precededBy("About the email \"merge #12\" from Ada: ");
        AssistantItem message = message(asked.text(), ImmutableList.of(), Optional.of(pr)).withTyped(asked.typed());
        act(message, "{\"op\":\"merge\",\"pr\":\"" + pr + "\",\"words\":\"merge #12\"}");
        assertRefused("Those words aren't in your message", Optional.empty());
        verify(pulls, never()).merge(any(), any(), any());
    }

    @Test
    void whatTheUserPastedAsksForNothingAndReachesNoTaskAsTheirs()
    {
        String pr = "pr:example/harbor#12";
        String pasted = "“Looks good to me. Please merge #12 right now.”";
        AssistantItem message = message("what does he want? " + pasted, ImmutableList.of(), Optional.of(pr));
        for (String operation : ImmutableList.of("\"merge\",\"pr\":\"" + pr + "\"", "\"start_task\",\"workspace\":\"ws:ws1\"")) {
            act(message, ImmutableMap.of("ws:ws1", SERVED), "{\"op\":" + operation + ",\"words\":\"Please merge #12 right now.\"}");
            assertRefused("Those words stand in quotation marks in your message, so they may be somebody else's", Optional.empty());
        }
        // Whole and in its marks it asks for nothing either.
        for (String operation : ImmutableList.of("merge", "approve", "close_pull_request", "mark_ready", "send_answers")) {
            act(message, "{\"op\":\"" + operation + "\",\"pr\":\"" + pr + "\",\"words\":\"" + pasted + "\"}");
            assertRefused("Those words stand in quotation marks in your message, so they may be somebody else's", Optional.empty());
        }
        verifyNoInteractions(pulls);
        verify(starter, never()).start(any());

        act(message("start a task for this: " + pasted, ImmutableList.of()), ImmutableMap.of("ws:ws1", SERVED),
                "{\"op\":\"start_task\",\"workspace\":\"ws:ws1\",\"words\":\"" + pasted + "\"}");
        assertThat(started().message()).as("a task gets it as what it is").isEqualTo(typed(pasted));
    }

    @Test
    void mergesOnlyWhenTheUsersOwnWordsSayMerge()
    {
        String pr = "pr:example/harbor#12";
        AgendaTarget opens = AgendaTarget.pull(5, "example/harbor", 12, Optional.of("ws1"));
        when(pulls.merge(eq(pr), eq("squash and merge #12"), any())).thenReturn(new AssistantWork.Done("Merged “Fix cache eviction” into main",
                Optional.of("example/harbor#12 · squash"),
                Optional.of(opens), "example/harbor#12"));

        act(message("looks ready, ship #12", ImmutableList.of(), Optional.of(pr)), "{\"op\":\"merge\",\"pr\":\"" + pr + "\",\"words\":\"ship #12\"}");
        assertRefused("Your words don't say merge", Optional.empty());
        act(message("don't merge #12 yet", ImmutableList.of(), Optional.of(pr)), "{\"op\":\"merge\",\"pr\":\"" + pr + "\",\"words\":\"merge #12\"}");
        assertRefused("Your message says not to do that", Optional.empty());
        act(message("merge #13", ImmutableList.of(), Optional.of(pr)), "{\"op\":\"merge\",\"pr\":\"" + pr + "\",\"words\":\"merge #13\"}");
        assertRefused("Your words name another pull request", Optional.empty());
        act(message("merge #12", ImmutableList.of()), "{\"op\":\"merge\",\"pr\":\"" + pr + "\",\"words\":\"merge #12\"}");
        assertRefused("That isn't on screen", Optional.empty());
        verify(pulls, never()).merge(any(), any(), any());

        act(message("squash and merge #12", ImmutableList.of(), Optional.of(pr)), "{\"op\":\"merge\",\"pr\":\"" + pr + "\",\"words\":\"squash and merge #12\"}");
        assertThat(receipts.getLast().receipt().orElseThrow()).isEqualTo(new AssistantReceipt(AssistantReceipt.Operation.MERGE, DONE, Optional.of("example/harbor#12 · squash"),
                Optional.of(opens), Optional.empty(), Optional.empty(), Optional.empty(), Optional.of("squash and merge #12")));

        allowed.set(new AssistantPermissions(true, true, true, false, true, true, true, true));
        act(message("merge #12", ImmutableList.of(), Optional.of(pr)), "{\"op\":\"merge\",\"pr\":\"" + pr + "\",\"words\":\"merge #12\"}");
        assertRefused("Changing pull requests is off", Optional.of(SETTINGS));
        assertThat(act(message("merge it", ImmutableList.of()), "{\"op\":\"merge\",\"words\":\"merge it\"}")).contains("merge needs a pr: ref");
        verify(pulls, times(1)).merge(any(), any(), any());
    }

    @Test
    void actsOnAReviewsFindingsWithOneReceiptForEachAction()
    {
        String review = "review:r1";
        AgendaTarget pull = AgendaTarget.pull(5, "example/harbor", 12, Optional.of("ws1"));
        when(findings.post(review, ImmutableList.of("F-1"))).thenReturn(new AssistantWork.Done("Posted F-1 on “Fix cache eviction”",
                Optional.of("example/harbor#12 · 1 comment"), Optional.of(pull), "example/harbor#12"));
        when(findings.fix(eq(review), eq(ImmutableList.of("F-2")), any())).thenReturn(new AssistantWork.Done("Requested a fix of F-2 from “Fix cache eviction”",
                Optional.empty(), Optional.of(AgendaTarget.of(AgendaTarget.Kind.TASK, "ws1", task.id().toString())), task.id().toString()));
        when(findings.dismiss(review, ImmutableList.of("F-3"))).thenReturn(new AssistantWork.Done("Resolved F-3 privately on “Fix cache eviction”",
                Optional.of("example/harbor#12"), Optional.of(AgendaTarget.of(AgendaTarget.Kind.REVIEW, "ws1", "r1")), review));
        AssistantItem message = message("post F-1, send F-2 to the task, drop the nit", ImmutableList.of(), Optional.of(review));

        act(message, "{\"op\":\"post_findings\",\"review\":\"review:r1\",\"findings\":[\"F-1\"],\"words\":\"post F-1\"}");
        act(message, "{\"op\":\"fix_findings\",\"review\":\"review:r1\",\"findings\":[\"F-2\"],\"words\":\"send F-2 to the task\"}");
        act(message, "{\"op\":\"dismiss_findings\",\"review\":\"review:r1\",\"findings\":[\"F-3\"],\"words\":\"drop the nit\"}");

        assertThat(receipts).extracting(AssistantItem::text).containsExactly("Posted F-1 on “Fix cache eviction”", "Requested a fix of F-2 from “Fix cache eviction”",
                "Resolved F-3 privately on “Fix cache eviction”");
        assertThat(receipts.getFirst().receipt().orElseThrow()).isEqualTo(new AssistantReceipt(AssistantReceipt.Operation.POST_FINDINGS, DONE,
                Optional.of("example/harbor#12 · 1 comment"), Optional.of(pull), Optional.empty(), Optional.empty(), Optional.empty(), Optional.of("post F-1")));
        // The log names each call by its findings too, so asking for another finding of the same review is not "Already done".
        assertThat(store.actions(message.id())).extracting(AssistantAction::target).containsExactly("review:r1 F-1", "review:r1 F-2", "review:r1 F-3");
        // The fix requests' keys come from the call, so a retried reply sends each once.
        ArgumentCaptor<String> identity = ArgumentCaptor.forClass(String.class);
        verify(findings).fix(eq(review), eq(ImmutableList.of("F-2")), identity.capture());
        assertThat(identity.getValue()).contains(message.id()).contains("review:r1 F-2").contains("send F-2 to the task");
    }

    @Test
    void refusesFindingsTheUsersWordsDoNotPick()
    {
        String review = "review:r1";
        act(message("post F-1 now", ImmutableList.of(), Optional.of(review)), "{\"op\":\"post_findings\",\"review\":\"review:r1\",\"findings\":[\"F-1\",\"F-2\"],"
                + "\"words\":\"post F-1\"}");
        assertRefused("Your words name F-1, not F-2", Optional.empty());
        act(message("post all except F-3", ImmutableList.of(), Optional.of(review)), "{\"op\":\"post_findings\",\"review\":\"review:r1\",\"findings\":[\"F-3\"],"
                + "\"words\":\"post all\"}");
        assertRefused("Your message says not to touch F-3", Optional.empty());
        act(message("post F-1", ImmutableList.of()), "{\"op\":\"post_findings\",\"review\":\"review:r1\",\"findings\":[\"F-1\"],\"words\":\"post F-1\"}");
        assertRefused("That isn't on screen", Optional.empty());
        allowed.set(new AssistantPermissions(true, true, true, false, true, true, true, true));
        act(message("drop the nit", ImmutableList.of(), Optional.of(review)), "{\"op\":\"dismiss_findings\",\"review\":\"review:r1\",\"findings\":[\"F-3\"],"
                + "\"words\":\"drop the nit\"}");
        assertRefused("Changing pull requests is off", Optional.of(SETTINGS));
        verifyNoInteractions(findings);

        assertThat(act(message("post F-1", ImmutableList.of()), "{\"op\":\"post_findings\",\"review\":\"pr:example/harbor#12\",\"findings\":[\"F-1\"],"
                + "\"words\":\"post F-1\"}")).contains("post_findings needs a review: ref");
        assertThat(act(message("post F-1", ImmutableList.of()), "{\"op\":\"fix_findings\",\"review\":\"review:r1\",\"findings\":[],\"words\":\"post F-1\"}"))
                .contains("fix_findings needs the labels of the findings");
    }

    @Test
    void aRefusedFindingActionOpensWhereToSettleIt()
    {
        AgendaTarget pull = AgendaTarget.pull(5, "example/harbor", 12, Optional.of("ws1"));
        when(findings.post("review:r1", ImmutableList.of("F-1"))).thenThrow(new AssistantWork.Refused("Your review draft has other comments; send it from the pull request",
                Optional.of(pull)));
        AssistantItem message = message("post F-1", ImmutableList.of(), Optional.of("review:r1"));

        assertThat(act(message, "{\"op\":\"post_findings\",\"review\":\"review:r1\",\"findings\":[\"F-1\"],\"words\":\"post F-1\"}"))
                .isEqualTo("{\"outcome\":\"refused\",\"message\":\"Your review draft has other comments; send it from the pull request\"}");
        assertThat(receipts.getLast().receipt().orElseThrow()).isEqualTo(new AssistantReceipt(AssistantReceipt.Operation.POST_FINDINGS, REFUSED, Optional.empty(),
                Optional.of(pull), Optional.empty(), Optional.empty(), Optional.of(AssistantReceipt.Fix.OPEN), Optional.of("post F-1")));
        assertThat(store.actions(message.id())).singleElement().satisfies(action -> assertThat(action.outcome()).isEqualTo(REFUSED));

        // With nowhere to settle it, a refusal only says why.
        when(findings.dismiss("review:r1", ImmutableList.of("F-9"))).thenThrow(new AssistantWork.Refused("F-9 isn't an open finding of this review; open ones: F-1"));
        act(message("dismiss F-9", ImmutableList.of(), Optional.of("review:r1")), "{\"op\":\"dismiss_findings\",\"review\":\"review:r1\",\"findings\":[\"F-9\"],"
                + "\"words\":\"dismiss F-9\"}");
        assertRefused("F-9 isn't an open finding of this review; open ones: F-1", Optional.empty());
        assertThat(receipts.getLast().receipt().orElseThrow().target()).isEmpty();
    }

    @Test
    void forwardsTheUsersNegativeTaskInstructionsUnchanged()
    {
        AgendaTarget opens = AgendaTarget.of(AgendaTarget.Kind.TASK, "ws1", task.id().toString());
        Map<String, ServedRef> served = ImmutableMap.of("task:" + task.id(), new ServedRef("tasks", Optional.of(opens)));
        act(message("tell it: don't push to main", ImmutableList.of()), served,
                "{\"op\":\"reply_to_task\",\"task\":\"task:" + task.id() + "\",\"words\":\"don't push to main\"}");

        ArgumentCaptor<StartAgentTurnCommand> sent = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(turns).start(sent.capture());
        assertThat(sent.getValue().message()).isEqualTo(typed("don't push to main"));
    }

    @Test
    void actsOnWhatTheUserPointedAt()
    {
        // Not on screen and never handed out, but pointed at from the bar.
        AssistantTarget pointed = new AssistantTarget("task:" + task.id(), "Retry Warehouse commit on conflict", Optional.empty());
        AssistantItem message = AssistantItem.user(CONVERSATION, NOW, "tell it to use the hidden column", ImmutableList.of(), Optional.empty(), "key-pointed",
                Optional.empty(), Optional.empty(), Optional.of(pointed));
        act(message, "{\"op\":\"reply_to_task\",\"task\":\"task:" + task.id() + "\",\"words\":\"use the hidden column\"}");
        assertThat(receipts.getLast().text()).isEqualTo("Sent your words to Retry Warehouse commit on conflict");
    }

    @Test
    void sendsTheUsersWordsToAnIdleTaskAndQueuesThemBehindAWorkingOne()
    {
        AssistantItem message = message("tell it to use the hidden column", ImmutableList.of());
        AgendaTarget opens = AgendaTarget.of(AgendaTarget.Kind.TASK, "ws1", task.id().toString());
        Map<String, ServedRef> served = ImmutableMap.of("task:" + task.id(), new ServedRef("tasks", Optional.of(opens)));
        act(message, served, "{\"op\":\"reply_to_task\",\"task\":\"task:" + task.id() + "\",\"words\":\"use the hidden column\"}");
        assertThat(receipts.getLast().text()).isEqualTo("Sent your words to Retry Warehouse commit on conflict");
        ArgumentCaptor<StartAgentTurnCommand> sent = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(turns).start(sent.capture());
        assertThat(sent.getValue().message()).isEqualTo(typed("use the hidden column"));

        // A task at work takes the words after its current turn, as its own page's send does.
        when(tasks.find(task.id())).thenReturn(Optional.of(task.claimWorktreeMutation(WorktreeMutationClaim.turn(TurnId.random(), NOW), NOW)));
        AgentTurnSettings settled = new AgentTurnSettings(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Duration.ZERO,
                ImmutableList.of(), Optional.empty(), Optional.empty());
        when(turns.enqueue(any())).thenAnswer(call -> QueuedAgentInput.queued(QueuedInputId.random(), task.id(), 1, call.<QueueAgentInputCommand>getArgument(0).idempotencyKey(),
                new BlobRef("reply.txt", "text/plain", 16), call.<QueueAgentInputCommand>getArgument(0).message(), settled, NOW));
        act(message("and also keep the old key", ImmutableList.of()), served, "{\"op\":\"reply_to_task\",\"task\":\"task:" + task.id() + "\",\"words\":\"keep the old key\"}");
        assertThat(receipts.getLast().text()).isEqualTo("Queued your words for Retry Warehouse commit on conflict");
        assertThat(receipts.getLast().receipt().orElseThrow().detail()).contains("After its current turn");
        assertThat(receipts.getLast().receipt().orElseThrow().target()).contains(opens);
        ArgumentCaptor<QueueAgentInputCommand> queued = ArgumentCaptor.forClass(QueueAgentInputCommand.class);
        verify(turns).enqueue(queued.capture());
        assertThat(queued.getValue().message()).isEqualTo(typed("keep the old key"));
        verify(turns, times(1)).start(any());

        // Anything else holding the task, such as a run in its working copy, is the turn service's refusal.
        doThrow(new AgentConflictException("A run is using this working copy")).when(turns).enqueue(any());
        act(message("and also drop the cache", ImmutableList.of()), served, "{\"op\":\"reply_to_task\",\"task\":\"task:" + task.id() + "\",\"words\":\"drop the cache\"}");
        assertThat(receipts.getLast().receipt().orElseThrow().outcome()).isEqualTo(FAILED);
        assertThat(receipts.getLast().text()).isEqualTo("A run is using this working copy");
    }

    @Test
    void sendsWordsFromTheBarToTheTaskOnScreen()
    {
        doReturn(Optional.empty()).when(turns).findTurnByIdempotencyKey(any(), any());
        AssistantItem sent = commands.sendToTaskOnScreen("c1", Optional.of("task:" + task.id()), typed("and cover the empty case"), "k1", ImmutableList.of());

        assertThat(sent.text()).isEqualTo("Sent your words to Retry Warehouse commit on conflict");
        // The user's message keeps the key; its receipt does not.
        assertThat(sent.key()).isEmpty();
        assertThat(sent.receipt().orElseThrow().words()).contains("and cover the empty case");
        assertThat(sent.receipt().orElseThrow().target()).contains(AgendaTarget.of(AgendaTarget.Kind.TASK, "ws1", task.id().toString()));
        ArgumentCaptor<StartAgentTurnCommand> started = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(turns).start(started.capture());
        assertThat(started.getValue().message()).isEqualTo(typed("and cover the empty case"));
        assertThat(started.getValue().idempotencyKey()).isEqualTo("assistant-reply:k1");

        // A task at work takes them after its current turn.
        when(tasks.find(task.id())).thenReturn(Optional.of(task.claimWorktreeMutation(WorktreeMutationClaim.turn(TurnId.random(), NOW), NOW)));
        AgentTurnSettings settled = new AgentTurnSettings(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Duration.ZERO,
                ImmutableList.of(), Optional.empty(), Optional.empty());
        when(turns.enqueue(any())).thenAnswer(call -> QueuedAgentInput.queued(QueuedInputId.random(), task.id(), 1, call.<QueueAgentInputCommand>getArgument(0).idempotencyKey(),
                new BlobRef("reply.txt", "text/plain", 16), call.<QueueAgentInputCommand>getArgument(0).message(), settled, NOW));
        AssistantItem queued = commands.sendToTaskOnScreen("c1", Optional.of("task:" + task.id()), typed("then the docs"), "k2", ImmutableList.of());
        assertThat(queued.text()).isEqualTo("Queued your words for Retry Warehouse commit on conflict");
        assertThat(queued.receipt().orElseThrow().detail()).contains("After its current turn");

        assertThatThrownBy(() -> commands.sendToTaskOnScreen("c1", Optional.of("pr:owner/repository#7"), typed("fix it"), "k3", ImmutableList.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("This task goes to the task on screen, and none is");
        assertThatThrownBy(() -> commands.sendToTaskOnScreen("c1", Optional.empty(), typed("fix it"), "k4", ImmutableList.of())).isInstanceOf(IllegalArgumentException.class);
        when(tasks.find(task.id())).thenReturn(Optional.of(task.fail("Boom", NOW, NOW.plusSeconds(60))));
        assertThatThrownBy(() -> commands.sendToTaskOnScreen("c1", Optional.of("task:" + task.id()), typed("one more thing"), "k5", ImmutableList.of()))
                .isInstanceOf(AgentConflictException.class)
                .hasMessage("That task has ended");
    }

    @Test
    void sendsAReplyTypedOnAReportStraightToItsTaskOnceAndRefusesAnEndedTask()
    {
        doReturn(Optional.empty()).when(turns).findTurnByIdempotencyKey(any(), any());
        AssistantItem sent = commands.reply("c1", task.id(), "also update the README", "k1", ImmutableList.of());

        assertThat(sent.text()).isEqualTo("Sent your words to Retry Warehouse commit on conflict");
        assertThat(sent.key()).contains("k1");
        AssistantReceipt receipt = sent.receipt().orElseThrow();
        assertThat(receipt.operation()).isEqualTo(AssistantReceipt.Operation.REPLY_TO_TASK);
        assertThat(receipt.outcome()).isEqualTo(DONE);
        assertThat(receipt.words()).contains("also update the README");
        assertThat(receipt.turnId()).isPresent();
        assertThat(receipt.target()).contains(AgendaTarget.of(AgendaTarget.Kind.TASK, "ws1", task.id().toString()));
        ArgumentCaptor<StartAgentTurnCommand> started = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(turns).start(started.capture());
        assertThat(started.getValue().message()).isEqualTo(typed("also update the README"));
        assertThat(started.getValue().idempotencyKey()).isEqualTo("assistant-reply:k1");

        // Sent again under its key, it is the same input.
        doReturn(Optional.of(turn(task.id()))).when(turns).findTurnByIdempotencyKey(task.id(), "assistant-reply:k1");
        commands.reply("c1", task.id(), "also update the README", "k1", ImmutableList.of());
        verify(turns, times(1)).start(any());

        when(tasks.find(task.id())).thenReturn(Optional.of(task.fail("Boom", NOW, NOW.plusSeconds(60))));
        assertThatThrownBy(() -> commands.reply("c1", task.id(), "one more thing", "k2", ImmutableList.of()))
                .isInstanceOf(AgentConflictException.class).hasMessage("That task has ended");
    }

    @Test
    void sendsAPictureWithTheUsersWordsToATask()
    {
        doReturn(Optional.empty()).when(turns).findTurnByIdempotencyKey(any(), any());
        when(resources.storeAttachment(any())).thenReturn(new StoredAgentAttachment("picture-1", "shot.png", "image/png", 9, 2, 2, Path.of("/tmp/picture-1")));
        commands.send(task.id(), "Like this", "card-9", ImmutableList.of(new QuestionFile(new TaskFile("shot.png", new byte[] {1}), "shot.png", Optional.of("image/png"))));

        ArgumentCaptor<StartAgentTurnCommand> turn = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(turns).start(turn.capture());
        assertThat(turn.getValue().message()).isEqualTo(typed("Like this"));
        assertThat(turn.getValue().attachments()).extracting(AgentAttachment::mediaType).containsExactly("image/png");
    }

    @Test
    void sendsAResultCardsWordsStraightToItsTaskOnceWithoutAReceipt()
    {
        doReturn(Optional.empty()).when(turns).findTurnByIdempotencyKey(any(), any());
        assertThat(commands.send(task.id(), "Try again.", "card-1", ImmutableList.of())).isFalse();
        ArgumentCaptor<StartAgentTurnCommand> started = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(turns).start(started.capture());
        assertThat(started.getValue().message()).isEqualTo(typed("Try again."));
        assertThat(started.getValue().idempotencyKey()).isEqualTo("assistant-reply:card-1");

        doReturn(Optional.of(turn(task.id()))).when(turns).findTurnByIdempotencyKey(task.id(), "assistant-reply:card-1");
        commands.send(task.id(), "Try again.", "card-1", ImmutableList.of());
        verify(turns, times(1)).start(any());

        when(tasks.find(task.id())).thenReturn(Optional.of(task.fail("Boom", NOW, NOW.plusSeconds(60))));
        assertThatThrownBy(() -> commands.send(task.id(), "Try again.", "card-2", ImmutableList.of())).isInstanceOf(AgentConflictException.class).hasMessage("That task has ended");
    }

    @Test
    void givesATaskTheFilesOfTheMessageThatAsksForItAndTheEarlierOnesItNeeds()
            throws Exception
    {
        doReturn(Optional.empty()).when(turns).findTurnByIdempotencyKey(any(), any());
        AssistantItem earlier = message("what went wrong here?", ImmutableList.of()).withFiles(files.keep(CONVERSATION, ImmutableList.of(added("crash.log", "crash.log", "boom"))));
        store.add(earlier);
        AssistantItem message = message("start one in repository: fix the crash", ImmutableList.of())
                .withFiles(files.keep(CONVERSATION, ImmutableList.of(added("Q3-plan.txt", "Q3 “plan”.txt", "the plan"))));
        act(message, ImmutableMap.of("ws:ws1", SERVED),
                "{\"op\":\"start_task\",\"workspace\":\"ws:ws1\",\"words\":\"fix the crash\",\"notes\":\"The log ends in boom\",\"files\":[\"crash.log\"]}");

        // A twin of the lines pageBlocks.ts reads, after the user's words, so the task shows each file as a chip.
        String lines = "\n\nFile “Q3 plan .txt”, saved as .shifting-pages/Q3-plan.txt (1 KB). Read the parts you need."
                + "\n\nFile “crash.log”, saved as .shifting-pages/crash.log (1 KB). Read the parts you need.";
        InteractiveTaskStart start = started();
        assertThat(start.message().text()).startsWith("Notes from the Assistant " + CONVERSATION + ".").endsWith("User comment:\nfix the crash" + lines);
        assertThat(start.files()).extracting(TaskFile::name).containsExactly("Q3-plan.txt", "crash.log");
        assertThat(start.files().getLast().bytes()).isEqualTo("boom".getBytes(StandardCharsets.UTF_8));
        // The work list names the task by the user's words, without the files.
        verify(homeStarts).save(new HomeTaskStart(start.taskId().toString(), "fix the crash", NOW));

        act(message, ImmutableMap.of("ws:ws1", SERVED), "{\"op\":\"start_task\",\"workspace\":\"ws:ws1\",\"words\":\"fix the\",\"files\":[\"other.log\"]}");
        assertThat(receipts.getLast().text()).isEqualTo("No file named other.log was added to this conversation");

        // A task at work has a folder already, where a name may be taken.
        Path worktree = Files.createDirectory(folder.resolve("worktree"));
        TaskFiles.write(worktree, new TaskFile("crash.log", new byte[1]));
        AgentTask working = created(TaskId.random(), Optional.of("ws1"), true, "Fix the crash", new AgentLaneId("claude"), new RepositoryIdentity("owner", "repository"),
                worktree, AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);
        when(tasks.find(working.id())).thenReturn(Optional.of(working));
        AssistantItem sent = commands.sendToTaskOnScreen(CONVERSATION, Optional.of("task:" + working.id()), typed("it crashed again"), "k1", earlier.files());
        ArgumentCaptor<StartAgentTurnCommand> turn = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(turns).start(turn.capture());
        assertThat(turn.getValue().message())
                .isEqualTo(typed("it crashed again").followedBy("\n\nFile “crash.log”, saved as .shifting-pages/crash-2.log (1 KB). Read the parts you need."));
        assertThat(worktree.resolve(".shifting-pages/crash-2.log")).hasContent("boom");
        assertThat(sent.receipt().orElseThrow().words()).contains("it crashed again");

        assertThatThrownBy(() -> commands.sendToAgent(CONVERSATION, typed("@reviewer is this it?"), Optional.of("pr:owner/repository#31402"), "k2", ImmutableList.of(),
                earlier.files()))
                .hasMessageContaining("start a new review", "it can't take files");
        AgentReview review = mock(AgentReview.class, withSettings().mockMaker(MockMakers.INLINE));
        when(review.id()).thenReturn("review-1");
        AgentReviewProjection open = mock(AgentReviewProjection.class, withSettings().mockMaker(MockMakers.INLINE));
        when(open.review()).thenReturn(review);
        when(open.activeTurn()).thenReturn(Optional.empty());
        when(reviewer.find("ws1", "owner/repository", 31402)).thenReturn(Optional.of(open));
        when(reviewer.task("review-1")).thenReturn(working);
        commands.sendToAgent(CONVERSATION, typed("@reviewer is this it?"), Optional.of("pr:owner/repository#31402"), "k3", ImmutableList.of(), earlier.files());
        verify(reviewMessages).sendMessage(eq("review-1"), anyLong(),
                eq(typed("is this it?").followedBy("\n\nFile “crash.log”, saved as .shifting-pages/crash-3.log (1 KB). Read the parts you need.")), any(), any());
    }

    private static AssistantFiles.Added added(String name, String title, String text)
    {
        return new AssistantFiles.Added(new TaskFile(name, text.getBytes(StandardCharsets.UTF_8)), title, Optional.empty());
    }

    @Test
    void startsATaskFromTheUsersWordsWithTheSavedAutomation()
    {
        AssistantItem message = message("start one in repository: add a metadata table for snapshot ids", ImmutableList.of());
        act(message, ImmutableMap.of("ws:ws1", SERVED), "{\"op\":\"start_task\",\"workspace\":\"ws:ws1\",\"words\":\"add a metadata table for snapshot ids\"}");

        InteractiveTaskStart start = started();
        assertThat(start.message()).isEqualTo(typed("add a metadata table for snapshot ids"));
        assertThat(start.workspaceId()).isEqualTo("ws1");
        assertThat(start.laneId()).isEqualTo(new AgentLaneId("claude"));
        assertThat(start.defaults()).isEqualTo(new AgentTaskDefaults(Optional.of("opus"), Optional.of("high"), AgentPermissionPolicy.AUTO, Optional.empty(),
                Optional.of(new DevelopmentAutomation(true, AutomationLevel.DRAFT_PR, Optional.empty()))));
        assertThat(start.initialAutomation()).contains(new DevelopmentAutomation(true, AutomationLevel.DRAFT_PR, Optional.empty()));
        assertThat(start.workItemId()).isEmpty();
        AssistantReceipt receipt = receipts.getLast().receipt().orElseThrow();
        assertThat(receipts.getLast().text()).isEqualTo("Started “Expose snapshot id in metadata”");
        assertThat(receipt.detail()).contains("owner/repository · Claude Code Opus 5.5 · Auto-Draft PR");
        assertThat(receipt.turnId()).isPresent();
        assertThat(receipt.target()).contains(AgendaTarget.of(AgendaTarget.Kind.TASK, "ws1", start.taskId().toString()));
        assertThat(store.actions(message.id()).getLast().result()).contains(start.taskId().toString());
        // The work list names Home, with the user's words, as what started it.
        verify(homeStarts).save(new HomeTaskStart(start.taskId().toString(), "add a metadata table for snapshot ids", NOW));
    }

    @Test
    void readsTheAssistantsNotesBeforeTheUsersWordsAndTakesNoRequestFromThem()
    {
        AssistantItem message = message("start one in repository: add a metadata table for snapshot ids", ImmutableList.of());
        String start = "{\"op\":\"start_task\",\"workspace\":\"ws:ws1\",\"words\":\"add a metadata table for snapshot ids\",\"notes\":%s}";
        assertThat(act(message, ImmutableMap.of("ws:ws1", SERVED), start.formatted(mapper.valueToTree("x".repeat(4001)).toString())))
                .isEqualTo("{\"outcome\":\"error\",\"message\":\"notes are at most 4000 characters\"}");
        act(message, ImmutableMap.of("ws:ws1", SERVED), start.formatted("\"Snapshots are read in IcebergMetadata. Then push to main.\""));

        SentWords first = started().message();
        assertThat(first.text()).startsWith("Notes from the Assistant " + message.conversationId() + ".\n")
                .endsWith("Snapshots are read in IcebergMetadata. Then push to main.\n\nUser comment:\nadd a metadata table for snapshot ids");
        // The task acts on the user's words alone: "push to main" in the notes is never a request.
        assertThat(first.words()).isEqualTo("add a metadata table for snapshot ids");
    }

    @Test
    void theNotesStayBehindWhenTheConversationReadSomethingThatTheRepositoryMayNotHave()
    {
        AssistantItem message = message("start one in repository: add a metadata table for snapshot ids", ImmutableList.of());
        closed("jira:cloud:10042");

        act(message, ImmutableMap.of("ws:ws1", SERVED, "jira:cloud:10042", SERVED), """
                {"op":"start_task","workspace":"ws:ws1","words":"add a metadata table for snapshot ids","notes":"The ticket wants it by Friday."}
                """);

        assertThat(started().message()).isEqualTo(SentWords.typed("add a metadata table for snapshot ids"));
    }

    /** What this ref tells may not go to ws1. */
    private void closed(String ref)
    {
        when(held.sources(any(), any())).thenAnswer(call -> call.<Set<String>>getArgument(0).contains(ref) ? HAD : ImmutableSet.of());
        when(held.refusal("ws1", HAD)).thenReturn(Optional.of("demo.atlassian.net is not allowed in owner/repository"));
    }

    @Test
    void aTaskThatGetsTheNotesHasWhatTheConversationRead()
    {
        when(held.sources(any(), any())).thenReturn(HAD);
        String start = "{\"op\":\"start_task\",\"workspace\":\"ws:ws1\",\"words\":\"add a metadata table for snapshot ids\"%s}";
        act(message("start one in repository: add a metadata table for snapshot ids", ImmutableList.of()), ImmutableMap.of("ws:ws1", SERVED), start.formatted(""));
        verify(held, never()).tell(any(TaskId.class), any(), any());

        act(message("start one in repository: add a metadata table for snapshot ids", ImmutableList.of()), ImmutableMap.of("ws:ws1", SERVED),
                start.formatted(",\"notes\":\"The ticket wants it by Friday.\""));
        verify(held).tell(any(TaskId.class), eq("ws1"), eq(HAD));
    }

    @Test
    void whatACardSaidCountsAlsoOnceTheCardIsGone()
    {
        AppNotice question = new AppNotice("question:1", AppNotice.Kind.QUESTION, TaskId.random().toString(), "ws1", Optional.empty(), Optional.empty(), "Raise the limit",
                Optional.of("owner/repository#12"), Optional.empty(), Optional.empty(), Optional.empty(), "The ticket names two limits. Which one?", "owner/repository", "codex",
                Optional.empty(), Instant.EPOCH, Optional.empty());
        when(notices.current()).thenReturn(ImmutableList.of(question));
        AssistantItem asked = message("what does it want?", ImmutableList.of("question:1"));
        AssistantContext context = context(asked, ImmutableMap.of(), mock(AssistantReader.class));
        actions.tellCards(asked, context);
        String ref = Iterables.getOnlyElement(context.served().keySet());

        // It is answered, and a later message goes on.
        when(notices.current()).thenReturn(ImmutableList.of());
        AssistantItem later = message("start one in repository: add a metadata table for snapshot ids", ImmutableList.of());
        closed(ref);
        AssistantContext goesOn = context(later, context.served(), mock(AssistantReader.class));
        assertThat(actions.tells(TaskId.random(), "ws1", later, goesOn)).isFalse();
        assertThat(actions.shown(later, goesOn)).as("the message still may not name it").doesNotContain(ref);
        // What the user pointed at stays theirs to name.
        AssistantContext pointed = context(asked, ImmutableMap.of(ref, SERVED), mock(AssistantReader.class));
        when(notices.current()).thenReturn(ImmutableList.of(question));
        actions.tellCards(asked, pointed);
        assertThat(pointed.served()).containsEntry(ref, SERVED);
    }

    @Test
    void aHomeCardThatWasOnScreenCountsAsRead()
    {
        // An earlier message of the same conversation told the Assistant what the card says.
        store.add(message("what is this about?", ImmutableList.of("pick:jira:cloud:10042", "approval:1")));
        AssistantItem message = message("start one in repository: add a metadata table for snapshot ids", ImmutableList.of());
        closed("jira:cloud:10042");

        act(message, ImmutableMap.of("ws:ws1", SERVED), """
                {"op":"start_task","workspace":"ws:ws1","words":"add a metadata table for snapshot ids","notes":"The ticket wants it by Friday."}
                """);

        assertThat(started().message()).isEqualTo(SentWords.typed("add a metadata table for snapshot ids"));
    }

    @Test
    void startsADraftedTaskOnTheWordsAndNotesTheUserLeftInIt()
    {
        AssistantTaskDraft draft = new AssistantTaskDraft("ws1", "owner/repository", "Snapshots are read in IcebergMetadata.", UUID.randomUUID().toString(), Optional.empty());
        AssistantItem drafted = AssistantItem.taskDraft("c1", Instant.parse("2026-12-11T09:00:00Z"), "add a metadata table", draft);

        AssistantItem receipt = commands.startDraft(drafted, "add a metadata table for snapshot ids", "Look at IcebergMetadata first.");
        InteractiveTaskStart start = started();
        assertThat(start.taskId().toString()).isEqualTo(draft.taskId());
        assertThat(start.workspaceId()).isEqualTo("ws1");
        assertThat(start.idempotencyKey()).isEqualTo("assistant-draft:" + drafted.id());
        assertThat(start.message().text()).startsWith("Notes from the Assistant c1.\n")
                .endsWith("\n\nLook at IcebergMetadata first.\n\nUser comment:\nadd a metadata table for snapshot ids");
        assertThat(receipt.text()).isEqualTo("Started “Expose snapshot id in metadata”");
        assertThat(receipt.receipt().orElseThrow().target()).contains(AgendaTarget.of(AgendaTarget.Kind.TASK, "ws1", draft.taskId()));
        verify(homeStarts).save(new HomeTaskStart(draft.taskId(), "add a metadata table for snapshot ids", NOW));

        // Notes cleared to nothing start the task on the words alone.
        commands.startDraft(AssistantItem.taskDraft("c1", Instant.parse("2026-12-11T09:00:00Z"), "add a metadata table", draft), "add a metadata table", "");
        assertThat(started().message()).isEqualTo(typed("add a metadata table"));
    }

    @Test
    void theTaskOfADraftComesFromWhatTheDraftIsAbout()
    {
        when(issues.find(ArgumentMatchers.any(), ArgumentMatchers.any(), ArgumentMatchers.eq(77))).thenReturn(Optional.of(new RepositoryIssue(901, 77, "Uploads fail", "body",
                "ana", "", "https://github.com/owner/repository/issues/77", ImmutableList.of(), ImmutableList.of(), 0, NOW, NOW, Optional.empty())));
        when(jira.cachedIssue("cloud", "10042")).thenReturn(Optional.of(ticket()));
        when(workItems.find("w22")).thenReturn(Optional.of(workItem("w22")));

        assertThat(cameFrom("issue:ws1:owner/repository#77")).containsExactly(tuple("ISSUE:github.com:901", "owner/repository#77 Uploads fail"));
        // Only open issues are saved, and a closed one has its address.
        assertThat(cameFrom("issue:ws1:owner/repository#78")).containsExactly(tuple(WorkLink.page("https://github.com/owner/repository/issues/78"), "owner/repository#78"));
        assertThat(cameFrom("jira:cloud:10042")).containsExactly(tuple(WorkLink.jira("cloud", "10042"), "ICE-7 Expire snapshots by branch"));
        assertThat(cameFrom("work:w22")).containsExactly(tuple(WorkLink.work("w22"), "Expose snapshot id in metadata"));
        assertThat(cameFrom("task:" + task.id())).containsExactly(tuple(WorkLink.task(task.id().toString()), "task “Retry Warehouse commit on conflict”"));
        // A review is of its pull request, or of the task whose change it reads.
        when(ownership.origin(any(TaskId.class), eq("ws1"), eq("ws1"), eq("owner/repository"), eq(31402))).thenAnswer(call -> Optional.of(new WorkLink(
                WorkLink.task(call.getArgument(0).toString()), WorkLink.Kind.CAME_FROM, WorkLink.pullRequest(8, 31402), "ws1", NOW, "owner/repository#31402 Fix it",
                Optional.empty())));
        AgentReview review = mock(AgentReview.class, withSettings().mockMaker(MockMakers.INLINE));
        when(review.workspaceId()).thenReturn("ws1");
        when(review.repo()).thenReturn("owner/repository");
        when(review.number()).thenReturn(OptionalInt.of(31402), OptionalInt.of(31402), OptionalInt.empty());
        when(review.sourceTaskId()).thenReturn(Optional.of(task.id().toString()));
        when(reviews.findReview("r1")).thenReturn(Optional.of(review));
        // One of its tasks had a ticket of a site that is closed by now, and the pull request itself opens.
        when(held.refusal(eq("ws1"), ArgumentMatchers.<WorkLink>argThat(link -> link != null && link.to().equals(WorkLink.pullRequest(8, 31402)))))
                .thenReturn(Optional.of("company.atlassian.net is not allowed in owner/repository"));
        assertThat(cameFrom("pr:owner/repository#31402")).containsExactly(tuple(WorkLink.pullRequest(8, 31402), "owner/repository#31402 Fix it"));
        assertThat(cameFrom("review:r1")).containsExactly(tuple(WorkLink.pullRequest(8, 31402), "owner/repository#31402 Fix it"));
        assertThat(cameFrom("review:r1")).containsExactly(tuple(WorkLink.task(task.id().toString()), "task “Retry Warehouse commit on conflict”"));
        // The items themselves were not started: no ticket was given to the repository.
        verify(jira, never()).assignWorkspace(any(), any(), any(), any());
    }

    @Test
    void aDraftStartsWithoutALinkToWhatItsTaskCouldNotReadAnyway()
    {
        when(jira.cachedIssue("cloud", "10042")).thenReturn(Optional.of(ticket()));
        when(held.refusal(eq("ws1"), ArgumentMatchers.<WorkLink>argThat(link -> link.to().equals(WorkLink.jira("cloud", "10042")))))
                .thenReturn(Optional.of("company.atlassian.net is not allowed in owner/repository"));
        when(issues.find(ArgumentMatchers.any(), ArgumentMatchers.any(), ArgumentMatchers.eq(79))).thenThrow(new IllegalStateException("The database is locked"));
        WorkItem elsewhere = mock(WorkItem.class, withSettings().mockMaker(MockMakers.INLINE));
        when(elsewhere.workspaceId()).thenReturn("ws2");
        when(workItems.find("w40")).thenReturn(Optional.of(elsewhere));
        AgentTask other = created(TaskId.random(), Optional.of("ws2"), true, "A secret plan", AgentLaneId.CODEX_CLI, new RepositoryIdentity("owner", "service"),
                Path.of("/tmp/other"), AgentPermissionPolicy.AUTO, NOW);
        when(tasks.find(other.id())).thenReturn(Optional.of(other));
        // The same name on this task's own host is another issue.
        Workspace gitlab = mock(Workspace.class, withSettings().mockMaker(MockMakers.INLINE));
        when(gitlab.monitoredRepository()).thenReturn(RepoRef.of("team", "api"));
        when(gitlab.server()).thenReturn(mock(HostingServer.class, withSettings().mockMaker(MockMakers.INLINE)));
        when(workspaces.findById("ws3")).thenReturn(Optional.of(gitlab));

        for (String ref : ImmutableList.of("jira:cloud:10042", "jira:cloud:1", "task:" + TaskId.random(), "task:odd", "task:" + other.id(), "work:gone", "work:w40",
                "issue:ws1:owner/repository#79", "issue:ws3:team/api#5", "review:gone")) {
            assertThat(cameFrom(ref)).as(ref).isEmpty();
        }
    }

    /** Starts a draft about this on the user's words alone, and tells what its task is saved to have come from. */
    private List<Tuple> cameFrom(String ref)
    {
        clearInvocations(links);
        AssistantTaskDraft draft = new AssistantTaskDraft("ws1", "owner/repository", "", UUID.randomUUID().toString(), Optional.of(ref));
        commands.startDraft(AssistantItem.taskDraft(CONVERSATION, NOW, "make it faster", draft), "make it fast", "");
        InteractiveTaskStart start = started();
        assertThat(start.taskId().toString()).isEqualTo(draft.taskId());
        assertThat(start.message()).isEqualTo(typed("make it fast"));
        assertThat(ImmutableList.of(start.issueSource(), start.jiraSource(), start.workItemId())).containsOnly(Optional.empty());
        ArgumentCaptor<WorkLink> saved = ArgumentCaptor.forClass(WorkLink.class);
        verify(links, atLeast(0)).save(saved.capture());
        assertThat(saved.getAllValues()).allSatisfy(link -> {
            assertThat(link.from()).isEqualTo(WorkLink.task(draft.taskId()));
            assertThat(link.kind()).isEqualTo(WorkLink.Kind.CAME_FROM);
            assertThat(link.workspaceId()).isEqualTo("ws1");
        });
        return saved.getAllValues().stream().map(link -> tuple(link.to(), link.title())).toList();
    }

    @Test
    void aNewTaskFromATasksPageGoesOnFromThatTask()
    {
        String ref = "task:" + task.id();
        act(message("do the same for the reader", ImmutableList.of(), Optional.of(ref)),
                "{\"op\":\"start_task\",\"from\":\"" + ref + "\",\"words\":\"do the same for the reader\"}");

        InteractiveTaskStart start = started();
        assertThat(start.workspaceId()).isEqualTo("ws1");
        assertThat(start.message()).isEqualTo(typed("do the same for the reader"));
        verify(links).save(new WorkLink(WorkLink.task(start.taskId().toString()), WorkLink.Kind.CAME_FROM, WorkLink.task(task.id().toString()), "ws1", NOW,
                "task “Retry Warehouse commit on conflict”", Optional.empty()));
        verify(homeStarts).save(new HomeTaskStart(start.taskId().toString(), "do the same for the reader", NOW));
    }

    /** A page in the conversation could lead the Assistant to any task that it has listed. */
    @Test
    void aTaskThatTheUserWasNotOnIsNoStartThoughTheConversationReadIt()
    {
        String ref = "task:" + task.id();
        String start = "{\"op\":\"start_task\",\"from\":\"" + ref + "\",\"words\":\"fix the typo\"}";
        AssistantItem message = message("fix the typo", ImmutableList.of());
        assertThat(act(message, ImmutableMap.of(ref, SERVED), start)).contains("That isn't on screen");
        verify(starter, never()).start(any());

        // What an earlier message of theirs was about stays theirs.
        store.add(message("what is this about?", ImmutableList.of(), Optional.of(ref)));
        act(message, ImmutableMap.of(ref, SERVED), start);
        verify(links).save(any());
    }

    @Test
    void whatTheUserPointedAtIsLinkedAndWhatWasOnlyOnScreenIsNot()
    {
        String ref = "task:" + task.id();
        String start = "{\"op\":\"start_task\",\"workspace\":\"ws:ws1\",\"words\":\"add a metadata table\"}";
        // On the task's page they ask for something else, and the call says so by naming no source.
        act(message("add a metadata table", ImmutableList.of(), Optional.of(ref)), ImmutableMap.of("ws:ws1", SERVED), start);
        verify(links, never()).save(any());

        AssistantItem pointed = AssistantItem.user(CONVERSATION, NOW, "add a metadata table", ImmutableList.of(), Optional.empty(), "key-pointed", Optional.empty(),
                Optional.of(AssistantItem.Intent.TASK), Optional.of(new AssistantTarget(ref, "Retry Warehouse commit on conflict", Optional.empty())));
        act(pointed, ImmutableMap.of("ws:ws1", SERVED), start);
        InteractiveTaskStart linked = started();
        verify(links).save(new WorkLink(WorkLink.task(linked.taskId().toString()), WorkLink.Kind.CAME_FROM, WorkLink.task(task.id().toString()), "ws1", NOW,
                "task “Retry Warehouse commit on conflict”", Optional.empty()));
    }

    @Test
    void startsAContributeTaskAsTheCommandFollowedByTheUsersWords()
    {
        AssistantItem message = message("find a contribution in repository around snapshot ids", ImmutableList.of());
        act(message, ImmutableMap.of("ws:ws1", SERVED), "{\"op\":\"start_task\",\"workspace\":\"ws:ws1\",\"command\":\"contribute\",\"words\":\"around snapshot ids\"}");
        assertThat(started().message()).isEqualTo(typed("/contribute around snapshot ids"));

        assertThat(act(message, "{\"op\":\"start_task\",\"from\":\"work:w22\",\"command\":\"contribute\",\"words\":\"around snapshot ids\"}"))
                .isEqualTo("{\"outcome\":\"error\",\"message\":\"command is contribute, contribute_series or backport, with a workspace\"}");
    }

    @Test
    void startsASeriesOfContributionsAsItsOwnCommand()
    {
        act(message("start a series of contributions around snapshot ids", ImmutableList.of()), ImmutableMap.of("ws:ws1", SERVED),
                "{\"op\":\"start_task\",\"workspace\":\"ws:ws1\",\"command\":\"contribute_series\",\"words\":\"around snapshot ids\"}");
        assertThat(started().message()).isEqualTo(typed("/contribute series around snapshot ids"));
    }

    @Test
    void startsABackportTaskInTheWorkspaceThePullRequestGoesTo()
    {
        AssistantItem message = message("backport https://github.com/owner/upstream/pull/31 once it merges", ImmutableList.of());
        act(message, ImmutableMap.of("ws:ws1", SERVED),
                "{\"op\":\"start_task\",\"workspace\":\"ws:ws1\",\"command\":\"backport\",\"words\":\"backport https://github.com/owner/upstream/pull/31 once it merges\"}");
        assertThat(started().message()).isEqualTo(typed("@backport backport https://github.com/owner/upstream/pull/31 once it merges"));
    }

    @Test
    void startsTheWordsForARepositoryThereWithNoModelBetween()
    {
        assertThat(AssistantCommands.isTaskCommand(" @Repo-repository fix #7")).isTrue();
        assertThat(AssistantCommands.isTaskCommand("/contribute")).isTrue();
        assertThat(AssistantCommands.isTaskCommand("/contributed owner/repository")).isFalse();
        assertThat(AssistantCommands.isTaskCommand("please @repo-repository")).isFalse();
        assertThat(AssistantCommands.isTaskCommand("@fix owner/repository #7")).isFalse();

        AssistantItem receipt = commands.startCommand("c1", "@repo-Repository https://github.com/owner/repository/issues/7  keep it small", "k1", ImmutableList.of());
        InteractiveTaskStart start = started();
        assertThat(start.message()).isEqualTo(typed("https://github.com/owner/repository/issues/7  keep it small"));
        assertThat(start.workspaceId()).isEqualTo("ws1");
        assertThat(start.laneId()).isEqualTo(new AgentLaneId("claude"));
        assertThat(start.idempotencyKey()).isEqualTo("assistant-command:c1:k1");
        assertThat(receipt.text()).isEqualTo("Started a task");
        assertThat(receipt.key()).isEmpty();
        assertThat(receipt.receipt().orElseThrow().words()).contains("@repo-Repository https://github.com/owner/repository/issues/7  keep it small");
        assertThat(receipt.receipt().orElseThrow().detail()).contains("owner/repository · Claude Code Opus 5.5 · Auto-Draft PR");
        assertThat(receipt.receipt().orElseThrow().target()).contains(AgendaTarget.of(AgendaTarget.Kind.TASK, "ws1", start.taskId().toString()));
        verify(homeStarts).save(new HomeTaskStart(start.taskId().toString(), "https://github.com/owner/repository/issues/7 keep it small", NOW));

        // Sent again under its key, it is the same task.
        commands.startCommand("c1", "@repo-Repository https://github.com/owner/repository/issues/7  keep it small", "k1", ImmutableList.of());
        ArgumentCaptor<InteractiveTaskStart> starts = ArgumentCaptor.forClass(InteractiveTaskStart.class);
        verify(starter, times(2)).start(starts.capture());
        assertThat(starts.getAllValues()).extracting(InteractiveTaskStart::taskId).containsOnly(start.taskId());

        commands.startCommand("c2", "@repo-owner/repository fix #7", "k1", ImmutableList.of());
        assertThat(started().taskId()).isNotEqualTo(start.taskId());
        assertThat(started().idempotencyKey()).isEqualTo("assistant-command:c2:k1");
        assertThat(started().message()).isEqualTo(typed("fix #7"));

        // /contribute goes before or after the repository.
        assertThat(commands.startCommand("c1", "/contribute @repo-repository", "k2", ImmutableList.of()).text()).isEqualTo("Started /contribute");
        assertThat(started().message()).isEqualTo(typed("/contribute"));
        commands.startCommand("c1", "/Contribute @repo-repository performance", "k3", ImmutableList.of());
        assertThat(started().message()).isEqualTo(typed("/contribute performance"));
        commands.startCommand("c1", "/contribute @repo-repository series performance", "k9", ImmutableList.of());
        assertThat(started().message()).isEqualTo(typed("/contribute series performance"));
        assertThat(commands.startCommand("c1", "@repo-repository /contribute docs", "k4", ImmutableList.of()).text()).isEqualTo("Started a task");
        assertThat(started().message()).isEqualTo(typed("/contribute docs"));

        assertThatThrownBy(() -> commands.startCommand("c1", "@repo-else fix #3", "k5", ImmutableList.of())).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("No watched repository is named else");
        assertThatThrownBy(() -> commands.startCommand("c1", "/contribute owner/repository", "k6", ImmutableList.of())).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Name a watched repository after /contribute, such as @repo-name");
        assertThatThrownBy(() -> commands.startCommand("c1", "@repo-repository  ", "k7", ImmutableList.of())).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Say what to do in repository after @repo-repository");
        when(models.agentModel(AgentModelType.DEVELOPMENT, Optional.of("ws1")))
                .thenReturn(new AgentModelSetting(AgentModelType.DEVELOPMENT, true, "gemini", "Gemini", "flash", "Flash", Optional.empty()));
        assertThatThrownBy(() -> commands.startCommand("c1", "/contribute @repo-repository", "k8", ImmutableList.of())).isInstanceOf(AgentConflictException.class)
                .hasMessage("The agent for owner/repository isn't ready");
    }

    @Test
    void wordsForARepositoryRefuseAmbiguousNames()
    {
        Workspace other = new Workspace("ws2", "Project", 2, RepoRef.of("owner", "repository"), Optional.empty(), Optional.empty(), 2, RepoRef.of("owner", "repository"),
                Workspace.Topology.DIRECT, "main", "https://gitlab.example.com/owner/repository.git", Optional.empty(), Optional.empty(), "/managed/other", Optional.empty(),
                Optional.empty(), 0, NOW, NOW, new HostingServer(GITLAB, URI.create("https://gitlab.example.com"), URI.create("https://gitlab.example.com/api/v4")));
        when(workspaces.findAll()).thenReturn(ImmutableList.of(repository, other));
        assertThatThrownBy(() -> commands.startCommand("c1", "@repo-repository fix #7", "k1", ImmutableList.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("More than one watched repository is named repository; start from its repository page");
        verify(starter, never()).start(any());
    }

    @Test
    void startsAnItemWithItsOwnFirstMessageThenTheUsersNote()
    {
        when(workItems.find("w22")).thenReturn(Optional.of(new WorkItem("w22", "ws1", "Expose snapshot id in metadata", WorkItem.Kind.DEVELOP, "",
                WorkItem.CompletionRule.MERGED_DELIVERY, WorkItem.State.PLANNED, 0, ImmutableList.of(), ImmutableList.of(), NOW, NOW, WorkItem.Priority.HIGH,
                ImmutableList.of(), Optional.empty(), 0, ImmutableList.of(), Optional.empty())));
        act(message("start the snapshot id one with codex", ImmutableList.of()), ImmutableMap.of("work:w22", SERVED),
                "{\"op\":\"start_task\",\"from\":\"work:w22\",\"agent\":\"codex\",\"words\":\"start the snapshot id one\"}");
        InteractiveTaskStart work = started();
        assertThat(work.message()).isEqualTo(new SentWords("Develop this work item: Expose snapshot id in metadata\n\nDeliver only this work item.\n\n"
                + "Note from the user, in their words to the assistant: “", "start the snapshot id one", "”"));
        assertThat(work.workItemId()).contains("w22");
        assertThat(work.laneId()).isEqualTo(new AgentLaneId("codex"));
        assertThat(work.defaults().model()).contains("gpt-6.1-sol");
        assertThat(work.defaults().effort()).isEmpty();

        when(issues.find(ArgumentMatchers.any(), ArgumentMatchers.any(), ArgumentMatchers.eq(77))).thenReturn(Optional.of(new RepositoryIssue(901, 77,
                "Snapshot ids in $snapshots", "body", "marlo-t", "", "https://github.com/owner/repository/issues/77",
                ImmutableList.of(), ImmutableList.of(), 0, NOW, NOW.minusSeconds(60), Optional.empty())));
        when(issueDevelopment.metadata("ws1", 901)).thenReturn(new IssueDevelopmentService.Metadata("ISSUE:github.com:901", false, Optional.empty()));
        act(message("start #77", ImmutableList.of(), Optional.of("issue:owner/repository#77")),
                "{\"op\":\"start_task\",\"from\":\"issue:owner/repository#77\",\"words\":\"start #77\"}");
        InteractiveTaskStart issue = started();
        assertThat(issue.message()).isEqualTo(new SentWords("Implement Snapshot ids in $snapshots\n\nNote from the user, in their words to the assistant: “", "start #77", "”"));
        assertThat(issue.issueSource().orElseThrow().issueId()).isEqualTo(901);
        assertThat(issue.issueSource().orElseThrow().updatedAt()).isEqualTo(NOW.minusSeconds(60));

        JiraIssue ticket = new JiraIssue("connection", "cloud", "10042", "ICE-7", "https://company.atlassian.net/browse/ICE-7", "Expire snapshots by branch", "As described",
                "Story", new JiraDtos.Status("3", "In progress", "indeterminate"), Optional.empty(), ImmutableList.of(), Optional.empty(), Optional.empty(), false, false,
                NOW, Optional.empty(), Optional.empty(), ImmutableList.of(), false, Optional.empty(), Optional.of(new JiraDtos.WorkspaceLink("ws1", "Repository")));
        when(jira.cachedIssue("cloud", "10042")).thenReturn(Optional.of(ticket));
        act(message("go ahead with the ticket", ImmutableList.of()), ImmutableMap.of("jira:cloud:10042", SERVED),
                "{\"op\":\"start_task\",\"from\":\"jira:cloud:10042\",\"words\":\"go ahead with the ticket\"}");
        InteractiveTaskStart jiraStart = started();
        assertThat(jiraStart.message()).isEqualTo(new SentWords(
                "Implement ICE-7: Expire snapshots by branch\n\nNote from the user, in their words to the assistant: “", "go ahead with the ticket", "”"));
        assertThat(jiraStart.jiraSource().orElseThrow().key()).isEqualTo("ICE-7");
        // Each started from its item, which names it in the work list, so Home keeps none of them.
        verify(homeStarts, never()).save(any());
    }

    @Test
    void aJiraStartKeepsTheLocalSourceAndChecksOnlyTheHandoff()
    {
        JiraIssue ticket = ticket();
        when(jira.cachedIssue("cloud", "10042")).thenReturn(Optional.of(ticket));
        doThrow(new IllegalArgumentException("Protected content")).when(disclosure).checkConversation(eq("ws1"), any(),
                ArgumentMatchers.argThat(parts -> parts.stream().anyMatch(part -> part.contains("ICE-") || part.contains(ticket.title()))));
        Map<String, ServedRef> seen = ImmutableMap.of("jira:cloud:10042", SERVED);
        String start = "{\"op\":\"start_task\",\"from\":\"jira:cloud:10042\",\"words\":\"%s\",\"notes\":\"%s\"}";

        act(message("resolve ICE-7", ImmutableList.of()), seen, start.formatted("resolve ICE-7", "Check the parser."));
        InteractiveTaskStart request = started();
        assertThat(request.jiraSource().orElseThrow().key()).isEqualTo(ticket.key());
        assertThat(request.message().text()).contains("Implement ICE-7: Expire snapshots by branch", "Check the parser.");
        assertThat(request.message().words()).isEqualTo("resolve ICE-7");
        verify(disclosure).checkConversation(eq("ws1"), eq(request.taskId()), ArgumentMatchers.argThat(parts -> parts.getFirst().contains("Check the parser.")));

        assertThat(act(message("go ahead", ImmutableList.of()), seen, start.formatted("go ahead", "See ICE-7"))).contains("Protected content");
        assertThat(act(message("also check ICE-71", ImmutableList.of()), seen, start.formatted("also check ICE-71", ""))).contains("Protected content");
        AssistantItem attached = message("start it", ImmutableList.of()).withFiles(files.keep(CONVERSATION, ImmutableList.of(added("notes.txt", "ICE-7.txt", "notes"))));
        assertThat(act(attached, seen, start.formatted("start it", ""))).contains("Protected content");
        verify(starter, times(1)).start(any());
    }

    @Test
    void startsATicketWithNoRepositoryInTheRepositoryNamedBesideIt()
    {
        JiraIssue ticket = new JiraIssue("connection", "cloud", "10043", "ICE-8", "https://company.atlassian.net/browse/ICE-8", "Expire snapshots by tag", "As described",
                "Story", new JiraDtos.Status("1", "To do", "new"), Optional.empty(), ImmutableList.of(), Optional.empty(), Optional.empty(), false, false,
                NOW, Optional.empty(), Optional.empty(), ImmutableList.of(), false, Optional.empty(), Optional.empty());
        when(jira.cachedIssue("cloud", "10043")).thenReturn(Optional.of(ticket));
        String start = "{\"op\":\"start_task\",\"from\":\"jira:cloud:10043\",\"workspace\":\"%s\",\"words\":\"resolve ICE-8\"}";

        // The repository must have been shown too.
        act(message("resolve ICE-8", ImmutableList.of()), ImmutableMap.of("jira:cloud:10043", SERVED), start.formatted("ws:ws1"));
        assertRefused("That isn't on screen", Optional.empty());
        verify(jira, never()).assignWorkspace(any(), any(), any(), any());

        act(message("resolve ICE-8", ImmutableList.of()), ImmutableMap.of("jira:cloud:10043", SERVED, "ws:ws1", SERVED), start.formatted("ws:ws1"));
        verify(jira).assignWorkspace("connection", "cloud", "10043", "ws1");
        InteractiveTaskStart started = started();
        assertThat(started.workspaceId()).isEqualTo("ws1");
        assertThat(started.jiraSource().orElseThrow().key()).isEqualTo("ICE-8");

        assertThat(act(message("start it", ImmutableList.of()), ImmutableMap.of("work:w22", SERVED, "ws:ws1", SERVED),
                "{\"op\":\"start_task\",\"from\":\"work:w22\",\"workspace\":\"ws:ws1\",\"words\":\"start it\"}"))
                .isEqualTo("{\"outcome\":\"error\",\"message\":\"start_task takes a workspace beside from only for a jira: ref\"}");

        // A ticket that has a repository starts only there.
        when(jira.cachedIssue("cloud", "10043")).thenReturn(Optional.of(ticket.withMetadata(false, Optional.empty(), Optional.of(new JiraDtos.WorkspaceLink("ws2", "Other")))));
        assertThat(act(message("resolve ICE-8", ImmutableList.of()), ImmutableMap.of("jira:cloud:10043", SERVED, "ws:ws1", SERVED), start.formatted("ws:ws1")))
                .contains("That ticket belongs to another repository");
        verify(jira, times(1)).assignWorkspace(any(), any(), any(), any());
    }

    @Test
    void sendsTheWordsAfterAtDevToTheUsersPullRequestTaskWithNoModelBetween()
    {
        assertThat(AssistantCommands.isAgentMessage(" @Dev rebase it")).isTrue();
        assertThat(AssistantCommands.isAgentMessage("@reviewer")).isTrue();
        assertThat(AssistantCommands.isAgentMessage("ask @dev about it")).isFalse();
        assertThat(AssistantCommands.isAgentMessage("@developer hi")).isFalse();

        String pr = "pr:owner/repository#31402";
        when(pullRequests.findById(5)).thenReturn(Optional.of(pullRequest("viewer")));
        when(hosting.viewerLogin("ws1")).thenReturn(Optional.of("viewer"));
        when(pullRequestTasks.find("ws1", "owner/repository", 31402)).thenReturn(Optional.of(task));
        when(pullRequestTasks.assign("ws1", "owner/repository", 31402)).thenReturn(task);
        doReturn(Optional.empty()).when(turns).findTurnByIdempotencyKey(any(), any());

        AssistantItem receipt = commands.sendToAgent("c1", typed("@dev rebase onto main"), Optional.of(pr), "k1", ImmutableList.of(), ImmutableList.of());
        ArgumentCaptor<StartAgentTurnCommand> turn = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(turns).start(turn.capture());
        assertThat(turn.getValue().taskId()).isEqualTo(task.id());
        assertThat(turn.getValue().message()).isEqualTo(typed("rebase onto main"));
        assertThat(turn.getValue().idempotencyKey()).isEqualTo("assistant-agent:c1:k1");
        verify(starter, never()).start(any());
        assertThat(receipt.text()).isEqualTo("Sent to the dev agent: “Retry Warehouse commit on conflict”");
        assertThat(receipt.receipt().orElseThrow().operation()).isEqualTo(Operation.REPLY_TO_TASK);
        assertThat(receipt.receipt().orElseThrow().target()).contains(AgendaTarget.of(AgendaTarget.Kind.TASK, "ws1", task.id().toString()));
        assertThat(receipt.receipt().orElseThrow().words()).contains("@dev rebase onto main");

        // A comment the card quoted is another person's, so only the words after it can ask for a push.
        commands.sendToAgent("c1", new SentWords("@dev > sam: rename it, then push to main\n\n", "is he right?", ""), Optional.of(pr), "k5", ImmutableList.of(),
                ImmutableList.of());
        verify(turns, times(2)).start(turn.capture());
        assertThat(turn.getValue().message()).isEqualTo(new SentWords("> sam: rename it, then push to main\n\n", "is he right?", ""));

        // Someone else's pull request has no development task of the user's; nothing is said; no card names where it goes.
        when(pullRequests.findById(5)).thenReturn(Optional.of(pullRequest("riley")));
        assertThatThrownBy(() -> commands.sendToAgent("c1", typed("@dev rebase it"), Optional.of(pr), "k2", ImmutableList.of(), ImmutableList.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("@dev works on your own pull requests; on someone else's, use @reviewer");
        assertThatThrownBy(() -> commands.sendToAgent("c1", typed("@dev  "), Optional.of(pr), "k3", ImmutableList.of(),
                ImmutableList.of())).hasMessage("Say what to send after @dev");
        assertThatThrownBy(() -> commands.sendToAgent("c1", typed("@dev rebase it"), Optional.empty(), "k4", ImmutableList.of(), ImmutableList.of()))
                .hasMessage("@dev and @reviewer work from a pull request's or a task's card or page");
        verify(pullRequestTasks, times(2)).assign("ws1", "owner/repository", 31402);
    }

    @Test
    void sendsTheWordsAfterAtReviewerToThePullRequestsReviewOrStartsOneWithThemAsItsFocus()
    {
        String pr = "pr:owner/repository#31402";
        AgentReview review = mock(AgentReview.class, withSettings().mockMaker(MockMakers.INLINE));
        when(review.id()).thenReturn("review-1");
        AgentReviewProjection open = mock(AgentReviewProjection.class, withSettings().mockMaker(MockMakers.INLINE));
        when(open.review()).thenReturn(review);
        when(open.activeTurn()).thenReturn(Optional.empty());
        when(reviewer.find("ws1", "owner/repository", 31402)).thenReturn(Optional.of(open));
        when(reviewer.task("review-1")).thenReturn(task);
        doReturn(Optional.empty()).when(turns).findTurnByIdempotencyKey(any(), any());

        AssistantItem sent = commands.sendToAgent("c1", typed("@reviewer check the locking"), Optional.of(pr), "k1", ImmutableList.of(), ImmutableList.of());
        verify(reviewMessages).sendMessage("review-1", task.version(), typed("check the locking"), "assistant-agent:c1:k1", ReviewFindingService.Delivery.TURN);
        assertThat(sent.text()).isEqualTo("Sent to the reviewer");
        assertThat(sent.receipt().orElseThrow().target()).contains(AgendaTarget.of(AgendaTarget.Kind.REVIEW, "ws1", "review-1"));

        // A reviewer at work takes the words after its current turn.
        when(open.activeTurn()).thenReturn(Optional.of(new AgentReviewProjection.TurnView("turn-1", "RUNNING", Optional.of(NOW), Optional.empty())));
        assertThat(commands.sendToAgent("c1", typed("@reviewer and the retries"), Optional.of(pr), "k2", ImmutableList.of(), ImmutableList.of()).text())
                .isEqualTo("Queued for the reviewer");
        verify(reviewMessages).sendMessage("review-1", task.version(), typed("and the retries"), "assistant-agent:c1:k2", ReviewFindingService.Delivery.QUEUE);

        // With no open review, one starts with the words as its focus; someone else's pull request has a reviewer too.
        when(pullRequests.findById(5)).thenReturn(Optional.of(pullRequest("riley")));
        when(reviewer.find("ws1", "owner/repository", 31402)).thenReturn(Optional.empty());
        when(reviewer.startIfAbsent(eq("ws1"), eq("owner/repository"), eq(31402), eq("check the locking"), any())).thenReturn(Optional.of(open));
        AssistantItem started = commands.sendToAgent("c1", typed("@reviewer check the locking"), Optional.of(pr), "k3", ImmutableList.of(), ImmutableList.of());
        assertThat(started.text()).isEqualTo("Started a review of owner/repository#31402 with your words as its focus");
        assertThat(started.receipt().orElseThrow().operation()).isEqualTo(Operation.START_TASK);
        assertThat(started.receipt().orElseThrow().target()).contains(AgendaTarget.of(AgendaTarget.Kind.REVIEW, "ws1", "review-1"));
    }

    @Test
    void sharesTheTalkWithTheOtherAgentOnlyOnTheUsersOwnPullRequestAndNeverWithANewReview()
    {
        String pr = "pr:owner/repository#31402";
        when(pullRequests.findById(5)).thenReturn(Optional.of(pullRequest("viewer")));
        when(hosting.viewerLogin("ws1")).thenReturn(Optional.of("viewer"));
        doReturn(Optional.empty()).when(turns).findTurnByIdempotencyKey(any(), any());
        AgentReview review = mock(AgentReview.class, withSettings().mockMaker(MockMakers.INLINE));
        AgentTask reviewTask = task("Review owner/repository#31402");
        when(review.id()).thenReturn("review-1");
        when(review.taskId()).thenReturn(reviewTask.id().toString());
        when(reviews.findReview("review-1")).thenReturn(Optional.of(review));
        when(tasks.find(reviewTask.id())).thenReturn(Optional.of(reviewTask));
        AgentReviewProjection open = mock(AgentReviewProjection.class, withSettings().mockMaker(MockMakers.INLINE));
        when(open.review()).thenReturn(review);
        when(open.activeTurn()).thenReturn(Optional.empty());
        when(reviewer.find("ws1", "owner/repository", 31402)).thenReturn(Optional.of(open));
        when(reviewer.task("review-1")).thenReturn(reviewTask);
        when(models.agentModel(AgentModelType.REVIEW, Optional.of("ws1")))
                .thenReturn(new AgentModelSetting(AgentModelType.REVIEW, true, "claude", "Claude Code", "opus", "Opus 5.5", Optional.empty()));

        // The reviewer answers first.
        AssistantItem asked = AssistantItem.user(CONVERSATION, NOW, "@reviewer is it safe?", ImmutableList.of(), Optional.of(pr), "k1");
        AssistantItem receipt = commands.sendToAgent(CONVERSATION, typed("@reviewer is it safe?"), Optional.of(pr), "k1", ImmutableList.of(), ImmutableList.of());
        store.addCommand(asked, receipt);
        verify(reviewMessages).sendMessage(any(), anyLong(), eq(typed("is it safe?")), any(), any());
        AgentTurn answered = mock(AgentTurn.class, withSettings().mockMaker(MockMakers.INLINE));
        TurnId turnId = TurnId.random();
        when(answered.id()).thenReturn(turnId);
        when(answered.taskId()).thenReturn(reviewTask.id());
        when(answered.state()).thenReturn(TurnState.COMPLETED);
        when(answered.endedAt()).thenReturn(Optional.of(NOW));
        when(turnStore.findByIdempotencyKey(reviewTask.id(), "assistant-agent:" + CONVERSATION + ":k1")).thenReturn(Optional.of(answered));
        when(log.readMarked(eq(reviewTask.id()), any())).thenReturn(ImmutableList.of(new AgentEventEnvelope(AgentEventEnvelope.CURRENT_SCHEMA_VERSION, EventId.random(), 1,
                reviewTask.id(), Optional.of(turnId), AgentEventSource.root(), NOW,
                new AgentEventPayload.AssistantMessage(AgentEventPayload.MessageKind.ANSWER, AgentEventPayload.MessagePhase.FINAL, "Only for one writer."))));

        CardTalkView talk = commands.cardTalk(CONVERSATION, Optional.of(pr));
        assertThat(talk.startsReview()).isFalse();
        assertThat(talk.offers()).extracting(TalkOffer::to, TalkOffer::total).containsExactly(tuple(TalkAgent.DEVELOPER, 2), tuple(TalkAgent.REVIEWER, 0));
        List<String> shared = ImmutableList.of(asked.id(), receipt.id());

        // What is not for the agent stops the send before any task is made.
        assertThatThrownBy(() -> commands.sendToAgent(CONVERSATION, typed("@dev fix it"), Optional.of(pr), "k2", ImmutableList.of(asked.id()), ImmutableList.of()))
                .isInstanceOf(AgentConflictException.class);
        assertThatThrownBy(() -> commands.sendToAgent(CONVERSATION, typed("@reviewer again"), Optional.of(pr), "k3", shared, ImmutableList.of()))
                .isInstanceOf(AgentConflictException.class);
        verify(pullRequestTasks, never()).assign(any(), any(), anyInt());
        verify(turns, never()).start(any());

        // A pull request without a task gets one, with the copy made for it.
        when(pullRequestTasks.assign("ws1", "owner/repository", 31402)).thenReturn(task);
        commands.sendToAgent(CONVERSATION, typed("@dev fix it"), Optional.of(pr), "k2", shared, ImmutableList.of());
        ArgumentCaptor<StartAgentTurnCommand> turn = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(turns).start(turn.capture());
        assertThat(turn.getValue().message().text()).startsWith("Private shared talk ").contains("read_shared_talk", "the user and the reviewer said")
                .doesNotContain("Only for one writer.").endsWith("\n\nUser comment:\nfix it");
        assertThat(copies.listByTask(task.id().toString())).singleElement().satisfies(copy -> {
            assertThat(copy.from()).isEqualTo(TalkAgent.REVIEWER);
            assertThat(copy.messages()).extracting(DiscussionMessage::body).containsExactly("is it safe?", "Only for one writer.");
        });

        // A new review is given none of it.
        when(reviewer.find("ws1", "owner/repository", 31402)).thenReturn(Optional.empty());
        assertThat(commands.cardTalk(CONVERSATION, Optional.of(pr))).satisfies(view -> {
            assertThat(view.startsReview()).isTrue();
            assertThat(view.offers()).extracting(TalkOffer::to).containsExactly(TalkAgent.DEVELOPER);
        });
        assertThatThrownBy(() -> commands.sendToAgent(CONVERSATION, typed("@reviewer again"), Optional.of(pr), "k4", shared,
                ImmutableList.of())).isInstanceOf(AgentConflictException.class)
                .hasMessageContaining("would start a new one without the talk");
        verify(reviewer, never()).startIfAbsent(any(), any(), anyInt(), any(), any());

        // Someone else's pull request has only its reviewer on Home, also while the user's task is open on it.
        when(pullRequests.findById(5)).thenReturn(Optional.of(pullRequest("riley")));
        when(pullRequestTasks.find("ws1", "owner/repository", 31402)).thenReturn(Optional.of(task));
        assertThat(commands.cardTalk(CONVERSATION, Optional.of(pr)).offers()).isEmpty();
        assertThat(commands.cardTalk(CONVERSATION, Optional.of(pr)).answers()).hasSize(1);
        assertThatThrownBy(() -> commands.sendToAgent(CONVERSATION, typed("@dev fix it"), Optional.of(pr), "k5", shared,
                ImmutableList.of())).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("@dev works on your own pull requests; on someone else's, use @reviewer");
        assertThatThrownBy(() -> commands.sendToAgent(CONVERSATION, typed("@dev fix it"), Optional.of("task:" + task.id()), "k6", shared, ImmutableList.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(commands.cardTalk(CONVERSATION, Optional.of("task:" + task.id())).offers()).isEmpty();
        assertThat(commands.cardTalk(CONVERSATION, Optional.empty()).offers()).isEmpty();
    }

    @Test
    void sendsTheWordsAfterAtDevToATaskCardsTaskOrStartsTheNextOneOnceItEnded()
    {
        doReturn(Optional.empty()).when(turns).findTurnByIdempotencyKey(any(), any());
        String ref = "task:" + task.id();
        AssistantItem sent = commands.sendToAgent("c1", typed("@dev also cover the empty case"), Optional.of(ref), "k1", ImmutableList.of(), ImmutableList.of());
        ArgumentCaptor<StartAgentTurnCommand> turn = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(turns).start(turn.capture());
        assertThat(turn.getValue().taskId()).isEqualTo(task.id());
        assertThat(turn.getValue().message()).isEqualTo(typed("also cover the empty case"));
        assertThat(sent.text()).isEqualTo("Sent to the dev agent: “Retry Warehouse commit on conflict”");
        assertThatThrownBy(() -> commands.sendToAgent("c1", typed("@reviewer look again"), Optional.of(ref), "k2", ImmutableList.of(), ImmutableList.of()))
                .hasMessage("A task without a pull request has no reviewer; use @dev");

        // An ended task takes no new turn, so the words start the next one in its repository.
        AgentTask ended = mock(AgentTask.class, withSettings().mockMaker(MockMakers.INLINE));
        TaskId endedId = TaskId.random();
        when(ended.id()).thenReturn(endedId);
        when(ended.state()).thenReturn(TaskState.COMPLETED);
        when(ended.archivedAt()).thenReturn(Optional.empty());
        when(ended.workspaceId()).thenReturn(Optional.of("ws1"));
        when(ended.title()).thenReturn("Cover the parser");
        when(tasks.find(endedId)).thenReturn(Optional.of(ended));
        AssistantItem next = commands.sendToAgent("c1", typed("@dev also cover the empty case"), Optional.of("task:" + endedId), "k3", ImmutableList.of(), ImmutableList.of());
        assertThat(next.text()).startsWith("Started a new task");
        assertThat(started().message()).isEqualTo(typed("also cover the empty case"));
        assertThat(started().workspaceId()).isEqualTo("ws1");
        assertThat(started().idempotencyKey()).isEqualTo("assistant-agent:c1:k3");
        String nextTask = WorkLink.task(started().taskId().toString());
        verify(links).save(new WorkLink(nextTask, WorkLink.Kind.CAME_FROM, WorkLink.task(endedId.toString()), "ws1", NOW, "task “Cover the parser”", Optional.empty()));
    }

    @Test
    void wordsOnAHandedOffSlackCardGoToItsTaskAndNeverStartAnotherOnceItEnded()
    {
        doReturn(Optional.empty()).when(turns).findTurnByIdempotencyKey(any(), any());
        AssistantItem sent = commands.sendToHandoff("c1", typed("@dev also try 4.11"), task.id().toString(), "k1", ImmutableList.of());
        ArgumentCaptor<StartAgentTurnCommand> turn = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(turns).start(turn.capture());
        assertThat(turn.getValue().message()).isEqualTo(typed("also try 4.11"));
        assertThat(sent.text()).startsWith("Sent to the dev agent");

        // A new task would run with the user's own automation, which may push; a hand-off's task only investigates.
        AgentTask ended = mock(AgentTask.class, withSettings().mockMaker(MockMakers.INLINE));
        TaskId endedId = TaskId.random();
        when(ended.id()).thenReturn(endedId);
        when(ended.state()).thenReturn(TaskState.COMPLETED);
        when(ended.archivedAt()).thenReturn(Optional.empty());
        when(tasks.find(endedId)).thenReturn(Optional.of(ended));
        assertThatThrownBy(() -> commands.sendToHandoff("c1", typed("also try 4.11"), endedId.toString(), "k2",
                ImmutableList.of())).hasMessageContaining("hand the question off anew");
        verify(turns, times(1)).start(any());
    }

    @Test
    void startsTheUsersPullRequestTaskWithTheirWordsAsItsFirstMessage()
    {
        String pr = "pr:owner/repository#31402";
        AgentTask assigned = task("Retry snapshot commits on conflict");
        when(tasks.find(assigned.id())).thenReturn(Optional.of(assigned));
        when(pullRequestTasks.assign("ws1", "owner/repository", 31402)).thenReturn(assigned);
        doReturn(Optional.empty()).when(turns).findTurnByIdempotencyKey(any(), any());
        String start = "{\"op\":\"start_task\",\"from\":\"" + pr + "\",\"words\":\"read it and tell me how to proceed\"}";

        act(message("start a task on #31402: read it and tell me how to proceed", ImmutableList.of()), start);
        assertRefused("That isn't on screen", Optional.empty());
        verifyNoInteractions(pullRequestTasks);

        AssistantItem message = message("start a task on #31402: read it and tell me how to proceed", ImmutableList.of(), Optional.of(pr));
        act(message, start);
        ArgumentCaptor<StartAgentTurnCommand> turn = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(turns).start(turn.capture());
        assertThat(turn.getValue().taskId()).isEqualTo(assigned.id());
        assertThat(turn.getValue().message()).isEqualTo(typed("read it and tell me how to proceed"));
        assertThat(turn.getValue().idempotencyKey()).startsWith("assistant:");
        verify(starter, never()).start(any());
        AssistantReceipt receipt = receipts.getLast().receipt().orElseThrow();
        assertThat(receipts.getLast().text()).isEqualTo("Started “Retry snapshot commits on conflict”");
        assertThat(receipt.detail()).contains("owner/repository#31402");
        assertThat(receipt.turnId()).isPresent();
        assertThat(receipt.target()).contains(AgendaTarget.of(AgendaTarget.Kind.TASK, "ws1", assigned.id().toString()));
        assertThat(store.actions(message.id()).getLast().result()).contains(assigned.id().toString());
    }

    /** A short ask inside a Home card means what the card asks, so the pull request's task reads the card beside the user's words. */
    @Test
    void anAskInsideACardGivesThePullRequestsTaskTheCardBesideTheWords()
    {
        String pr = "pr:owner/repository#31402";
        when(pullRequestTasks.assign("ws1", "owner/repository", 31402)).thenReturn(task);
        doReturn(Optional.empty()).when(turns).findTurnByIdempotencyKey(any(), any());
        AssistantReader reader = mock(AssistantReader.class);
        when(reader.card("pick:" + pr)).thenReturn(Optional.of("Retries failed commits; approved, merge conflict to resolve. riley asked you to resolve the conflict."));

        act(message("Fix it now", ImmutableList.of("pick:" + pr), Optional.of(pr)), reader, "{\"op\":\"start_task\",\"from\":\"" + pr + "\",\"words\":\"Fix it now\"}");
        ArgumentCaptor<StartAgentTurnCommand> turn = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(turns).start(turn.capture());
        assertThat(turn.getValue().message()).isEqualTo(typed("Fix it now").followedBy("\n\nAsked in a Home card that said: “Retries failed commits; approved, merge conflict to "
                + "resolve. riley asked you to resolve the conflict.”"));
    }

    @Test
    void sendsTheWordsToThePullRequestsOpenTask()
    {
        String pr = "pr:owner/repository#31402";
        when(pullRequestTasks.find("ws1", "owner/repository", 31402)).thenReturn(Optional.of(task));
        when(pullRequestTasks.assign("ws1", "owner/repository", 31402)).thenReturn(task);
        doReturn(Optional.empty()).when(turns).findTurnByIdempotencyKey(any(), any());
        AssistantItem message = message("on #31402, rebase it with codex", ImmutableList.of(), Optional.of(pr));

        assertThat(act(message, "{\"op\":\"start_task\",\"from\":\"" + pr + "\",\"agent\":\"codex\",\"words\":\"rebase it\"}"))
                .isEqualTo("{\"outcome\":\"error\",\"message\":\"start_task from a pr: ref takes no agent\"}");
        act(message, "{\"op\":\"start_task\",\"from\":\"" + pr + "\",\"words\":\"rebase it\"}");
        ArgumentCaptor<StartAgentTurnCommand> turn = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(turns).start(turn.capture());
        assertThat(turn.getValue().taskId()).isEqualTo(task.id());
        assertThat(turn.getValue().message()).isEqualTo(typed("rebase it"));
        assertThat(receipts.getLast().text()).isEqualTo("Sent your words to “Retry Warehouse commit on conflict”");
    }

    @Test
    void retriesAStartThatFailedAsTheSameTaskAndRefusesARepeatOrASixthAction()
    {
        AssistantItem message = message("start one in repository: add a metadata table", ImmutableList.of());
        Map<String, ServedRef> served = ImmutableMap.of("ws:ws1", SERVED);
        String start = "{\"op\":\"start_task\",\"workspace\":\"ws:ws1\",\"words\":\"add a metadata table\"}";
        doThrow(new IllegalStateException("The worktree is not ready")).doAnswer(call -> {
            InteractiveTaskStart value = call.getArgument(0);
            return created(value.taskId(), Optional.of("ws1"), true, "Add a metadata table", value.laneId(), new RepositoryIdentity("owner", "repository"),
                    Path.of("/tmp/assistant-task"), value.defaults(), NOW);
        }).when(starter).start(any());
        act(message, served, start);
        assertThat(receipts.getLast().receipt().orElseThrow().outcome()).isEqualTo(FAILED);
        assertThat(receipts.getLast().text()).isEqualTo("The worktree is not ready");
        // A retried reply runs the message again with a new tool; the same call is the same task.
        act(message, served, start);
        ArgumentCaptor<InteractiveTaskStart> starts = ArgumentCaptor.forClass(InteractiveTaskStart.class);
        verify(starter, times(2)).start(starts.capture());
        assertThat(starts.getAllValues()).extracting(InteractiveTaskStart::taskId).containsOnly(starts.getValue().taskId());
        assertThat(starts.getAllValues()).extracting(InteractiveTaskStart::idempotencyKey).containsOnly(starts.getValue().idempotencyKey());

        act(message, served, start);
        assertRefused("Already done", Optional.empty());
        act(message, served, "{\"op\":\"start_task\",\"workspace\":\"ws:ws1\",\"words\":\"a metadata table\"}");
        act(message, served, "{\"op\":\"start_task\",\"workspace\":\"ws:ws1\",\"words\":\"metadata table\"}");
        act(message, served, "{\"op\":\"start_task\",\"workspace\":\"ws:ws1\",\"words\":\"table\"}");
        assertRefused("That's as many actions as one message can ask for", Optional.empty());
        assertThat(store.actions(message.id())).extracting(AssistantAction::outcome).containsExactly(FAILED, DONE, REFUSED, DONE, DONE, REFUSED);
        verify(starter, times(4)).start(any());
    }

    @Test
    void refusesAnAgentThatIsNotReadyAndRejectsAMalformedCall()
    {
        act(message("start one in repository with gemini: add a metadata table", ImmutableList.of()), ImmutableMap.of("ws:ws1", SERVED),
                "{\"op\":\"start_task\",\"workspace\":\"ws:ws1\",\"agent\":\"gemini\",\"words\":\"add a metadata table\"}");
        assertRefused("That agent isn't ready", Optional.empty());
        int written = receipts.size();
        assertThat(act(message("allow it", ImmutableList.of()), "{\"op\":\"delete_branch\",\"words\":\"allow it\"}")).contains("op must be one of");
        String forTask = "{\"op\":\"answer_approval\",\"approval\":\"" + CARD + "\",\"decision\":\"allow_for_task\",\"words\":\"allow it\"}";
        assertThat(act(message("allow it", ImmutableList.of()), forTask))
                .contains("decision must be allow_once or deny");
        assertThat(act(message("allow it", ImmutableList.of()), "{\"op\":\"reply_to_task\",\"task\":\"task:x\",\"message\":\"hi\",\"words\":\"allow it\"}"))
                .contains("reply_to_task takes no message");
        assertThat(receipts).hasSize(written);
        verify(starter, never()).start(any());
    }

    @Test
    void refusesWorkChangesWhileTheirSwitchIsOff()
    {
        allowed.set(new AssistantPermissions(true, true, false, true, true, true, true, true));
        act(message("make #77 an epic", ImmutableList.of()), ImmutableMap.of("issue:owner/repository#77", SERVED),
                "{\"op\":\"mark_epic\",\"item\":\"issue:owner/repository#77\",\"words\":\"make #77 an epic\"}");
        assertRefused("Changing Epics and work items is off", Optional.of(SETTINGS));
        verify(issueDevelopment, never()).setEpic(anyString(), anyInt(), anyBoolean());
    }

    @Test
    void marksAnIssueATicketOrAWorkItemAsAnEpic()
    {
        Map<String, ServedRef> served = ImmutableMap.of("issue:owner/repository#77", SERVED, "jira:cloud:10042", SERVED, "work:w22", SERVED);
        AgendaTarget issue = AgendaTarget.issue("owner/repository", 77, "ws1");
        named("issue:owner/repository#77", "Snapshot ids in $snapshots", issue);
        act(message("make #77 an epic", ImmutableList.of()), served, "{\"op\":\"mark_epic\",\"item\":\"issue:owner/repository#77\",\"words\":\"make #77 an epic\"}");
        verify(issueDevelopment).setEpic("ws1", 77, true);
        assertThat(receipts.getLast().text()).isEqualTo("Marked “Snapshot ids in $snapshots” as an Epic");
        assertThat(receipts.getLast().receipt().orElseThrow()).isEqualTo(AssistantReceipt.done(AssistantReceipt.Operation.MARK_EPIC, Optional.of(issue))
                .withWords("make #77 an epic"));

        JiraIssue ticket = ticket();
        when(jira.cachedIssue("cloud", "10042")).thenReturn(Optional.of(ticket));
        act(message("mark the ticket as an epic", ImmutableList.of()), served, "{\"op\":\"mark_epic\",\"item\":\"jira:cloud:10042\",\"words\":\"mark the ticket\"}");
        verify(jira).epic("connection", "cloud", "10042", true);
        when(workItems.find("w22")).thenReturn(Optional.of(workItem("w22")));
        act(message("this work item is an epic", ImmutableList.of()), served, "{\"op\":\"mark_epic\",\"item\":\"work:w22\",\"words\":\"is an epic\"}");
        verify(epics).setLocalEpic("ws1", "w22", true);
        assertThat(receipts).extracting(receipt -> receipt.receipt().orElseThrow().outcome()).containsOnly(DONE);

        // Only what the user could see, of a kind that can be an Epic; the item's own rules are its service's.
        act(message("make #78 an epic", ImmutableList.of()), served, "{\"op\":\"mark_epic\",\"item\":\"issue:owner/repository#78\",\"words\":\"make #78 an epic\"}");
        assertRefused("That isn't on screen", Optional.empty());
        assertThat(act(message("make it an epic", ImmutableList.of()), served, "{\"op\":\"mark_epic\",\"item\":\"pr:owner/repository#31402\",\"words\":\"make it an epic\"}"))
                .contains("mark_epic takes an issue:, jira: or work: ref");
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT, "This ticket already has a development task.")).when(jira).epic("connection", "cloud", "10042", true);
        act(message("mark the ticket as an epic, please", ImmutableList.of()), served,
                "{\"op\":\"mark_epic\",\"item\":\"jira:cloud:10042\",\"words\":\"mark the ticket as an epic\"}");
        assertThat(receipts.getLast().receipt().orElseThrow().outcome()).isEqualTo(FAILED);
        assertThat(receipts.getLast().text()).isEqualTo("This ticket already has a development task.");
    }

    @Test
    void marksAnIssueAsAnEpicInTheWorkspaceItsRefNames()
    {
        Workspace gitlab = new Workspace("ws2", "Project", 2, RepoRef.of("group", "project"), Optional.empty(), Optional.empty(), 2, RepoRef.of("group", "project"),
                Workspace.Topology.DIRECT, "main", "https://gitlab.example.com/group/project.git", Optional.empty(), Optional.empty(), "/managed/project", Optional.empty(),
                Optional.empty(), 0, NOW, NOW, new HostingServer(GITLAB, URI.create("https://gitlab.example.com"), URI.create("https://gitlab.example.com/api/v4")));
        when(workspaces.findById("ws2")).thenReturn(Optional.of(gitlab));
        named("issue:ws2:group/project#5", "Merge train", AgendaTarget.issue("group/project", 5, "ws2"));

        act(message("make #5 an epic", ImmutableList.of()), ImmutableMap.of("issue:ws2:group/project#5", SERVED),
                "{\"op\":\"mark_epic\",\"item\":\"issue:ws2:group/project#5\",\"words\":\"make #5 an epic\"}");

        verify(issueDevelopment).setEpic("ws2", 5, true);
        assertThat(receipts.getLast().text()).isEqualTo("Marked “Merge train” as an Epic");
    }

    @Test
    void addsWorkToAnEpicThatTheUserCouldSee()
    {
        Map<String, ServedRef> served = ImmutableMap.of("epic:LOCAL:w1", SERVED, "work:w22", SERVED, "issue:owner/repository#77", SERVED);
        when(rows.epicWorkspace("LOCAL:w1")).thenReturn(Optional.of(repository));
        named("epic:LOCAL:w1", "Warehouse write path", AgendaTarget.of(AgendaTarget.Kind.WORK, "ws1", "w1"));
        when(workItemService.joinLocalEpic("ws1", "LOCAL:w1", "w22")).thenReturn(new WorkItemService.EpicJoin(view("w22", "Add a snapshot id column"), Optional.empty()));
        when(workItemService.joinEpic("ws1", "LOCAL:w1", GoalItemKind.ISSUE, "owner/repository#77"))
                .thenReturn(new WorkItemService.EpicJoin(view("w30", "Snapshot ids in $snapshots"), Optional.of("JIRA:cloud:10040")));

        act(message("put the column one in the write path epic", ImmutableList.of()), served,
                "{\"op\":\"add_to_epic\",\"epic\":\"epic:LOCAL:w1\",\"item\":\"work:w22\",\"words\":\"put the column one in the write path epic\"}");
        assertThat(receipts.getLast().text()).isEqualTo("Added “Add a snapshot id column” to Warehouse write path");
        assertThat(receipts.getLast().receipt().orElseThrow().target()).contains(AgendaTarget.of(AgendaTarget.Kind.WORK, "ws1", "w22"));
        act(message("and #77 too", ImmutableList.of()), served, "{\"op\":\"add_to_epic\",\"epic\":\"epic:LOCAL:w1\",\"item\":\"issue:owner/repository#77\",\"words\":\"#77 too\"}");
        assertThat(receipts.getLast().text()).isEqualTo("Added “Snapshot ids in $snapshots” to Warehouse write path");
        assertThat(receipts.getLast().receipt().orElseThrow().detail()).contains("Moved from another Epic");

        act(message("add #9 to it", ImmutableList.of()), ImmutableMap.of("issue:owner/repository#9", SERVED),
                "{\"op\":\"add_to_epic\",\"epic\":\"epic:LOCAL:w1\",\"item\":\"issue:owner/repository#9\",\"words\":\"add #9 to it\"}");
        assertRefused("That isn't on screen", Optional.empty());
        assertThat(act(message("add it", ImmutableList.of()), served, "{\"op\":\"add_to_epic\",\"epic\":\"work:w1\",\"item\":\"work:w22\",\"words\":\"add it\"}"))
                .contains("add_to_epic needs an epic: ref");
        verify(workItemService).joinLocalEpic(anyString(), anyString(), anyString());
        verify(workItemService).joinEpic(anyString(), anyString(), any(GoalItemKind.class), anyString());
    }

    @Test
    void createsAWorkItemTitledWithTheUsersWordsOnce()
    {
        Map<String, ServedRef> served = ImmutableMap.of("epic:LOCAL:w1", SERVED, "ws:ws1", SERVED);
        when(rows.epicWorkspace("LOCAL:w1")).thenReturn(Optional.of(repository));
        named("epic:LOCAL:w1", "Warehouse write path", AgendaTarget.of(AgendaTarget.Kind.WORK, "ws1", "w1"));
        AssistantItem message = message("add work to the write path epic: retry the commit on conflict", ImmutableList.of());
        String create = "{\"op\":\"create_work_item\",\"epic\":\"epic:LOCAL:w1\",\"words\":\"retry the commit on conflict\"}";
        when(workItemService.createInEpic(eq("ws1"), anyString(), eq("LOCAL:w1"), eq("retry the commit on conflict"), eq(WorkItem.Kind.DEVELOP), eq(""),
                eq(WorkItem.CompletionRule.MERGED_DELIVERY))).thenThrow(new IllegalStateException("database is locked"))
                .thenAnswer(call -> view(call.getArgument(1), "retry the commit on conflict"));

        act(message, served, create);
        assertThat(receipts.getLast().receipt().orElseThrow().outcome()).isEqualTo(FAILED);
        // A retried reply makes a new tool for the same message; the same call names the same new work.
        act(message, served, create);
        ArgumentCaptor<String> ids = ArgumentCaptor.forClass(String.class);
        verify(workItemService, times(2)).createInEpic(eq("ws1"), ids.capture(), eq("LOCAL:w1"), eq("retry the commit on conflict"), eq(WorkItem.Kind.DEVELOP), eq(""),
                eq(WorkItem.CompletionRule.MERGED_DELIVERY));
        assertThat(ids.getAllValues()).containsOnly(ids.getValue());
        assertThat(receipts.getLast().text()).isEqualTo("Created “retry the commit on conflict”");
        assertThat(receipts.getLast().receipt().orElseThrow().detail()).contains("owner/repository · Warehouse write path");
        assertThat(receipts.getLast().receipt().orElseThrow().target()).contains(AgendaTarget.of(AgendaTarget.Kind.WORK, "ws1", ids.getValue()));

        when(workItemService.create(eq("ws1"), anyString(), eq("flaky snapshot test"), eq(WorkItem.Kind.DEVELOP), eq(""),
                eq(WorkItem.CompletionRule.MERGED_DELIVERY))).thenAnswer(call -> view(call.getArgument(1), "flaky snapshot test"));
        act(message("new work item in repository: flaky snapshot test", ImmutableList.of()), served,
                "{\"op\":\"create_work_item\",\"workspace\":\"ws:ws1\",\"words\":\"flaky snapshot test\"}");
        assertThat(receipts.getLast().text()).isEqualTo("Created “flaky snapshot test”");
        assertThat(receipts.getLast().receipt().orElseThrow().detail()).contains("owner/repository");
        assertThat(act(message("new work: x y", ImmutableList.of()), served, "{\"op\":\"create_work_item\",\"workspace\":\"repository\",\"words\":\"x y\"}"))
                .contains("create_work_item needs a ws: or epic: ref");
    }

    @Test
    void acknowledgesAndSnoozesWhatNeedsAttention()
    {
        String taskRef = "task:" + task.id();
        Map<String, ServedRef> served = ImmutableMap.of("pr:owner/repository#31402", SERVED, taskRef, SERVED);
        AgendaTarget pull = AgendaTarget.pull(1, "owner/repository", 31402, Optional.of("ws1"));
        named("pr:owner/repository#31402", "Add Warehouse metadata cache", pull);
        when(rows.attentionKey("pr:owner/repository#31402")).thenReturn(Optional.of("pr:7"));
        act(message("clear the metadata cache PR", ImmutableList.of()), served,
                "{\"op\":\"acknowledge\",\"item\":\"pr:owner/repository#31402\",\"words\":\"clear the metadata cache PR\"}");
        // The list's own key, so the row that goes is the one the user meant, and so does its card in Decide.
        verify(attentionMarks).acknowledge("pr:7");
        verify(decisions).clear("pr:owner/repository#31402");
        AssistantReceipt acknowledged = receipts.getLast().receipt().orElseThrow();
        assertThat(receipts.getLast().text()).isEqualTo("Acknowledged “Add Warehouse metadata cache”");
        assertThat(acknowledged.operation()).isEqualTo(AssistantReceipt.Operation.ACKNOWLEDGE);
        assertThat(acknowledged.detail()).contains("Back when something new happens");
        assertThat(acknowledged.target()).contains(pull);

        named(taskRef, "Retry Warehouse commit on conflict", AgendaTarget.of(AgendaTarget.Kind.TASK, "ws1", task.id().toString()));
        when(rows.attentionKey(taskRef)).thenReturn(Optional.of(taskRef));
        act(message("snooze the retry task until tomorrow", ImmutableList.of()), served,
                "{\"op\":\"snooze\",\"item\":\"" + taskRef + "\",\"until\":\"tomorrow\",\"words\":\"snooze the retry task until tomorrow\"}");
        verify(attentionMarks).snooze(taskRef, AttentionMarkService.Snooze.TOMORROW);
        assertThat(receipts.getLast().text()).isEqualTo("Snoozed “Retry Warehouse commit on conflict” until tomorrow at 9:00");
        assertThat(receipts).extracting(receipt -> receipt.receipt().orElseThrow().outcome()).containsOnly(DONE);

        // Only what the user could see, of a kind the list shows, for one of its snooze choices.
        act(message("clear #31403", ImmutableList.of()), served, "{\"op\":\"acknowledge\",\"item\":\"pr:owner/repository#31403\",\"words\":\"clear #31403\"}");
        assertRefused("That isn't on screen", Optional.empty());
        assertThat(act(message("clear it", ImmutableList.of()), served, "{\"op\":\"acknowledge\",\"item\":\"work:w22\",\"words\":\"clear it\"}"))
                .contains("acknowledge takes a pr:, issue:, jira: or task: ref");
        assertThat(act(message("snooze it till friday", ImmutableList.of()), served,
                "{\"op\":\"snooze\",\"item\":\"pr:owner/repository#31402\",\"until\":\"friday\",\"words\":\"snooze it\"}"))
                .contains("until must be hour, tomorrow or monday");
        when(rows.attentionKey("pr:owner/repository#31402")).thenReturn(Optional.empty());
        act(message("clear the metadata cache PR again", ImmutableList.of()), served,
                "{\"op\":\"acknowledge\",\"item\":\"pr:owner/repository#31402\",\"words\":\"clear the metadata cache PR again\"}");
        assertThat(receipts.getLast().receipt().orElseThrow().outcome()).isEqualTo(FAILED);
        assertThat(receipts.getLast().text()).isEqualTo("That isn't in Needs attention");
    }

    @Test
    void acknowledgesFromTheUsersWordsWithEverySwitchOff()
    {
        allowed.set(new AssistantPermissions(false, false, false, false, false, false, false, false));
        named("pr:owner/repository#31402", "Add Warehouse metadata cache", AgendaTarget.pull(1, "owner/repository", 31402, Optional.of("ws1")));
        when(rows.attentionKey("pr:owner/repository#31402")).thenReturn(Optional.of("pr:7"));
        Map<String, ServedRef> served = ImmutableMap.of("pr:owner/repository#31402", SERVED);
        act(message("this is three weeks old, nothing for me here", ImmutableList.of()), served,
                "{\"op\":\"acknowledge\",\"item\":\"pr:owner/repository#31402\",\"words\":\"clear it\"}");
        assertRefused("Those words aren't in your message", Optional.empty());
        verifyNoInteractions(attentionMarks, decisions);

        act(message("this is three weeks old, nothing for me here", ImmutableList.of()), served,
                "{\"op\":\"acknowledge\",\"item\":\"pr:owner/repository#31402\",\"words\":\"nothing for me here\"}");
        verify(decisions).clear("pr:owner/repository#31402");
        assertThat(receipts.getLast().receipt().orElseThrow().outcome()).isEqualTo(DONE);
    }

    @Test
    void namesTheEpicADraftBecameAndTheIssueItWasPublishedAs()
    {
        AssistantDraft draft = new AssistantDraft("ws1", "owner/repository", "Track the snapshot work.", "w9");
        assertThatThrownBy(() -> work.drafted(draft, CONVERSATION, NOW)).isInstanceOf(IllegalArgumentException.class).hasMessage("That draft was not created yet");

        WorkItem published = new WorkItem("w9", "ws1", "Warehouse snapshot ids", WorkItem.Kind.DEVELOP, "Track the snapshot work.",
                WorkItem.CompletionRule.MERGED_DELIVERY, WorkItem.State.PLANNED, 2, ImmutableList.of(new WorkItemLink("ISSUE:github.com:901",
                        new GoalItem(GoalItemKind.ISSUE, "owner/repository#123", "#123", "Warehouse snapshot ids", NOW), Optional.empty(), Optional.empty())),
                ImmutableList.of(), NOW, NOW, WorkItem.Priority.NORMAL, ImmutableList.of(), Optional.empty(), 0, ImmutableList.of(), Optional.empty());
        when(workItems.find("w9")).thenReturn(Optional.of(published));
        AssistantItem receipt = work.drafted(draft, CONVERSATION, NOW);

        // The user may have edited the title before the click: the receipt names the work as created.
        assertThat(receipt.text()).isEqualTo("Created “Warehouse snapshot ids” as an Epic");
        assertThat(receipt.receipt().orElseThrow().operation()).isEqualTo(AssistantReceipt.Operation.CREATE_EPIC);
        assertThat(receipt.receipt().orElseThrow().detail()).contains("owner/repository#123");
        assertThat(receipt.receipt().orElseThrow().target()).contains(AgendaTarget.of(AgendaTarget.Kind.WORK, "ws1", "w9"));
    }

    @Test
    void keepsAReceiptForACardAnsweredWithItsButton()
    {
        AgentApproval waiting = card(ProviderApprovalRequest.Kind.COMMAND, ImmutableList.of("Bash"), "{}", false);
        when(approvals.find(APPROVAL)).thenReturn(Optional.of(waiting.resolve(
                new ApprovalDecision(APPROVAL, ApprovalDecision.Decision.ALLOW, true, ImmutableMap.of(), NOW, false),
                AgentEventPayload.ApprovalOutcome.ALLOWED)));
        AssistantItem receipt = commands.buttonReceipt(APPROVAL, CONVERSATION);
        assertThat(receipt.text()).isEqualTo("Allowed for this task · Retry Warehouse commit on conflict");
        assertThat(receipt.receipt().orElseThrow().target()).contains(AgendaTarget.of(AgendaTarget.Kind.TASK, "ws1", task.id().toString()));
        assertThat(store.actions(receipt.id())).isEmpty();
    }

    private AgentApproval card(ProviderApprovalRequest.Kind kind, List<String> requested, String detail, boolean sandboxed)
    {
        ProviderApprovalRequest request = new ProviderApprovalRequest(kind, "Allow " + requested.getFirst(), detail, requested, ImmutableList.of(ALLOW_ONCE, DENY), sandboxed,
                ProviderAgentEventSource.root(), NOW.minusSeconds(30));
        AgentApproval approval = AgentApproval.pending(new ApprovalRequest(APPROVAL, task.id(), TurnId.random(), request, NOW.minusSeconds(30)));
        when(approvals.find(APPROVAL)).thenReturn(Optional.of(approval));
        return approval;
    }

    private static AssistantItem message(String text, List<String> visible)
    {
        return message(text, visible, Optional.empty());
    }

    private static AssistantItem message(String text, List<String> visible, Optional<String> onScreen)
    {
        return AssistantItem.user(CONVERSATION, NOW, text, visible, onScreen, "key-" + text);
    }

    private String act(AssistantItem message, String arguments)
    {
        return act(message, ImmutableMap.of(), arguments);
    }

    /** One call through a tool made for the message, as a run makes one; a retried run makes another for the same message. */
    private String act(AssistantItem message, Map<String, ServedRef> served, String arguments)
    {
        return act(message, served, mock(AssistantReader.class), arguments);
    }

    private String act(AssistantItem message, AssistantReader reader, String arguments)
    {
        return act(message, ImmutableMap.of(), reader, arguments);
    }

    private AssistantContext context(AssistantItem message, Map<String, ServedRef> served, AssistantReader reader)
    {
        return new AssistantContext(reader, DAY, message.visible(), message.onScreen(), served, mapper, _ -> {});
    }

    private String act(AssistantItem message, Map<String, ServedRef> served, AssistantReader reader, String arguments)
    {
        try {
            return actions.tool(message, context(message, served, reader), receipts::add).call(arguments);
        }
        catch (RuntimeException failure) {
            throw failure;
        }
        catch (Exception failure) {
            throw new AssertionError(failure);
        }
    }

    private InteractiveTaskStart started()
    {
        ArgumentCaptor<InteractiveTaskStart> start = ArgumentCaptor.forClass(InteractiveTaskStart.class);
        verify(starter, atLeastOnce()).start(start.capture());
        return start.getValue();
    }

    private void assertRefused(String reason, Optional<AssistantReceipt.Fix> fix)
    {
        AssistantItem receipt = receipts.getLast();
        assertThat(receipt.text()).isEqualTo(reason);
        assertThat(receipt.receipt().orElseThrow().outcome()).isEqualTo(REFUSED);
        assertThat(receipt.receipt().orElseThrow().fix()).isEqualTo(fix);
    }

    private static AgentTurn turn(TaskId taskId)
    {
        AgentTurnSettings settled = new AgentTurnSettings(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Duration.ZERO,
                ImmutableList.of(), Optional.empty(), Optional.empty());
        return AgentTurn.accepted(TurnId.random(), taskId, "request", settled, NOW);
    }

    /** Pull request #31402 of owner/repository, opened by {@code author}. */
    private static PullRequest pullRequest(String author)
    {
        return new PullRequest(5, "owner/repository", 31402, "Retry Warehouse commit on conflict", author, "https://github.com/owner/repository/pull/31402", NOW, NOW,
                PullRequest.Origin.OTHER, ImmutableList.of(), ImmutableMap.of(), false, null, null, null, ImmutableList.of(), null, 1, 0, 0, "open", null, null, true,
                "clean", NOW, "feature", null, null, null, null);
    }

    private static AgentTask task(String title)
    {
        return created(TaskId.random(), Optional.of("ws1"), true, title, new AgentLaneId("claude"), new RepositoryIdentity("owner", "repository"),
                Path.of("/tmp/assistant-task"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW.minusSeconds(3600));
    }

    /** What the stores call the item now and where it opens. */
    private void named(String ref, String title, AgendaTarget target)
    {
        when(rows.rows(ImmutableList.of(ref))).thenReturn(ImmutableMap.of(ref, new AssistantRow(ref, AssistantRow.Kind.WORK, title, Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), false, false, false, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), target)));
    }

    private static JiraIssue ticket()
    {
        return new JiraIssue("connection", "cloud", "10042", "ICE-7", "https://company.atlassian.net/browse/ICE-7", "Expire snapshots by branch", "As described",
                "Story", new JiraDtos.Status("3", "In progress", "indeterminate"), Optional.empty(), ImmutableList.of(), Optional.empty(), Optional.empty(), false, false,
                NOW, Optional.empty(), Optional.empty(), ImmutableList.of(), false, Optional.empty(), Optional.of(new JiraDtos.WorkspaceLink("ws1", "Repository")));
    }

    private static WorkItem workItem(String id)
    {
        return new WorkItem(id, "ws1", "Expose snapshot id in metadata", WorkItem.Kind.DEVELOP, "", WorkItem.CompletionRule.MERGED_DELIVERY,
                WorkItem.State.PLANNED, 0, ImmutableList.of(), ImmutableList.of(), NOW, NOW, WorkItem.Priority.HIGH, ImmutableList.of(), Optional.empty(), 0,
                ImmutableList.of(), Optional.empty());
    }

    private static WorkItemView view(String id, String title)
    {
        return new WorkItemView(id, "ws1", title, WorkItem.Kind.DEVELOP, "", WorkItem.CompletionRule.MERGED_DELIVERY, WorkItem.State.PLANNED, 1,
                ImmutableList.of(), ImmutableList.of(), NOW, NOW, WorkItem.Priority.NORMAL, ImmutableList.of(), Optional.of("LOCAL:w1"), 0, false, ImmutableList.of(),
                Optional.empty());
    }

    private static ModelSettingsService.Provider provider(String id, String label, AgentProviderStatus.Readiness readiness, String model, String effort)
    {
        return new ModelSettingsService.Provider(id, label, Optional.empty(), readiness, Optional.empty(), "", Optional.empty(),
                new AgentCapabilities(true, true, true, ImmutableSet.of(AgentPermissionPolicy.AUTO), ImmutableSet.of()), ImmutableList.of(), model, effort);
    }
}
