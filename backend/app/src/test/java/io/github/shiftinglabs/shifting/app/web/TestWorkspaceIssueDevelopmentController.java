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
package io.github.shiftinglabs.shifting.app.web;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.agent.IssueDevelopmentService;
import io.github.shiftinglabs.shifting.app.agent.RepositorySignIn;
import io.github.shiftinglabs.shifting.app.config.WriteVersion;
import io.github.shiftinglabs.shifting.app.review.ReviewRound;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRefreshService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.app.workspace.OldWorkspaceFolderService;
import io.github.shiftinglabs.shifting.app.workspace.RelatedWorkspaceAvailability;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceCommitsSettingsService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceDeletionService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceIssueService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceMetadataService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRelationships;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssue;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssuePage;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.Optional;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class TestWorkspaceIssueDevelopmentController
{
    private final WorkspaceIssueService issues = mock(WorkspaceIssueService.class);
    private final IssueDevelopmentService development = mock(IssueDevelopmentService.class);
    private final WriteVersion writes = new WriteVersion();
    private final MockMvc mvc = standaloneSetup(new WorkspaceController(
            mock(WorkspaceRepositoryService.class), mock(WorkspaceDeletionService.class), mock(OldWorkspaceFolderService.class), mock(PullRequestService.class),
            mock(PullRequestRefreshService.class), mock(WorkspaceMetadataService.class), issues, mock(ModelSettingsService.class), mock(WorkspaceCommitsSettingsService.class),
            development, mock(WorkspaceRelationships.class), mock(RelatedWorkspaceAvailability.class), writes, mock(ReviewRound.class), mock(RepositorySignIn.class))).build();

    @Test
    void issueProjectionStaysFlatAndRetainsExistingTaskWorkspace()
            throws Exception
    {
        Instant now = Instant.parse("2026-09-16T00:00:00Z");
        RepositoryIssue issue = new RepositoryIssue(70, 7, "Fix selection", "Description", "alice", "", "https://github.com/owner/repo/issues/7",
                ImmutableList.of("bug"), ImmutableList.of("alice"), 0, now, now, Optional.empty());
        when(issues.find("workspace", 7)).thenReturn(Optional.of(issue));
        when(development.metadata("workspace", 70))
                .thenReturn(new IssueDevelopmentService.Metadata("ISSUE:github.com:70", false, Optional.of(new IssueDevelopmentService.TaskLink("task-id", "original-workspace"))));
        mvc.perform(get("/api/workspaces/workspace/issues/7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(70))
                .andExpect(jsonPath("$.title").value("Fix selection"))
                .andExpect(jsonPath("$.epicId").value("ISSUE:github.com:70"))
                .andExpect(jsonPath("$.isEpic").value(false))
                .andExpect(jsonPath("$.developmentTask.taskId").value("task-id"))
                .andExpect(jsonPath("$.developmentTask.workspaceId").value("original-workspace"))
                .andExpect(jsonPath("$.issue").doesNotExist());
    }

    @Test
    void uncachedIssueReturnsJsonNull()
            throws Exception
    {
        when(issues.find("workspace", 7)).thenReturn(Optional.empty());
        mvc.perform(get("/api/workspaces/workspace/issues/7"))
                .andExpect(status().isOk())
                .andExpect(content().string("null"));
    }

    @Test
    void epicUpdatesUseLocalSourceService()
            throws Exception
    {
        when(development.setEpic("workspace", 7, true)).thenReturn(new IssueDevelopmentService.Metadata("ISSUE:github.com:70", true, Optional.empty()));
        mvc.perform(patch("/api/workspaces/workspace/issues/7/epic").contentType(MediaType.APPLICATION_JSON).content("{\"isEpic\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isEpic").value(true));
        verify(development).setEpic("workspace", 7, true);
    }

    @Test
    void attentionUsesEligibleQueryRoute()
            throws Exception
    {
        when(development.attention("workspace")).thenReturn(new RepositoryIssuePage(1, RepoRef.of("owner", "repo"), ImmutableList.of(), 0, 100, 0, false, Optional.empty()));
        mvc.perform(get("/api/workspaces/workspace/issues/attention"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.issues").isEmpty());
        verify(development).attention("workspace");
    }

    @Test
    void attentionLeavesOutIssueBodies()
            throws Exception
    {
        RepositoryIssue issue = new RepositoryIssue(70, 7, "Retry uploads", "A long description", "octocat", "", "https://github.com/owner/repo/issues/7", ImmutableList.of("bug"),
                ImmutableList.of(), 3, Instant.EPOCH, Instant.EPOCH, Optional.empty());
        when(development.attention("workspace")).thenReturn(new RepositoryIssuePage(1, RepoRef.of("owner", "repo"), ImmutableList.of(issue), 0, 100, 1, false, Optional.empty()));
        when(development.metadata("workspace", ImmutableList.of(70L)))
                .thenReturn(ImmutableMap.of(70L, new IssueDevelopmentService.Metadata("ISSUE:github.com:70", false, Optional.empty())));
        mvc.perform(get("/api/workspaces/workspace/issues/attention"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.issues[0].title").value("Retry uploads"))
                .andExpect(jsonPath("$.issues[0].commentCount").value(3))
                .andExpect(jsonPath("$.issues[0].body").value(""));
    }

    @Test
    void attentionStaysNotModifiedUntilAnIssueTableChanges()
            throws Exception
    {
        when(development.attention("workspace")).thenReturn(new RepositoryIssuePage(1, RepoRef.of("owner", "repo"), ImmutableList.of(), 0, 100, 0, false, Optional.empty()));
        String etag = mvc.perform(get("/api/workspaces/workspace/issues/attention")).andExpect(status().isOk()).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        write("agent_turn");
        write("pull_requests");
        mvc.perform(get("/api/workspaces/workspace/issues/attention").header(HttpHeaders.IF_NONE_MATCH, etag)).andExpect(status().isNotModified());
        write("issue_task");
        mvc.perform(get("/api/workspaces/workspace/issues/attention").header(HttpHeaders.IF_NONE_MATCH, etag)).andExpect(status().isOk());
    }

    /** What the statement inspector records for one write. */
    private void write(String table)
    {
        writes.written();
        writes.written(table);
    }
}
