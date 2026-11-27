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
package io.github.shiftinglabs.shifting.app.web.hosting;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentProperties;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentServingGate;
import io.github.shiftinglabs.shifting.app.service.gitlab.GitLabCliStatus;
import io.github.shiftinglabs.shifting.app.service.gitlab.GlabCliService;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingConnection;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingConnectionService;
import io.github.shiftinglabs.shifting.app.web.GlobalExceptionHandler;
import io.github.shiftinglabs.shifting.app.web.agent.AgentRequestFilter;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceSummary;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccount;
import io.github.shiftinglabs.shifting.core.hosting.HostingCapabilities;
import io.github.shiftinglabs.shifting.core.hosting.HostingFailure;
import io.github.shiftinglabs.shifting.core.hosting.HostingInstance;
import io.github.shiftinglabs.shifting.core.hosting.HostingPermissions;
import io.github.shiftinglabs.shifting.core.hosting.HostingRepository;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.store.HostingCredentialStore;
import io.github.shiftinglabs.shifting.core.store.HostingIdentityStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.stream.Stream;

import static io.github.shiftinglabs.shifting.app.service.hosting.HostingIntegrationFixtures.integrations;
import static io.github.shiftinglabs.shifting.app.web.agent.AgentController.SESSION_HEADER;
import static io.github.shiftinglabs.shifting.core.hosting.HostingProvider.GITLAB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class TestHostingController
{
    private static final String SESSION = "desktop-session";
    private static final String TOKEN = "secret-token-for-provider-only";
    private static final URI WEB = URI.create("https://gitlab.company.test/team");
    private static final URI API = URI.create("https://gitlab.company.test/team/api/v4");
    private static final HostingInstance INSTANCE = new HostingInstance(3, GITLAB, WEB, API);
    private static final HostingCapabilities GITLAB_CAPABILITIES = new HostingCapabilities(false, false, true, true, false, true);
    private static final HostingAccount ACCOUNT = new HostingAccount(7, 3, "500", "alice");
    private static final String CONNECT_BODY = """
            {"provider":"GITLAB",
             "webBaseUrl":"https://gitlab.company.test/team",
             "apiBaseUrl":"https://gitlab.company.test/team/api/v4",
             "token":"secret-token-for-provider-only"}
            """;

    private final HostingConnectionService connections = mock(HostingConnectionService.class);
    private final WorkspaceHostingService workspaces = mock(WorkspaceHostingService.class);
    private final WorkspaceRepositoryService repositories = mock(WorkspaceRepositoryService.class);
    private final GlabCliService cli = mock(GlabCliService.class);

    @ParameterizedTest
    @CsvSource({
            "GET,/api/hosting/accounts",
            "POST,/api/hosting/accounts",
            "POST,/api/hosting/accounts/7/permissions",
            "POST,/api/hosting/cli/login",
            "GET,/api/hosting/gitlab/cli",
            "POST,/api/hosting/gitlab/cli/install",
            "DELETE,/api/hosting/accounts/7/credential",
            "POST,/api/hosting/accounts/7/workspaces"})
    void protectsEveryHostingEndpointWithTheDesktopSession(String method, String path)
            throws Exception
    {
        MockMvc mvc = mvc(connections);
        HttpMethod httpMethod = HttpMethod.valueOf(method);

        mvc.perform(request(httpMethod, path).contentType(MediaType.APPLICATION_JSON).content(CONNECT_BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(request(httpMethod, path).header(SESSION_HEADER, "wrong-session").contentType(MediaType.APPLICATION_JSON).content(CONNECT_BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(request(httpMethod, path).header(SESSION_HEADER, SESSION).header("Origin", "https://example.com")
                        .contentType(MediaType.APPLICATION_JSON).content(CONNECT_BODY))
                .andExpect(status().isForbidden());

        verifyNoInteractions(connections, cli);
    }

    @Test
    void checksGitLabCliSetupWithoutInstallingOrAuthenticating()
            throws Exception
    {
        when(cli.status()).thenReturn(new GitLabCliStatus(false, true));

        mvc(connections).perform(get("/api/hosting/gitlab/cli").header(SESSION_HEADER, SESSION))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ready").value(false))
                .andExpect(jsonPath("$.homebrewAvailable").value(true));

        verify(cli).status();
        verifyNoMoreInteractions(cli);
        verifyNoInteractions(connections);
    }

    @Test
    void installsGitLabCliOnlyThroughAnExplicitPost()
            throws Exception
    {
        when(cli.install()).thenReturn(new GitLabCliStatus(true, true));

        mvc(connections).perform(post("/api/hosting/gitlab/cli/install").header(SESSION_HEADER, SESSION))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ready").value(true));

        verify(cli).install();
        verifyNoMoreInteractions(cli);
        verifyNoInteractions(connections);
    }

    @Test
    void rejectsRequestsAddressedToAnotherHostEvenWithAValidSession()
            throws Exception
    {
        mvc(connections).perform(get("/api/hosting/accounts").header(SESSION_HEADER, SESSION).with(request -> {
            request.setServerName("rebound.example.com");
            return request;
        })).andExpect(status().isForbidden());

        verifyNoInteractions(connections);
    }

    @Test
    void connectsWithNormalizedIdentityWithoutReturningTheToken()
            throws Exception
    {
        var permissions = new HostingPermissions(HostingPermissions.Status.VERIFIED, ImmutableList.of("api"), "API permission granted");
        when(connections.connect(GITLAB, WEB, API, TOKEN)).thenReturn(new HostingConnection(ACCOUNT, INSTANCE, true, Optional.of(permissions), GITLAB_CAPABILITIES));

        String body = mvc(connections).perform(post("/api/hosting/accounts").header(SESSION_HEADER, SESSION)
                        .contentType(MediaType.APPLICATION_JSON).content(CONNECT_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.connected").value(true))
                .andExpect(jsonPath("$.account.id").value(7))
                .andExpect(jsonPath("$.account.instanceId").value(3))
                .andExpect(jsonPath("$.account.remoteUserId").value("500"))
                .andExpect(jsonPath("$.account.login").value("alice"))
                .andExpect(jsonPath("$.instance.provider").value("GITLAB"))
                .andExpect(jsonPath("$.instance.webBaseUrl").value(WEB.toString()))
                .andExpect(jsonPath("$.instance.apiBaseUrl").value(API.toString()))
                .andExpect(jsonPath("$.permissions.status").value("VERIFIED"))
                .andExpect(jsonPath("$.permissions.scopes[0]").value("api"))
                .andExpect(jsonPath("$.token").doesNotExist())
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain(TOKEN, SESSION, "secret", "credential");
        verify(connections).connect(GITLAB, WEB, API, TOKEN);
        verifyNoMoreInteractions(connections);
    }

    @Test
    void connectsThroughCliWithoutExposingCredentials()
            throws Exception
    {
        var permissions = new HostingPermissions(HostingPermissions.Status.UNAVAILABLE, ImmutableList.of(), "Permissions could not be verified. Check again.");
        when(connections.connectCli(GITLAB, WEB, API)).thenReturn(new HostingConnection(ACCOUNT, INSTANCE, true, Optional.of(permissions), GITLAB_CAPABILITIES));

        mvc(connections).perform(post("/api/hosting/cli/login").header(SESSION_HEADER, SESSION)
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"provider":"GITLAB","webBaseUrl":"https://gitlab.company.test/team","apiBaseUrl":"https://gitlab.company.test/team/api/v4"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.account.id").value(7))
                .andExpect(jsonPath("$.connected").value(true))
                .andExpect(jsonPath("$.permissions.status").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.permissions.detail").value(permissions.detail()))
                .andExpect(jsonPath("$.token").doesNotExist());

        verify(connections).connectCli(GITLAB, WEB, API);
    }

    @Test
    void listsRetainedDisconnectedAccountsWithoutCredentials()
            throws Exception
    {
        when(connections.connections()).thenReturn(ImmutableList.of(new HostingConnection(ACCOUNT, INSTANCE, false, Optional.empty(), GITLAB_CAPABILITIES)));

        String body = mvc(connections).perform(get("/api/hosting/accounts").header(SESSION_HEADER, SESSION))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].account.id").value(7))
                .andExpect(jsonPath("$[0].connected").value(false))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain(TOKEN, SESSION, "token");
        verify(connections).connections();
        verifyNoMoreInteractions(connections);
    }

    @ParameterizedTest
    @EnumSource(HostingPermissions.Status.class)
    void checksGrantedPermissionsForTheSelectedAccountWithoutExposingCredentials(HostingPermissions.Status permissionStatus)
            throws Exception
    {
        var scopes = switch (permissionStatus) {
            case VERIFIED -> ImmutableList.of("api");
            case MISSING -> ImmutableList.of("read_user");
            case UNAVAILABLE -> ImmutableList.<String>of();
        };
        var permissions = new HostingPermissions(permissionStatus, scopes, "Permission check result");
        when(connections.checkPermissions(7)).thenReturn(permissions);

        String body = mvc(connections).perform(post("/api/hosting/accounts/7/permissions").header(SESSION_HEADER, SESSION))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(permissionStatus.name()))
                .andExpect(jsonPath("$.scopes").value(is(scopes)))
                .andExpect(jsonPath("$.detail").value(permissions.detail()))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain(TOKEN, SESSION);
        verify(connections).checkPermissions(7);
        verifyNoMoreInteractions(connections);
        verifyNoInteractions(cli);
    }

    @ParameterizedTest
    @CsvSource({"AUTHENTICATION_REQUIRED,401", "FORBIDDEN,403", "MISSING_OR_INACCESSIBLE,404", "RATE_LIMITED,429",
            "REVISION_CONFLICT,409", "UNAVAILABLE,503", "INVALID_RESPONSE,502"})
    void preservesTypedRemoteFailuresAndRetryInformation(HostingFailure.Kind kind, int expectedStatus)
            throws Exception
    {
        Optional<Duration> retryAfter = kind == HostingFailure.Kind.RATE_LIMITED ? Optional.of(Duration.ofSeconds(37)) : Optional.empty();
        when(connections.searchRepositories(7, "", 30)).thenThrow(new HostingFailure(kind, "Remote operation could not complete", retryAfter));

        var result = mvc(connections).perform(get("/api/hosting/accounts/7/repositories").header(SESSION_HEADER, SESSION))
                .andExpect(status().is(expectedStatus))
                .andExpect(jsonPath("$.status").value(expectedStatus))
                .andExpect(jsonPath("$.kind").value(kind.name()))
                .andExpect(jsonPath("$.detail").value("Remote operation could not complete"));
        if (retryAfter.isPresent()) {
            result.andExpect(jsonPath("$.retryAfterSeconds").value(37));
        }
        else {
            result.andExpect(jsonPath("$.retryAfterSeconds").doesNotExist());
        }
        assertThat(result.andReturn().getResponse().getContentAsString()).doesNotContain(TOKEN, SESSION);
        verify(connections).searchRepositories(7, "", 30);
        verifyNoMoreInteractions(connections);
    }

    @ParameterizedTest
    @MethodSource("malformedConnections")
    void rejectsMalformedConnectRequestsBeforeCallingTheService(String body)
            throws Exception
    {
        String response = mvc(connections).perform(post("/api/hosting/accounts").header(SESSION_HEADER, SESSION)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString();

        assertThat(response).doesNotContain(TOKEN, SESSION);
        verifyNoInteractions(connections);
    }

    @Test
    void returnsASafeBadRequestForInvalidConnectionCoordinates()
            throws Exception
    {
        when(connections.connect(GITLAB, WEB, API, TOKEN)).thenThrow(new IllegalArgumentException("Internal validation included " + TOKEN));

        String body = mvc(connections).perform(post("/api/hosting/accounts").header(SESSION_HEADER, SESSION)
                        .contentType(MediaType.APPLICATION_JSON).content(CONNECT_BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Invalid hosting connection or resource coordinates"))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain(TOKEN, "Internal validation");
    }

    @Test
    void searchesProjectsForTheSelectedAccount()
            throws Exception
    {
        HostingRepository repository = new HostingRepository(11, 3, "42", "group/subgroup/project", URI.create(WEB + "/group/subgroup/project"),
                URI.create(WEB + "/group/subgroup/project.git"), Optional.empty(), Optional.of("main"));
        when(connections.searchRepositories(7, "project & tools", 10)).thenReturn(ImmutableList.of(repository));

        mvc(connections).perform(get("/api/hosting/accounts/7/repositories").header(SESSION_HEADER, SESSION)
                        .param("query", "project & tools").param("limit", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(11))
                .andExpect(jsonPath("$[0].fullPath").value("group/subgroup/project"))
                .andExpect(jsonPath("$[0].webUrl").value(WEB + "/group/subgroup/project"));

        verify(connections).searchRepositories(7, "project & tools", 10);
    }

    @Test
    void listsProjectsWithDefaultSearchParameters()
            throws Exception
    {
        when(connections.searchRepositories(7, "", 30)).thenReturn(ImmutableList.of());

        mvc(connections).perform(get("/api/hosting/accounts/7/repositories").header(SESSION_HEADER, SESSION))
                .andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());

        verify(connections).searchRepositories(7, "", 30);
    }

    @Test
    void disconnectsOnlyTheSelectedCredentialAndRetainsItsIdentity()
            throws Exception
    {
        HostingIdentityStore identities = mock(HostingIdentityStore.class);
        HostingCredentialStore credentials = mock(HostingCredentialStore.class);
        HostingConnectionService service = new HostingConnectionService(identities, credentials, integrations(), ImmutableList.of());

        mvc(service).perform(delete("/api/hosting/accounts/7/credential").header(SESSION_HEADER, SESSION))
                .andExpect(status().isOk());

        verify(credentials).delete(7);
        verifyNoMoreInteractions(identities, credentials);
    }

    @Test
    void createsTheWorkspaceWithItsSelectedHostingAccountAndSchedulesClone()
            throws Exception
    {
        Instant now = Instant.parse("2026-08-01T00:00:00Z");
        RepoRef project = RepoRef.of("group/subgroup", "project");
        HostingServer server = new HostingServer(GITLAB, WEB, API);
        Workspace workspace = new Workspace("workspace", "Project", 42, project, Optional.empty(), Optional.empty(), 42, project,
                Workspace.Topology.DIRECT, "main", WEB + "/group/subgroup/project.git", Optional.empty(), Optional.empty(), "/tmp/managed/repository",
                Optional.empty(), Optional.empty(), 0, now, now, server);
        when(workspaces.watch(7, 11, Optional.of("Project"))).thenReturn(workspace);
        when(repositories.summary(workspace)).thenReturn(WorkspaceSummary.of(workspace, GITLAB_CAPABILITIES));

        mvc(connections).perform(post("/api/hosting/accounts/7/workspaces").header(SESSION_HEADER, SESSION).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"repositoryId\":11,\"name\":\"Project\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("workspace"))
                .andExpect(jsonPath("$.selectedOwner").value("group/subgroup"))
                .andExpect(jsonPath("$.hostingServer.provider").value("GITLAB"))
                .andExpect(jsonPath("$.hostingServer.webBaseUrl").value(WEB.toString()))
                .andExpect(jsonPath("$.capabilities.requestChanges").value(false))
                .andExpect(jsonPath("$.capabilities.forkWorkflows").value(true));

        verify(workspaces).watch(7, 11, Optional.of("Project"));
        verify(repositories).requestSync("workspace");
        verifyNoInteractions(connections);
    }

    private static Stream<String> malformedConnections()
    {
        return Stream.of("{", "{}", "null", CONNECT_BODY.replace("GITLAB", "OTHER"), CONNECT_BODY.replace(TOKEN, ""),
                CONNECT_BODY.replace("\"provider\":\"GITLAB\",", ""), CONNECT_BODY.replace("https://gitlab.company.test/team/api/v4", "invalid URI"));
    }

    private MockMvc mvc(HostingConnectionService service)
    {
        AgentProperties properties = new AgentProperties(
                Path.of("/tmp/agent-runtime"), Duration.ofMinutes(30), SESSION, "codex", Path.of("/tmp/agent-codex-home"), "claude",
                Path.of("/tmp/agent-claude-home"));
        ObjectMapper mapper = Jackson2ObjectMapperBuilder.json().modules(new Jdk8Module(), new JavaTimeModule())
                .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build();
        return standaloneSetup(new HostingController(service, workspaces, repositories), new GitLabSetupController(cli))
                .setControllerAdvice(new GlobalExceptionHandler(), new HostingExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
                .addFilters(new AgentRequestFilter(properties, mapper, new AgentServingGate()))
                .build();
    }
}
