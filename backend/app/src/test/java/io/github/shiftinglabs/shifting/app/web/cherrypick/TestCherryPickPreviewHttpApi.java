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
package io.github.shiftinglabs.shifting.app.web.cherrypick;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentProperties;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentServingGate;
import io.github.shiftinglabs.shifting.app.cherrypick.CherryPickPreviewService;
import io.github.shiftinglabs.shifting.app.web.GlobalExceptionHandler;
import io.github.shiftinglabs.shifting.app.web.agent.AgentController;
import io.github.shiftinglabs.shifting.app.web.agent.AgentRequestFilter;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceException;
import io.github.shiftinglabs.shifting.core.cherrypick.CherryPickConflictException;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.app.agent.runtime.AgentServingGates.readyAgentServingGate;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class TestCherryPickPreviewHttpApi
{
    private static final String SESSION = "desktop-session";
    private static final String BODY = """
            {"repository":"/tmp/injected","worktreeParent":"/tmp/injected",
            "sourceBaseRef":"477","sourceTipRef":"478","targetRemote":"injected","targetBranch":"master"}
            """;

    private static final String EXTRA_SOURCE_BODY = """
            {"sourceRemote":"oss","sourceBaseRef":"477","sourceTipRef":"478","targetBranch":"master"}
            """;

    private CherryPickPreviewService previewService;
    private MockMvc mvc;

    @BeforeEach
    void setUp()
    {
        previewService = mock(CherryPickPreviewService.class);
        AgentProperties properties = new AgentProperties(
                Path.of("/tmp/agent-runtime"),
                Duration.ofMinutes(30),
                SESSION,
                "codex",
                Path.of("/tmp/agent-codex-home"),
                "claude",
                Path.of("/tmp/agent-claude-home"));
        AgentServingGate servingGate = readyAgentServingGate();
        mvc = standaloneSetup(new CherryPickPreviewController(previewService))
                .addFilters(new AgentRequestFilter(properties, new ObjectMapper().findAndRegisterModules(), servingGate))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void protectsThePreviewEndpointWithTheDesktopSessionAndRejectsBrowserOrigins()
            throws Exception
    {
        mvc.perform(post("/api/workspaces/workspace-id/cherry-pick/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/workspaces/workspace-id/cherry-pick/preview")
                        .header(AgentController.SESSION_HEADER, SESSION)
                        .header("Origin", "https://example.com")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isForbidden());
        verifyNoInteractions(previewService);
    }

    @Test
    void mapsInvalidInputToBadRequestAndSyncFailureToConflict()
            throws Exception
    {
        doThrow(new IllegalArgumentException("Source range contains no commits"))
                .when(previewService).preview(any(), any(), any(), any(), any());
        mvc.perform(post("/api/workspaces/workspace-id/cherry-pick/preview")
                        .header(AgentController.SESSION_HEADER, SESSION)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Source range contains no commits"));

        doThrow(new CherryPickConflictException("Local target branch fork-master has diverged"))
                .when(previewService).preview(any(), any(), any(), any(), any());
        mvc.perform(post("/api/workspaces/workspace-id/cherry-pick/preview")
                        .header(AgentController.SESSION_HEADER, SESSION)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Local target branch fork-master has diverged"));
    }

    @Test
    void mapsAnInvalidSourceRemoteToUnprocessableEntity()
            throws Exception
    {
        doThrow(WorkspaceException.invalidRemoteSource("Choose a source other than this workspace's origin."))
                .when(previewService).preview(any(), any(), any(), any(), any());
        mvc.perform(post("/api/workspaces/direct-id/cherry-pick/preview")
                        .header(AgentController.SESSION_HEADER, SESSION)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(EXTRA_SOURCE_BODY))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("WORKSPACE_REMOTE_SOURCE_INVALID"))
                .andExpect(jsonPath("$.message").value("Choose a source other than this workspace's origin."));
    }

    @Test
    void passesOnlyTheRequestedSourceAndRangeToThePreview()
            throws Exception
    {
        doThrow(new IllegalArgumentException("stop after capture"))
                .when(previewService).preview(any(), any(), any(), any(), any());

        mvc.perform(post("/api/workspaces/workspace-id/cherry-pick/preview")
                        .header(AgentController.SESSION_HEADER, SESSION)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/workspaces/direct-id/cherry-pick/preview")
                        .header(AgentController.SESSION_HEADER, SESSION)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(EXTRA_SOURCE_BODY))
                .andExpect(status().isBadRequest());

        verify(previewService).preview("workspace-id", Optional.empty(), "477", "478", "master");
        verify(previewService).preview("direct-id", Optional.of("oss"), "477", "478", "master");
    }

    @Test
    void previewsAMergedPullRequestOnlyWhenTheRequestNamesOne()
            throws Exception
    {
        PullRequestRef pullRequest = PullRequestRef.of("owner", "repository", 28411);
        doThrow(new IllegalArgumentException("stop after capture"))
                .when(previewService).previewPullRequest("direct-id", Optional.of("backport-303"), pullRequest, "release/1");

        mvc.perform(post("/api/workspaces/direct-id/cherry-pick/preview-pull-request")
                        .header(AgentController.SESSION_HEADER, SESSION)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceRemote":"backport-303","owner":"owner","repo":"repository","number":28411,"targetBranch":"release/1"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("stop after capture"));
        mvc.perform(post("/api/workspaces/direct-id/cherry-pick/preview-pull-request")
                        .header(AgentController.SESSION_HEADER, SESSION)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceRemote":"backport-303","owner":"owner","repo":"repository","number":0,"targetBranch":"release/1"}
                                """))
                .andExpect(status().isBadRequest());

        verify(previewService).previewPullRequest("direct-id", Optional.of("backport-303"), pullRequest, "release/1");
        verifyNoMoreInteractions(previewService);
    }
}
