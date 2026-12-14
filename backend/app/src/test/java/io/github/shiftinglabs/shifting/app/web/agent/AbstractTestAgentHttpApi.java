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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentApprovalService;
import io.github.shiftinglabs.shifting.agent.core.AgentCompletionService;
import io.github.shiftinglabs.shifting.agent.core.AgentResourceService;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskService;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.app.agent.DevelopmentGitInspector;
import io.github.shiftinglabs.shifting.app.agent.DevelopmentPublicationFacts;
import io.github.shiftinglabs.shifting.app.agent.InteractiveAgentTaskCreator;
import io.github.shiftinglabs.shifting.app.agent.impl.DeterministicAgent;
import io.github.shiftinglabs.shifting.app.agent.runtime.CliLane;
import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubPullRequestReadClient;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubRepoClient;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService.GitHubCredential;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingReadSession;
import io.github.shiftinglabs.shifting.app.service.settings.ModelCatalogs;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceCodeSyncResult;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingRead;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspacePaths;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceProvisioningService;
import io.github.shiftinglabs.shifting.core.domain.FetchedPullRequest;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.UserProfile;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccess;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.hosting.RemoteHostingAccount;
import io.github.shiftinglabs.shifting.core.hosting.RemoteHostingRepository;
import io.github.shiftinglabs.shifting.core.store.HostingIdentityStore;
import io.github.shiftinglabs.shifting.core.store.HostingPullRequestStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.RepositoryIssueStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

import static com.google.common.base.Preconditions.checkState;
import static io.github.shiftinglabs.shifting.app.git.GitTestSupport.configureUser;
import static io.github.shiftinglabs.shifting.core.hosting.HostingProvider.GITHUB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

