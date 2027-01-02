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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentApprovalService;
import io.github.shiftinglabs.shifting.agent.core.AgentEventService;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskService;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentAutomation;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultReport;
import io.github.shiftinglabs.shifting.app.agenda.AgendaRefs;
import io.github.shiftinglabs.shifting.app.agenda.AgendaService;
import io.github.shiftinglabs.shifting.app.agenda.ItemTaskStarter;
import io.github.shiftinglabs.shifting.app.agenda.QueueFixes;
import io.github.shiftinglabs.shifting.app.agent.impl.DeterministicAgent;
import io.github.shiftinglabs.shifting.app.agent.runtime.CliLane;
import io.github.shiftinglabs.shifting.app.assistant.AssistantFindings;
import io.github.shiftinglabs.shifting.app.assistant.AssistantService;
import io.github.shiftinglabs.shifting.app.calendar.ReminderService;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Act;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Option;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Restart;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.StopTurn;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Approval;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Claim;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.ClaimEnvelope;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Identity;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Invitation;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.ContinueTask;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.HomeAction;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.Operation;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.PullRequestTarget;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.Request;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.SignedRequest;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.StartReview;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.StartTask;
import io.github.shiftinglabs.shifting.app.discussion.ReviewFixService;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.home.CardThreads;
import io.github.shiftinglabs.shifting.app.home.HomeDecisions;
import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubAccountClient;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubPullRequestReadClient;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubPullRequestWriteClient;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubRepoClient;
import io.github.shiftinglabs.shifting.app.review.AgentReviewService;
import io.github.shiftinglabs.shifting.app.review.ReviewFindingService;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.github.GhCliService;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingIntegrations;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelType;
import io.github.shiftinglabs.shifting.app.service.settings.AppSettingsService;
import io.github.shiftinglabs.shifting.app.service.settings.ModelCatalogs;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.app.steps.WaitingSteps;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemCloser;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceCodeSyncResult;
import io.github.shiftinglabs.shifting.app.workspace.WorkspacePaths;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceProvisioningService;
import io.github.shiftinglabs.shifting.core.domain.AgendaDay;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.AssistantConversation;
import io.github.shiftinglabs.shifting.core.domain.AssistantItem;
import io.github.shiftinglabs.shifting.core.domain.AssistantTaskDraft;
import io.github.shiftinglabs.shifting.core.domain.CompanionRequest;
import io.github.shiftinglabs.shifting.core.domain.IssueStanding;
import io.github.shiftinglabs.shifting.core.domain.IssueStatus;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssue;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssueDetail;
import io.github.shiftinglabs.shifting.core.domain.UserProfile;
import io.github.shiftinglabs.shifting.core.domain.WorkRef;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingCredential;
import io.github.shiftinglabs.shifting.core.hosting.HostingProvider;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.hosting.HostingTarget;
import io.github.shiftinglabs.shifting.core.hosting.RemoteHostingAccount;
import io.github.shiftinglabs.shifting.core.hosting.RemoteHostingRepository;
import io.github.shiftinglabs.shifting.core.hosting.RepositoryVisibility;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.store.AgendaStore;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import io.github.shiftinglabs.shifting.core.store.AssistantStore;
import io.github.shiftinglabs.shifting.core.store.CompanionRequestStore;
import io.github.shiftinglabs.shifting.core.store.HostingCredentialStore;
import io.github.shiftinglabs.shifting.core.store.HostingIdentityStore;
import io.github.shiftinglabs.shifting.core.store.RepositoryIssueDetailStore;
import io.github.shiftinglabs.shifting.core.store.RepositoryIssueStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.credential.CredentialCipher;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockReset;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static io.github.shiftinglabs.shifting.app.companion.CompanionIntegrationFixture.REPOSITORY;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.ACCOUNT;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.MAC;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.NOW;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.PHONE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "shifting.agent.desktop-session-token=companion-integration-session")
@AutoConfigureMockMvc
@Import(TestCompanionCommandIntegration.Configuration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Execution(ExecutionMode.SAME_THREAD)
@DirtiesContext
class TestCompanionCommandIntegration
{
    private static final Path ROOT = Path.of(System.getProperty("java.io.tmpdir"), "shifting-companion-integration-" + UUID.randomUUID());
    private static final String WORKSPACE = "companion-fixture";
    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper mapper;
    @Autowired
    private CompanionPairingService pairing;
    @Autowired
    private CompanionRequestService requests;
    @Autowired
    private CompanionRequestStore requestStore;
    @Autowired
    private AgentTaskService tasks;
    @Autowired
    private AgentTaskStore taskStore;
    @Autowired
    private AgentTurnStore turns;
    @Autowired
    private AgentTurnService turnService;
    @Autowired
    private AgentEventService events;
    @Autowired
    private AgentReviewStore reviews;
    @Autowired
    private DeterministicAgent driver;
    @Autowired
    private WorkspacePaths paths;
    @Autowired
    private WorkspaceStore workspaces;
    @Autowired
    private HostingIdentityStore identities;
    @Autowired
    private RepositoryIssueStore issues;
    @Autowired
    private RepositoryIssueDetailStore issueDetails;
    @Autowired
    private AssistantService assistant;
    @Autowired
    private AssistantStore conversations;
    @Autowired
    private ModelSettingsService models;
    @Autowired
    private ModelCatalogs catalogs;
    @Autowired
    private AppSettingsService settings;
    @Autowired
    private GitCommandRunner git;
    @Autowired
    private AgendaStore agendas;
    @Autowired
    private AgendaService agenda;
    @Autowired
    private HomeDecisions decisions;
    @Autowired
    private AppSettingsStore appSettings;
    @MockitoBean(reset = MockReset.NONE)
    private HostingIntegrations integrations;
    @MockitoBean(reset = MockReset.NONE)
    private HostingCredentialStore credentials;
    @MockitoBean(reset = MockReset.NONE)
    private CredentialService credentialService;
    @MockitoBean(reset = MockReset.NONE)
    private CredentialCipher cipher;
    @MockitoBean(reset = MockReset.NONE)
    private WorkspaceProvisioningService provisioning;
    @MockitoBean(reset = MockReset.NONE)
    private GitHubAccountClient accountClient;
    @MockitoBean(reset = MockReset.NONE)
    private GitHubRepoClient repoClient;
    @MockitoBean(reset = MockReset.NONE)
    private GitHubPullRequestReadClient readClient;
    @MockitoBean(reset = MockReset.NONE)
    private GitHubPullRequestWriteClient writeClient;
    @MockitoBean(reset = MockReset.NONE)
    private GhCliService gh;
    @MockitoBean(reset = MockReset.NONE)
    private JiraService jira;
    private CompanionIntegrationFixture fixture;
    private long accountId;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry)
            throws IOException
    {
        Files.createDirectories(ROOT);
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + ROOT.resolve("fixture.db") + "?foreign_keys=ON");
        registry.add("shifting.agent.runtime-root", () -> ROOT.resolve("runtime").toString());
        registry.add("shifting.workspace.root", () -> ROOT.resolve("workspaces").toString());
    }

    @BeforeAll
    void prepare()
            throws Exception
    {
        fixture = new CompanionIntegrationFixture(paths.workspace(WORKSPACE), git);
        when(integrations.of(any(HostingServer.class))).thenReturn(fixture.integration);
        when(integrations.of(any(HostingTarget.class))).thenReturn(fixture.integration);
        when(integrations.of(any(HostingProvider.class), any())).thenReturn(fixture.integration);
        when(credentialService.gitAuthenticationEnvironment(anyString(), anyList())).thenReturn(ImmutableMap.of());
        when(credentialService.resolveGitHubToken()).thenReturn("fixture-token");
        when(credentialService.resolveGitHubCredential()).thenReturn(new CredentialService.GitHubCredential("fixture-token",
                new UserProfile("viewer", "Fixture viewer", "", "", 0, 0, 0, "", "", "", "")));
        Instant now = Instant.ofEpochMilli(NOW);
        var instance = identities.upsertInstance(HostingServer.GITHUB_COM);
        var account = identities.upsertAccount(instance.id(), new RemoteHostingAccount("viewer", "viewer"));
        accountId = account.id();
        when(credentials.find(accountId)).thenReturn(Optional.of(new HostingCredential(accountId, "fixture-token", HostingCredential.Source.TOKEN)));
        var hosted = identities.upsertRepository(instance.id(), new RemoteHostingRepository("101", REPOSITORY,
                URI.create("https://github.com/" + REPOSITORY), URI.create(CompanionIntegrationFixture.URL), Optional.empty(), Optional.of("main"), RepositoryVisibility.PUBLIC));
        RepoRef repo = RepoRef.of("example", "companion-fixture");
        Workspace workspace = new Workspace(WORKSPACE, "Companion fixture", 101, repo, Optional.empty(), Optional.empty(), 101, repo, Workspace.Topology.DIRECT,
                "main", CompanionIntegrationFixture.URL, Optional.empty(), Optional.empty(), fixture.repository.toString(), Optional.of(now), Optional.of(now), 0,
                now, now, HostingServer.GITHUB_COM);
        workspaces.createHosted(workspace, accountId, hosted.id(), Optional.empty());
        Files.writeString(paths.workspace(WORKSPACE).resolve(".shifting-workspace"), WORKSPACE + "\n101\n");
        when(provisioning.synchronizeCode(WORKSPACE)).thenReturn(WorkspaceCodeSyncResult.success(ImmutableSet.of()));
        catalogs.refreshCatalogs();
        models.setWorkspaceOverride(WORKSPACE, AgentModelType.DEVELOPMENT, AgentLaneId.CODEX_CLI.value(), "test-model", Optional.of("high"));
        models.setWorkspaceOverride(WORKSPACE, AgentModelType.REVIEW, AgentLaneId.CODEX_CLI.value(), "test-model", Optional.of("high"));
        settings.saveDevelopmentAutomation(DevelopmentAutomation.LOCAL_ONLY);
        ClaimEnvelope envelope = mapper.readValue(CompanionRequestsFixture.fixture("pairing-claim.json"), ClaimEnvelope.class);
        Claim claim = mapper.readValue(Base64.getDecoder().decode(envelope.payload()), Claim.class);
        pairing.enable(new Identity(MAC, ACCOUNT, "Fixture Mac", claim.phonePublicKey()));
        pairing.invite(new Invitation(claim.invitationId(), claim.issuedAt(), claim.expiresAt()));
        pairing.claim(envelope);
        pairing.approve(new Approval(claim.invitationId(), claim.claimId()));
    }

    @Test
    void startsAndContinuesARealTaskWithoutReplayingSignedRequests()
            throws Exception
    {
        SignedRequest start = signed(new StartTask(WORKSPACE, "Explain the fixture change"));
        JsonNode accepted = accept(start);
        assertThat(accepted.path("status").asText()).isEqualTo("accepted");
        CompanionRequest completed = completed(accepted.path("requestID").asText());
        TaskId taskId = TaskId.valueOf(completed.result().orElseThrow().id());
        awaitTurn(taskId, "companion:" + completed.id());
        assertThat(mapper.writeValueAsString(events.readAfter(taskId, 0, 100))).contains("deterministic: Explain the fixture change");
        awaitIdle(taskId);
        long opened = driver.openCount();
        assertThat(accept(start).path("result").path("id").asText()).isEqualTo(taskId.toString());
        requests.dispatch();
        assertThat(turns.list(taskId)).hasSize(1);
        assertThat(driver.openCount()).isEqualTo(opened);

        SignedRequest followUp = signed(new ContinueTask(WORKSPACE, taskId.toString(), tasks.get(taskId).version(), "Explain the next step"));
        CompanionRequest followed = completed(accept(followUp).path("requestID").asText());
        awaitTurn(taskId, "companion:" + followed.id());
        assertThat(mapper.writeValueAsString(events.readAfter(taskId, 0, 100))).contains("deterministic: Explain the next step");
        awaitIdle(taskId);
        opened = driver.openCount();
        assertThat(accept(followUp).path("result").path("id").asText()).isEqualTo(followed.result().orElseThrow().id());
        requests.dispatch();
        assertThat(turns.list(taskId)).hasSize(2);
        assertThat(driver.openCount()).isEqualTo(opened);
        verifyNoInteractions(cipher, writeClient, repoClient, jira, gh);
    }

    /** Nothing stands in for the start here, since only the real one refuses what it does not expect. */
    @Test
    void anotherComputersCallNeverGetsAStoredSignIn()
            throws Exception
    {
        when(credentialService.gitHubTokenValue()).thenReturn(Optional.of("made-up-token"));
        // Another spelling of the path reaches the same handler, and so the same answer.
        for (String path : ImmutableList.of("/api/auth/github/token/value", "/%61pi/auth/github/token/value", "/api/auth;parameter=value/github/token/value")) {
            mvc.perform(get(URI.create(path)).header("X-Shifting-Session", "companion-integration-session")).andExpect(status().isOk());
            mvc.perform(ofAnotherComputer(get(URI.create(path)))).andExpect(status().isForbidden()).andExpect(content().string(not(containsString("made-up-token"))));
            mvc.perform(ofAnotherComputer(head(URI.create(path)))).andExpect(status().isForbidden());
        }
        // A phone that it paired itself would be given them.
        for (String path : ImmutableList.of("enable", "claim", "approve", "account-phones", "requests")) {
            mvc.perform(ofAnotherComputer(post("/agent/companion/" + path)).content("{}")).andExpect(status().isForbidden());
        }
        mvc.perform(ofAnotherComputer(get("/agent/companion/receipts"))).andExpect(status().isForbidden());
        // Its own status is its to send.
        String own = mvc.perform(get("/agent/companion/computer-status").header("X-Shifting-Session", "companion-integration-session"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        mvc.perform(ofAnotherComputer(post("/agent/companion/computers")).content(own)).andExpect(status().isOk());
    }

    private static MockHttpServletRequestBuilder ofAnotherComputer(MockHttpServletRequestBuilder request)
    {
        return request.header("X-Shifting-Session", "companion-integration-session").header("X-Shifting-Computer", "6f2b8a5e-0b1c-4a7e-9d55-2f0c6e1d3a77")
                .contentType("application/json");
    }

    @Test
    void anIssueWhosePageThePhoneShowsIsWhatItsTaskStartsFrom()
            throws Exception
    {
        SignedRequest start = signed(new StartTask(WORKSPACE, "Blank error on a large upload.\n\n" + issue(31, "Blank error on a large upload") + "\n\nKeep it small"));
        CompanionRequest completed = completed(accept(start).path("requestID").asText());
        TaskId taskId = TaskId.valueOf(completed.result().orElseThrow().id());
        awaitTurn(taskId, "companion:" + completed.id());
        awaitIdle(taskId);

        assertThat(turns.list(taskId).getFirst().start().orElseThrow().from()).extracting(WorkRef::name, WorkRef::title)
                .containsExactly(tuple(REPOSITORY + "#31", "Blank error on a large upload"));
        assertThat(accept(start).path("result").path("id").asText()).isEqualTo(taskId.toString());
        requests.dispatch();
        assertThat(turns.list(taskId)).hasSize(1);
    }

    /** From the draft's Start button, which is not the issue's own. */
    @Test
    void anIssueThatADraftOfTheAssistantIsAboutIsWhatItsTaskStartsFrom()
    {
        issue(32, "Name the limit in the docs");
        String conversation = UUID.randomUUID().toString();
        TaskId taskId = TaskId.random();
        AssistantItem drafted = AssistantItem.taskDraft(conversation, Instant.ofEpochMilli(NOW), "write it down", new AssistantTaskDraft(WORKSPACE, REPOSITORY, "",
                taskId.toString(), Optional.of(AgendaRefs.issue(workspaces.findById(WORKSPACE).orElseThrow(), 32))));
        conversations.save(AssistantConversation.start(conversation, "The limit", Instant.ofEpochMilli(NOW)));
        conversations.add(drafted);

        assistant.startDraft(conversation, drafted.id(), "write it down", "");
        awaitTurn(taskId, "assistant-draft:" + drafted.id());
        awaitIdle(taskId);

        assertThat(turns.list(taskId).getFirst().start().orElseThrow().from()).extracting(WorkRef::name, WorkRef::title)
                .containsExactly(tuple(REPOSITORY + "#32", "Name the limit in the docs"));
        assistant.startDraft(conversation, drafted.id(), "write it down", "");
        assertThat(turns.list(taskId)).hasSize(1);
    }

    /** An open issue as Shifting saved it, by its address. */
    private String issue(int number, String title)
    {
        long repository = workspaces.findHostingRepositoryId(WORKSPACE).orElseThrow();
        String address = "https://github.com/" + REPOSITORY + "/issues/" + number;
        Instant now = Instant.ofEpochMilli(NOW);
        issues.saveSyncPage(repository, ImmutableList.of(new RepositoryIssue(number * 10L, number, title, "It is 10 MB.", "ben", "", address, ImmutableList.of(),
                ImmutableList.of(), 0, now, now, Optional.empty())));
        issueDetails.save(new RepositoryIssueDetail(repository, number, ImmutableList.of(), null, ImmutableList.of(), Optional.of(now),
                Optional.of(new IssueStanding(IssueStatus.OPEN, ImmutableList.of(), Optional.empty(), Optional.empty(), ImmutableList.of(), ImmutableList.of()))));
        return address;
    }

    @Test
    void startsAnExactHeadPrivateReviewAndKeepsDuplicateDeliveryLocal()
            throws Exception
    {
        driver.holdNextTurn();
        SignedRequest command = signed(new StartReview(target(7), ImmutableList.of(), Optional.empty()));
        CompanionRequest result = completed(accept(command).path("requestID").asText());
        var review = reviews.findReview(result.result().orElseThrow().id()).orElseThrow();
        assertThat(reviews.listRuns(review.id())).singleElement().satisfies(run -> assertThat(run.headSha()).isEqualTo(fixture.head));
        TaskId taskId = TaskId.valueOf(review.taskId());
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(turns.findActive(taskId)).hasValueSatisfying(
                turn -> assertThat(turn.providerTurnReference()).isPresent()));
        long opened = driver.openCount();
        assertThat(accept(command).path("result").path("id").asText()).isEqualTo(review.id());
        requests.dispatch();
        assertThat(reviews.listRuns(review.id())).hasSize(1);
        assertThat(driver.openCount()).isEqualTo(opened);
        turnService.cancel(turns.findActive(taskId).orElseThrow().id());
        // The stop ended the held turn; answering it now changes nothing.
        driver.completeHeldTurn();
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(turns.findActive(taskId)).isEmpty());
        verify(fixture.writer, never()).submitReview(any(), anyInt(), any(), anyString(), anyList(), anyString());
    }

    @Test
    void aPickSetAsideTwiceIsDoneOnceLoggedOnceAndLearnedOnce()
            throws Exception
    {
        AgendaItem listed = pick("w41");
        AgendaItem other = pick("w42");
        LocalDate today = LocalDate.ofInstant(Instant.ofEpochMilli(NOW), ZoneId.systemDefault());
        Instant now = Instant.ofEpochMilli(NOW);
        agendas.save(new AgendaDay(today, now, now, now, ImmutableSet.of(), ImmutableList.of(listed, other), ImmutableMap.of(), Optional.empty(), Optional.empty(),
                Optional.empty()));

        // The first tap does it, and its replay is the same request.
        SignedRequest first = signed(new HomeAction("pick:work:w41", "less", Optional.empty(), ImmutableList.of()));
        CompanionRequest less = completed(accept(first).path("requestID").asText());
        assertThat(less.message()).isEqualTo("Fewer picks like this");
        Optional<String> learned = appSettings.get("picks.settings");
        assertThat(learned.orElseThrow()).contains("work:w41");
        accept(first);
        requests.dispatch();
        assertThat(requestStore.find(less.id()).orElseThrow().updatedAt()).isEqualTo(less.updatedAt());

        // The same tap again, such as one sent because the first answer never came, answers as the first did.
        CompanionRequest again = completed(accept(signed(new HomeAction("pick:work:w41", "less", Optional.empty(), ImmutableList.of()))).path("requestID").asText());
        assertThat(again.id()).isNotEqualTo(less.id());
        assertThat(again.message()).isEqualTo(less.message());
        assertThat(again.result()).isEqualTo(less.result());
        // One set aside on the Mac is done too; the Mac's own mark logs nothing.
        agenda.mark("work:w42", Optional.of(AgendaDay.Mark.TOMORROW));
        assertThat(completed(accept(signed(new HomeAction("pick:work:w42", "tomorrow", Optional.empty(), ImmutableList.of()))).path("requestID").asText()).message())
                .isEqualTo("Tomorrow");

        // The opposite mark is refused, and changes neither.
        for (HomeAction opposite : ImmutableList.of(new HomeAction("pick:work:w41", "tomorrow", Optional.empty(), ImmutableList.of()),
                new HomeAction("pick:work:w42", "less", Optional.empty(), ImmutableList.of()))) {
            String id = accept(signed(opposite)).path("requestID").asText();
            requests.dispatch();
            await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(requestStore.find(id).orElseThrow().state()).isEqualTo(CompanionRequest.State.REJECTED));
            assertThat(requestStore.find(id).orElseThrow().message()).isEqualTo("That pick is no longer on today's list");
        }
        assertThat(agendas.find(today).orElseThrow().marks()).containsExactlyInAnyOrderEntriesOf(ImmutableMap.of("work:w41", AgendaDay.Mark.LESS,
                "work:w42", AgendaDay.Mark.TOMORROW));
        assertThat(decisions.recent()).filteredOn(decision -> decision.card().startsWith("pick:work:w4")).singleElement()
                .satisfies(decision -> assertThat(decision.card()).isEqualTo("pick:work:w41"));
        assertThat(appSettings.get("picks.settings")).isEqualTo(learned);
    }

    @Test
    void aStuckTurnThatEndedLeavesTheTurnItsTaskWentOnWith()
            throws Exception
    {
        settings.saveDevelopmentAutomation(DevelopmentAutomation.DEFAULT);
        try {
            for (String option : ImmutableList.of("stop", "restart")) {
                driver.reportNextTurn(new DevelopmentResultReport(true, Optional.empty()));
                driver.holdNextTurn();
                CompanionRequest started = completed(accept(signed(new StartTask(WORKSPACE, "Change the fixture, " + option))).path("requestID").asText());
                TaskId taskId = TaskId.valueOf(started.result().orElseThrow().id());
                AgentTurn stuck = awaitRunning(taskId);
                Files.writeString(tasks.get(taskId).taskWorktree().orElseThrow().canonicalWorktree().resolve("CHANGED.md"), "Changed\n");

                CompanionHomeReader home = mock(CompanionHomeReader.class);
                Act act = option.equals("stop") ? new StopTurn(taskId.toString(), stuck.id().toString())
                        : new Restart(taskId.toString(), stuck.id().toString(), "Continue where you left off.");
                when(home.offered("notice:stuck")).thenReturn(Optional.of(ImmutableList.of(new Option(option, option, option, Optional.empty(), false, Optional.of(act)))));
                CompanionHomeActions actions = new CompanionHomeActions(home, mock(AgentApprovalStore.class), mock(AgentApprovalService.class), taskStore, turnService,
                        agenda, mock(ItemTaskStarter.class), mock(AgentReviewService.class), mock(ReviewFindingService.class), mock(ReviewFixService.class),
                        mock(AssistantFindings.class), mock(PullRequestService.class), decisions, mock(CardThreads.class), mock(AssistantService.class),
                        mock(QueueFixes.class), mock(ReminderService.class), mock(WorkItemCloser.class), mock(WaitingSteps.class), Clock.systemUTC());
                // The turn runs as the tap is checked; before it is stopped, it ends and the Mac has gone on to commit its work.
                AtomicReference<AgentTurn> following = new AtomicReference<>();
                Runnable goesOn = () -> {
                    driver.holdNextTurn();
                    driver.completeHeldTurn();
                    await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(turns.findActive(taskId)).hasValueSatisfying(turn -> {
                        assertThat(turn.developmentOrigin()).isPresent();
                        assertThat(turn.providerTurnReference()).isPresent();
                    }));
                    following.set(turns.findActive(taskId).orElseThrow());
                };
                assertThatThrownBy(() -> actions.run(new HomeAction("notice:stuck", option, Optional.empty(), ImmutableList.of()), "companion:" + option, goesOn,
                        _ -> {
                            throw new AssertionError("Sends no words");
                        })).as(option).isInstanceOf(CompanionRefused.class).hasMessage("That turn is no longer running");
                assertThat(turns.require(stuck.id()).state()).isEqualTo(TurnState.COMPLETED);
                assertThat(turns.findActive(taskId)).hasValueSatisfying(turn -> {
                    assertThat(turn.id()).isEqualTo(following.get().id());
                    assertThat(turn.cancellationRequestedAt()).isEmpty();
                });

                // Nor does anything go on from the ended turn once its task is free again.
                turnService.cancel(following.get().id());
                driver.completeHeldTurn();
                awaitIdle(taskId);
                await().during(Duration.ofMillis(1500)).atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(turns.list(taskId)).hasSize(2));
            }
        }
        finally {
            driver.reset();
            settings.saveDevelopmentAutomation(DevelopmentAutomation.LOCAL_ONLY);
        }
    }

    private AgentTurn awaitRunning(TaskId id)
    {
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(turns.findActive(id)).hasValueSatisfying(
                turn -> assertThat(turn.providerTurnReference()).isPresent()));
        return turns.findActive(id).orElseThrow();
    }

    private static AgendaItem pick(String id)
    {
        return new AgendaItem("work:" + id, AgendaItem.Reason.UNFINISHED, AgendaItem.Action.START, "Expose snapshot id", "Next in Snapshot metadata", Optional.empty(),
                Optional.of(WORKSPACE), AgendaTarget.of(AgendaTarget.Kind.WORK, WORKSPACE, id), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty());
    }

    private PullRequestTarget target(int number)
    {
        return new PullRequestTarget(WORKSPACE, Long.toString(accountId), number, fixture.head);
    }

    private SignedRequest signed(Operation operation)
            throws Exception
    {
        return CompanionRequestsFixture.signed(new Request(1, UUID.randomUUID().toString(), PHONE, MAC, ACCOUNT, NOW, NOW + 300_000, operation));
    }

    private JsonNode accept(SignedRequest signed)
            throws Exception
    {
        String content = mvc.perform(post("/agent/companion/requests").header("X-Shifting-Session", "companion-integration-session")
                        .contentType("application/json").content(mapper.writeValueAsBytes(signed)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return mapper.readTree(content);
    }

    private CompanionRequest completed(String id)
    {
        requests.dispatch();
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            CompanionRequest current = requestStore.find(id).orElseThrow();
            assertThat(current.state()).as("%s: %s", current.state(), current.message()).isEqualTo(CompanionRequest.State.COMPLETED);
        });
        return requestStore.find(id).orElseThrow();
    }

    private void awaitTurn(TaskId id, String key)
    {
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(turns.findByIdempotencyKey(id, key)).hasValueSatisfying(
                turn -> assertThat(turn.state()).isEqualTo(TurnState.COMPLETED)));
    }

    private void awaitIdle(TaskId id)
    {
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            assertThat(tasks.get(id).developmentContinuationUnfinished()).isFalse();
            assertThat(tasks.get(id).worktreeMutationClaim()).isEmpty();
        });
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Configuration
    {
        @Bean
        DeterministicAgent companionFixtureDriver()
        {
            return new DeterministicAgent(AgentLaneId.CODEX_CLI);
        }

        @Bean
        CliLane companionFixtureLane(DeterministicAgent driver)
        {
            return driver.lane();
        }

        @Bean
        @Primary
        Clock companionFixtureClock()
        {
            return Clock.fixed(Instant.ofEpochMilli(NOW), ZoneOffset.UTC);
        }

        @Bean
        @Primary
        GitCommandRunner companionFixtureGit()
        {
            return CompanionIntegrationFixture.localGit(ROOT);
        }
    }
}
