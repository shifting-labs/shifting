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
import io.github.shiftinglabs.shifting.agent.core.AgentEventService;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskService;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentAutomation;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.app.agent.impl.DeterministicAgent;
import io.github.shiftinglabs.shifting.app.agent.runtime.CliLane;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Approval;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Claim;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.ClaimEnvelope;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Identity;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Invitation;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.ContinueTask;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.Operation;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.PullRequestTarget;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.Request;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.SignedRequest;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.StartReview;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.StartTask;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubAccountClient;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubPullRequestReadClient;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubPullRequestWriteClient;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubRepoClient;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.github.GhCliService;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingIntegrations;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelType;
import io.github.shiftinglabs.shifting.app.service.settings.AppSettingsService;
import io.github.shiftinglabs.shifting.app.service.settings.ModelCatalogs;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceCodeSyncResult;
import io.github.shiftinglabs.shifting.app.workspace.WorkspacePaths;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceProvisioningService;
import io.github.shiftinglabs.shifting.core.domain.CompanionRequest;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.UserProfile;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingCredential;
import io.github.shiftinglabs.shifting.core.hosting.HostingProvider;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.hosting.HostingTarget;
import io.github.shiftinglabs.shifting.core.hosting.RemoteHostingAccount;
import io.github.shiftinglabs.shifting.core.hosting.RemoteHostingRepository;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.store.CompanionRequestStore;
import io.github.shiftinglabs.shifting.core.store.HostingCredentialStore;
import io.github.shiftinglabs.shifting.core.store.HostingIdentityStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.credential.CredentialCipher;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockReset;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

import static io.github.shiftinglabs.shifting.app.companion.CompanionIntegrationFixture.REPOSITORY;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.ACCOUNT;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.MAC;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.NOW;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.PHONE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "bytequay.agent.desktop-session-token=companion-integration-session")
@AutoConfigureMockMvc
@Import(TestCompanionCommandIntegration.Configuration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Execution(ExecutionMode.SAME_THREAD)
@DirtiesContext
class TestCompanionCommandIntegration
{
    private static final Path ROOT = Path.of(System.getProperty("java.io.tmpdir"), "bytequay-companion-integration-" + UUID.randomUUID());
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
    private ModelSettingsService models;
    @Autowired
    private ModelCatalogs catalogs;
    @Autowired
    private AppSettingsService settings;
    @Autowired
    private GitCommandRunner git;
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
        registry.add("bytequay.agent.runtime-root", () -> ROOT.resolve("runtime").toString());
        registry.add("bytequay.workspace.root", () -> ROOT.resolve("workspaces").toString());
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
                URI.create("https://github.com/" + REPOSITORY), URI.create(CompanionIntegrationFixture.URL), Optional.empty(), Optional.of("main")));
        RepoRef repo = RepoRef.of("example", "companion-fixture");
        Workspace workspace = new Workspace(WORKSPACE, "Companion fixture", 101, repo, Optional.empty(), Optional.empty(), 101, repo, Workspace.Topology.DIRECT,
                "main", CompanionIntegrationFixture.URL, Optional.empty(), Optional.empty(), fixture.repository.toString(), Optional.of(now), Optional.of(now), 0,
                now, now, HostingServer.GITHUB_COM);
        workspaces.createHosted(workspace, accountId, hosted.id(), Optional.empty());
        Files.writeString(paths.workspace(WORKSPACE).resolve(".bytequay-workspace"), WORKSPACE + "\n101\n");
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

    @Test
    void startsAnExactHeadPrivateReviewAndKeepsDuplicateDeliveryLocal()
            throws Exception
    {
        driver.holdNextTurn();
        SignedRequest command = signed(new StartReview(target(7), ImmutableList.of()));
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
        String content = mvc.perform(post("/agent/companion/requests").header("X-ByteQuay-Session", "companion-integration-session")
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