/**
 * Spring context and fixtures shared by the agent HTTP tests. The tests are split across subclasses so
 * Surefire's forks share their runtime. Subclasses add no Spring configuration, so each fork boots
 * this context once.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "server.shutdown=immediate",
                "shifting.agent.desktop-session-token=test-session",
                "shifting.agent.runtime-root=${java.io.tmpdir}/shifting-agent-http-${random.uuid}",
                "shifting.workspace.root=${java.io.tmpdir}/shifting-agent-workspace-${random.uuid}"
        })
@Import(AbstractTestAgentHttpApi.DeterministicLane.class)
abstract class AbstractTestAgentHttpApi
{
    @TestConfiguration
    static class DeterministicLane
    {
        @Bean
        DeterministicAgent deterministicAgentDriver()
        {
            return new DeterministicAgent(AgentLaneId.CODEX_CLI);
        }

        @Bean
        DeterministicAgent deterministicClaudeAgentDriver()
        {
            return new DeterministicAgent(AgentLaneId.CLAUDE_CLI);
        }

        @Bean
        CliLane deterministicCodexLane()
        {
            return deterministicAgentDriver().lane();
        }

        @Bean
        CliLane deterministicClaudeLane()
        {
            return deterministicClaudeAgentDriver().lane();
        }

        @Bean
        @Primary
        WorkspaceProvisioningService testWorkspaceProvisioningService()
        {
            return mock(WorkspaceProvisioningService.class);
        }
    }

    protected static final String SESSION_TOKEN = "test-session";
    protected static final String REPOSITORY = "shifting/agent-e2e";
    private static final String ORIGIN = "https://github.com/" + REPOSITORY + ".git";
    protected static final AtomicLong NEXT_REPOSITORY_ID = new AtomicLong(10_000);

    @TempDir
    private static Path repositoryTemplate;

    @LocalServerPort
    private int port;

    @Autowired
    protected TestRestTemplate rest;

    @Autowired
    protected ObjectMapper objectMapper;

    @Autowired
    protected WorkspacePaths workspacePaths;

    @Autowired
    protected WorkspaceStore workspaces;

    @Autowired
    protected WorkspaceProvisioningService provisioning;

    @Autowired
    private ModelCatalogs catalogs;

    @Autowired
    protected AgentTaskService tasks;

    @Autowired
    protected AgentTurnService turns;

    @Autowired
    protected AgentApprovalService approvals;

    @Autowired
    protected AgentResourceService resources;

    @Autowired
    protected AgentCompletionService completions;

    @Autowired
    protected InteractiveAgentTaskCreator taskCreator;

    @Autowired
    @Qualifier("deterministicAgentDriver")
    protected DeterministicAgent driver;

    @Autowired
    @Qualifier("deterministicClaudeAgentDriver")
    protected DeterministicAgent claudeDriver;

    @Autowired
    protected PullRequestStore pullRequests;

    @Autowired
    protected RepositoryIssueStore issueRows;

    @Autowired
    protected HostingIdentityStore hostingIdentities;

    @Autowired
    protected HostingPullRequestStore hostedPullRequests;

    @Autowired
    protected WorkItemStore workItems;

    @MockitoBean
    protected GitHubRepoClient issueClient;

    @MockitoBean
    protected JiraService jira;

    @MockitoBean
    protected GitHubPullRequestReadClient gitHub;

    @MockitoBean
    protected CredentialService credentials;

    @MockitoBean
    protected WorkspaceHostingService workspaceHosting;

    @MockitoSpyBean
    private DevelopmentGitInspector developmentGit;

    protected String workspaceId;
    protected Path repository;

    @BeforeAll
    static void prepareRepositoryTemplate()
            throws IOException, InterruptedException
    {
        run("git", "init", "-b", "main", repositoryTemplate.toString());
        configureUser(repositoryTemplate, "Shifting Test", "test@shifting.local");
        Files.writeString(repositoryTemplate.resolve("README.md"), "agent e2e\n");
        run("git", "-C", repositoryTemplate.toString(), "add", "README.md");
        run("git", "-C", repositoryTemplate.toString(), "commit", "-m", "Initial commit");
        run("git", "-C", repositoryTemplate.toString(), "remote", "add", "origin", ORIGIN);
        run("git", "-C", repositoryTemplate.toString(), "update-ref", "refs/remotes/origin/main", "HEAD");
    }

    @BeforeEach
    void setUp()
            throws IOException
    {
        // The documentation dependency must not make this client retry a rejected HTTP action.
        rest.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
        driver.reset();
        claudeDriver.reset();
        reset(provisioning);
        when(credentials.resolveGitHubCredential()).thenReturn(new GitHubCredential("pat", new UserProfile("contributor", "Sam", "", "", 0, 0, 0, "", "", "", "")));
        doReturn(new DevelopmentPublicationFacts(Optional.empty(), ImmutableList.of())).when(developmentGit).inspectPublication(any(), any());
        catalogs.refreshCatalogs();
        workspaceId = "agent-http-" + UUID.randomUUID();
        long repositoryId = NEXT_REPOSITORY_ID.incrementAndGet();
        repository = workspacePaths.repository(workspaceId);
        FileSystemUtils.copyRecursively(repositoryTemplate, repository);
        Files.writeString(workspacePaths.workspace(workspaceId).resolve(".shifting-workspace"), workspaceId + "\n" + repositoryId + "\n");

        Instant now = Instant.now();
        RepoRef selected = RepoRef.of("shifting", "agent-e2e");
        useWorkspaceHosting(new Workspace(
                workspaceId,
                "Agent HTTP test",
                repositoryId,
                selected,
                Optional.empty(),
                Optional.empty(),
                repositoryId,
                selected,
                Workspace.Topology.DIRECT,
                "main",
                ORIGIN,
                Optional.empty(),
                Optional.empty(),
                repository.toString(),
                Optional.of(now),
                Optional.of(now),
                0,
                now,
                now, HostingServer.GITHUB_COM), "contributor");
        when(provisioning.synchronizeCode(workspaceId)).thenReturn(new WorkspaceCodeSyncResult(true, ImmutableSet.of()));
    }

    protected void useWorkspaceHosting(String login)
    {
        useWorkspaceHosting(workspaces.findById(workspaceId).orElseThrow(), login);
    }

    private void useWorkspaceHosting(Workspace workspace, String login)
    {
        var instance = hostingIdentities.upsertInstance(new HostingServer(GITHUB, URI.create("https://github.com"), URI.create("https://api.github.com")));
        var account = hostingIdentities.upsertAccount(instance.id(), new RemoteHostingAccount(login, login));
        HostingReadSession session = new HostingReadSession(account.id(), "test-workspace:" + workspaceId, new HostingAccess(instance, "pat"));
        String path = workspace.monitoredRepository().fullName();
        var hosted = hostingIdentities.upsertRepository(instance.id(), new RemoteHostingRepository(Long.toString(workspace.monitoredRepositoryId()), path,
                URI.create("https://github.com/" + path), URI.create("https://github.com/" + path + ".git"), Optional.empty(),
                Optional.of(workspace.upstreamDefaultBranch().orElse(workspace.defaultBranch()))));
        // A fork binds its selected repository too; the monitored one is its upstream.
        String selectedPath = workspace.selectedRepository().fullName();
        long selected = workspace.upstreamRepositoryId().isEmpty() ? hosted.id() : hostingIdentities.upsertRepository(instance.id(), new RemoteHostingRepository(
                Long.toString(workspace.selectedRepositoryId()), selectedPath, URI.create("https://github.com/" + selectedPath), URI.create(workspace.originCloneUrl()),
                Optional.empty(), Optional.of(workspace.defaultBranch()))).id();
        workspaces.createHosted(workspace, account.id(), selected, workspace.upstreamRepositoryId().map(ignored -> hosted.id()));
        when(workspaceHosting.captureRead(workspaceId)).thenReturn(new WorkspaceHostingRead(session, hosted, login));
        when(workspaceHosting.storedRead(workspaceId)).thenReturn(new WorkspaceHostingRead(session, hosted, login));
        when(workspaceHosting.viewerLogin(workspaceId)).thenReturn(Optional.of(login));
        when(workspaceHosting.cachedRepositoryId(workspaceId)).thenReturn(Optional.of(hosted.id()));
    }

    /** Stores a repository listing under that repository's hosting identity, as every provider's sync does. */
    protected void saveListed(String path, List<FetchedPullRequest> pullRequests)
    {
        var instance = hostingIdentities.upsertInstance(new HostingServer(GITHUB, URI.create("https://github.com"), URI.create("https://api.github.com")));
        var account = hostingIdentities.upsertAccount(instance.id(), new RemoteHostingAccount("lister", "lister"));
        long repositoryId = workspaces.findById(workspaceId).filter(workspace -> workspace.monitoredRepository().fullName().equalsIgnoreCase(path))
                .flatMap(workspace -> workspaces.findHostingRepositoryId(workspaceId))
                .orElseGet(() -> hostingIdentities.upsertRepository(instance.id(), new RemoteHostingRepository(path, path, URI.create("https://github.com/" + path),
                        URI.create("https://github.com/" + path + ".git"), Optional.empty(), Optional.of("main"))).id());
        hostedPullRequests.savePage(account.id(), repositoryId, "test-listing", pullRequests);
    }

    protected Map<String, Object> createTaskBody(String laneId)
    {
        return createTaskBody(laneId, "test-model", "Agent HTTP test");
    }

    protected Map<String, Object> createTaskBody(String laneId, String model, String message)
    {
        return ImmutableMap.of(
                "taskId", UUID.randomUUID().toString(),
                "workspaceId", workspaceId,
                "laneId", laneId,
                "message", message,
                "idempotencyKey", "create-" + UUID.randomUUID(),
                "defaults", ImmutableMap.of(
                        "model", model,
                        "effort", "high",
                        "permissionPolicy", "AUTO",
                        "developmentAutomation", ImmutableMap.of("level", "DRAFT_PR")));
    }

    protected JsonNode startTurn(String taskId, String message, String idempotencyKey)
            throws Exception
    {
        // The task's last turn and its delivery settle after their own request returns.
        awaitContinuationSettled(taskId);
        ResponseEntity<JsonNode> response = post("/agent/tasks/" + taskId + "/turns", ImmutableMap.of("message", message, "expectedVersion", taskVersion(taskId)), idempotencyKey);
        assertThat(response.getStatusCode()).as("start response: %s", response.getBody()).isEqualTo(HttpStatus.ACCEPTED);
        return response.getBody();
    }

    protected long taskVersion(String taskId)
    {
        return get("/agent/tasks/" + taskId + "?workspaceId=" + workspaceId)
                .getBody()
                .required("version")
                .asLong();
    }

    protected void updateDefaults(String taskId, String model)
            throws Exception
    {
        HttpHeaders updateHeaders = headers();
        updateHeaders.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<JsonNode> updated = rest.exchange(
                url("/agent/tasks/" + taskId + "/defaults?workspaceId=" + workspaceId),
                HttpMethod.PUT,
                new HttpEntity<>(objectMapper.writeValueAsString(ImmutableMap.of(
                        "expectedVersion", taskVersion(taskId),
                        "defaults", ImmutableMap.of("model", model, "effort", "high", "permissionPolicy", "AUTO"))), updateHeaders),
                JsonNode.class);
        assertThat(updated.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    protected ResponseEntity<JsonNode> get(String path)
    {
        return rest.exchange(url(path), HttpMethod.GET, new HttpEntity<>(headers()), JsonNode.class);
    }

    protected ResponseEntity<JsonNode> delete(String path)
    {
        return rest.exchange(url(path), HttpMethod.DELETE, new HttpEntity<>(headers()), JsonNode.class);
    }

    protected ResponseEntity<JsonNode> post(String path, Object body, String idempotencyKey)
            throws Exception
    {
        HttpHeaders requestHeaders = headers();
        requestHeaders.setContentType(MediaType.APPLICATION_JSON);
        if (idempotencyKey != null) {
            requestHeaders.set("Idempotency-Key", idempotencyKey);
        }
        ResponseEntity<JsonNode> response = rest.exchange(url(path), HttpMethod.POST, new HttpEntity<>(objectMapper.writeValueAsString(body), requestHeaders), JsonNode.class);
        JsonNode result = response.getBody();
        // Immediate provider completion still leaves the real Git checker running; later
        // fixture actions require its ownership to settle. Held provider turns remain immediate.
        if (response.getStatusCode().is2xxSuccessful() && result != null) {
            if (path.equals("/agent/tasks") && result.path("mutationClaim").isNull()) {
                awaitContinuationSettled(result.required("id").asText());
            }
            else if (result.path("state").asText().equals("COMPLETED") && result.hasNonNull("taskId")) {
                awaitContinuationSettled(result.required("taskId").asText());
            }
        }
        return response;
    }

    protected void awaitContinuationSettled(String taskId)
    {
        // A terminal provider turn still has real Git inspections to finish across the four test JVMs.
        // This is an integration completion bound, separate from the short in-memory fixture waits.
        await().alias("development continuation for task " + taskId)
                .pollInSameThread()
                .pollDelay(Duration.ZERO)
                .pollInterval(Duration.ofMillis(50))
                .atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> {
                    ResponseEntity<JsonNode> response = get("/agent/tasks/" + taskId + "?workspaceId=" + workspaceId);
                    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
                    JsonNode current = response.getBody();
                    assertThat(current.required("developmentContinuationUnfinished").asBoolean())
                            .as("Unfinished continuation; last task response: %s", current).isFalse();
                    assertThat(current.required("mutationClaim").isNull())
                            .as("Retained mutation claim; last task response: %s", current).isTrue();
                });
    }

    protected HttpHeaders headers()
    {
        HttpHeaders headers = new HttpHeaders();
        headers.set(AgentController.SESSION_HEADER, SESSION_TOKEN);
        return headers;
    }

    protected static void awaitCondition(BooleanSupplier condition)
    {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!condition.getAsBoolean()) {
            checkState(System.nanoTime() < deadline, "condition was not met before the deadline");
            try {
                Thread.sleep(5);
            }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("interrupted while waiting", e);
            }
        }
    }

    protected String url(String path)
    {
        return "http://127.0.0.1:" + port + path;
    }

    protected static String run(String... command)
            throws IOException, InterruptedException
    {
        Process process = new ProcessBuilder(command)
                .redirectErrorStream(true)
                .start();
        String output = new String(process.getInputStream().readAllBytes());
        int exitCode = process.waitFor();
        checkState(exitCode == 0, "Command failed: " + output);
        return output.strip();
    }
}
