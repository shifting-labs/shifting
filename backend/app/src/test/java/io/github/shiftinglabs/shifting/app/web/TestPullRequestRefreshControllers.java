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
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.app.agent.IssueDevelopmentService;
import io.github.shiftinglabs.shifting.app.agent.RepositorySignIn;
import io.github.shiftinglabs.shifting.app.config.WriteVersion;
import io.github.shiftinglabs.shifting.app.review.ReviewRound;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingReadSession;
import io.github.shiftinglabs.shifting.app.service.pr.AttentionList;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestBrief;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRefreshService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRoute;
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
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceSummary;
import io.github.shiftinglabs.shifting.core.domain.EventRead;
import io.github.shiftinglabs.shifting.core.domain.IssueStanding;
import io.github.shiftinglabs.shifting.core.domain.IssueStatus;
import io.github.shiftinglabs.shifting.core.domain.PrActivitySummary;
import io.github.shiftinglabs.shifting.core.domain.PrCommitLine;
import io.github.shiftinglabs.shifting.core.domain.PrTimelinePayload;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestCheckLog;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetailRefresh;
import io.github.shiftinglabs.shifting.core.domain.Workspace.Topology;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccess;
import io.github.shiftinglabs.shifting.core.hosting.HostingCapabilities;
import io.github.shiftinglabs.shifting.core.hosting.HostingInstance;
import io.github.shiftinglabs.shifting.core.hosting.HostingProvider;
import io.github.shiftinglabs.shifting.core.hosting.HostingRepository;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.StandaloneMockMvcBuilder;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.ignoreStubs;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class TestPullRequestRefreshControllers
{
    private static final Instant NOW = Instant.parse("2026-08-24T00:00:00Z");
    private static final HostingReadSession SESSION = new HostingReadSession(1, "account", new HostingAccess(
            new HostingInstance(1, HostingProvider.GITHUB, URI.create("https://github.com"), URI.create("https://api.github.com")), "token"));

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void metadataKeepsOmittedFieldsSeparateFromEmptySelections(boolean assignees)
            throws Exception
    {
        PullRequestService pullRequests = pullRequests();
        var mvc = routed(new PullRequestController(pullRequests, mock(PullRequestRefreshService.class))).build();

        mvc.perform(patch("/prs/metadata").queryParam("repo", "owner/repo").queryParam("number", "7")
                        .contentType(MediaType.APPLICATION_JSON).content(assignees ? "{\"assignees\":[]}" : "{\"labels\":[]}"))
                .andExpect(status().isNoContent());

        verify(pullRequests).updateMetadata(read("owner/repo", 7),
                assignees ? Optional.of(ImmutableList.of()) : Optional.empty(),
                assignees ? Optional.empty() : Optional.of(ImmutableList.of()));
    }

    @Test
    void openingRequestsFreshDiscussionWithoutForcingTheEntireSnapshot()
            throws Exception
    {
        PullRequestService pullRequests = pullRequests();
        PullRequestRefreshService refresh = mock(PullRequestRefreshService.class);
        when(refresh.refreshOpenedDetail(read("owner/repo", 7))).thenReturn(PullRequestDetailRefresh.full(detail()));

        routed(new PullRequestController(pullRequests, refresh)).build()
                .perform(post("/prs/detail/refresh").queryParam("repo", "owner/repo").queryParam("number", "7").queryParam("opened", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.full").value(true));

        verify(refresh).refreshOpenedDetail(read("owner/repo", 7));
        verifyNoMoreInteractions(refresh);
        verify(pullRequests).prepareRead(PullRequestRoute.of(null, null), "owner/repo", 7);
        verifyNoMoreInteractions(pullRequests);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aLinkPreviewReadsTheDetailWithoutMarkingItViewed(boolean preview)
            throws Exception
    {
        PullRequestService pullRequests = pullRequests();
        when(pullRequests.getPullRequestDetail(read("owner/repo", 7))).thenReturn(detail());
        when(pullRequests.openPullRequestDetail(read("owner/repo", 7))).thenReturn(detail());

        routed(new PullRequestController(pullRequests, mock(PullRequestRefreshService.class))).build()
                .perform(get("/prs/detail").queryParam("repo", "owner/repo").queryParam("number", "7").queryParam("preview", String.valueOf(preview)))
                .andExpect(status().isOk());

        verify(pullRequests).prepareRead(PullRequestRoute.of(null, null), "owner/repo", 7);
        if (preview) {
            verify(pullRequests).getPullRequestDetail(read("owner/repo", 7));
        }
        else {
            verify(pullRequests).openPullRequestDetail(read("owner/repo", 7));
        }
        verifyNoMoreInteractions(pullRequests);
    }

    @Test
    void attentionKeepsTheFlatPullRequestShapeAndIncludesCachedActivity()
            throws Exception
    {
        PullRequestService pullRequests = pullRequests();
        PullRequestRefreshService refresh = mock(PullRequestRefreshService.class);
        String avatar = "https://avatars.githubusercontent.com/u/123?v=4";
        List<PullRequest> candidates = ImmutableList.of(attentionPullRequest(12), attentionPullRequest(13));
        when(pullRequests.listAttentionCandidates()).thenReturn(candidates);
        when(pullRequests.findCachedAuthorAvatarUrls(ImmutableSet.of(12L, 13L))).thenReturn(ImmutableMap.of(12L, avatar));
        when(pullRequests.findCachedHeadShas(ImmutableSet.of(12L, 13L))).thenReturn(ImmutableMap.of(12L, "displayed-head"));
        when(pullRequests.findCachedLatestActivities(candidates)).thenReturn(ImmutableMap.of(12L, new PrActivitySummary(
                "reviewed", Optional.of("reviewer"), NOW, Optional.of("APPROVED"), Optional.empty(), Optional.empty(),
                Optional.of("Looks good, one nit."), Optional.of("src/Main.java"), OptionalInt.of(14))));
        when(pullRequests.findCachedAttentionActivities(candidates)).thenReturn(ImmutableMap.of(12L, NOW));
        when(pullRequests.findCachedCommitsSinceReview(candidates)).thenReturn(ImmutableMap.of(12L, ImmutableList.of(
                new PrCommitLine("4f1a2c9", "Map CommitFailedException", Optional.of("alice"), NOW))));
        when(pullRequests.findCachedFailingChecks(candidates)).thenReturn(ImmutableMap.of(13L, ImmutableList.of("ci / test")));
        when(pullRequests.findMentioned(candidates)).thenReturn(ImmutableSet.of(13L));
        when(pullRequests.findCommented(candidates)).thenReturn(ImmutableSet.of(12L));
        when(pullRequests.findFixedIssues(candidates)).thenReturn(ImmutableMap.of(12L, 5));
        Instant read = Instant.parse("2026-11-19T09:00:00Z");
        when(pullRequests.findReads(ImmutableList.of(candidates.get(1)))).thenReturn(ImmutableMap.of(13L, new EventRead("pr:owner/repo#13", read, read, false,
                "riley thanked you for the review.", "Only thanks; nothing is asked of you.", ImmutableList.of(), 1, Optional.empty())));

        routed(new PullRequestController(pullRequests, refresh)).build()
                .perform(get("/prs/attention"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(12))
                .andExpect(jsonPath("$[0].repo").value("owner/repository"))
                .andExpect(jsonPath("$[0].author").value("alice"))
                .andExpect(jsonPath("$[0].authorAvatarUrl").value(avatar))
                .andExpect(jsonPath("$[0].headSha").value("displayed-head"))
                .andExpect(jsonPath("$[0].latestActivity.event").value("reviewed"))
                .andExpect(jsonPath("$[0].latestActivity.actor").value("reviewer"))
                .andExpect(jsonPath("$[0].latestActivity.state").value("APPROVED"))
                .andExpect(jsonPath("$[0].latestActivity.body").doesNotExist())
                .andExpect(jsonPath("$[0].latestActivity.excerpt").value("Looks good, one nit."))
                .andExpect(jsonPath("$[0].latestActivity.path").value("src/Main.java"))
                .andExpect(jsonPath("$[0].latestActivity.line").value(14))
                .andExpect(jsonPath("$[0].attentionActivityAt").value(notNullValue()))
                .andExpect(jsonPath("$[0].commitsSinceReview[0].sha").value("4f1a2c9"))
                .andExpect(jsonPath("$[0].commitsSinceReview[0].message").value("Map CommitFailedException"))
                .andExpect(jsonPath("$[0].failingChecks").isEmpty())
                .andExpect(jsonPath("$[0].mentioned").value(false))
                .andExpect(jsonPath("$[0].commented").value(true))
                .andExpect(jsonPath("$[1].commented").value(false))
                .andExpect(jsonPath("$[0].pullRequest").doesNotExist())
                .andExpect(jsonPath("$[1].id").value(13))
                .andExpect(jsonPath("$[1].authorAvatarUrl").value(nullValue()))
                .andExpect(jsonPath("$[1].headSha").value(nullValue()))
                .andExpect(jsonPath("$[1].latestActivity").value(nullValue()))
                .andExpect(jsonPath("$[1].attentionActivityAt").value(nullValue()))
                .andExpect(jsonPath("$[1].commitsSinceReview").isEmpty())
                .andExpect(jsonPath("$[1].failingChecks[0]").value("ci / test"))
                .andExpect(jsonPath("$[1].mentioned").value(true))
                .andExpect(jsonPath("$[1].mentionRead.needsYou").value(false))
                .andExpect(jsonPath("$[0].mentionRead").value(nullValue()))
                .andExpect(jsonPath("$[0].fixesIssue").value(5))
                .andExpect(jsonPath("$[1].fixesIssue").value(nullValue()));

        verify(pullRequests).listAttentionCandidates();
        verify(pullRequests).findCachedAuthorAvatarUrls(ImmutableSet.of(12L, 13L));
        verify(pullRequests).findCachedHeadShas(ImmutableSet.of(12L, 13L));
        verify(pullRequests).findCachedLatestActivities(candidates);
        verify(pullRequests).findCachedAttentionActivities(candidates);
        verify(pullRequests).findCachedCommitsSinceReview(candidates);
        verify(pullRequests).findCachedFailingChecks(candidates);
        verify(pullRequests).findMentioned(candidates);
        verify(pullRequests).findCommented(candidates);
        verify(pullRequests).findFixedIssues(candidates);
        verify(pullRequests).findReads(ImmutableList.of(candidates.get(1)));
        verify(pullRequests).attentionList();
        verify(pullRequests).attentionRoutes(candidates);
        verifyNoMoreInteractions(ignoreStubs(pullRequests));
        verifyNoInteractions(refresh);
    }

    @Test
    void answersAnUnchangedAttentionListWithoutItsRows()
            throws Exception
    {
        PullRequestService pullRequests = pullRequests();
        PullRequestRefreshService refresh = mock(PullRequestRefreshService.class);
        AttentionList unchanged = new AttentionList("boot-7-42", ImmutableList.of());
        doReturn(unchanged, unchanged, new AttentionList("boot-8-42", ImmutableList.of())).when(pullRequests).attentionList();
        var mvc = routed(new PullRequestController(pullRequests, refresh)).build();

        mvc.perform(get("/prs/attention"))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"boot-7-42\""))
                .andExpect(content().json("[]"));
        mvc.perform(get("/prs/attention").header("If-None-Match", "\"boot-7-42\""))
                .andExpect(status().isNotModified())
                .andExpect(content().string(""));
        mvc.perform(get("/prs/attention").header("If-None-Match", "\"boot-7-42\""))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"boot-8-42\""));
    }

    @Test
    void readsAStoredRequestThroughTheAccountItNames()
            throws Exception
    {
        PullRequestService pullRequests = pullRequests();
        var mvc = routed(new PullRequestController(pullRequests, mock(PullRequestRefreshService.class))).build();

        mvc.perform(get("/prs/stored").param("repo", "group/project").param("number", "4").param("accountId", "11"))
                .andExpect(status().isOk());

        verify(pullRequests).prepareRead(PullRequestRoute.account(11), "group/project", 4);
    }

    @Test
    void namesTheRouteEachSharedAttentionRowOpensThrough()
            throws Exception
    {
        PullRequestService pullRequests = pullRequests();
        List<PullRequest> candidates = ImmutableList.of(attentionPullRequest(1), attentionPullRequest(2), attentionPullRequest(3));
        when(pullRequests.listAttentionCandidates()).thenReturn(candidates);
        when(pullRequests.attentionRoutes(candidates)).thenReturn(ImmutableMap.of(1L, PullRequestRoute.of(null, null), 2L, PullRequestRoute.of("gitlab-workspace", null),
                3L, PullRequestRoute.account(11)));
        var mvc = routed(new PullRequestController(pullRequests, mock(PullRequestRefreshService.class))).build();

        mvc.perform(get("/prs/attention"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].id").value(1))
                .andExpect(jsonPath("$[0].workspaceId").doesNotExist())
                .andExpect(jsonPath("$[0].accountId").doesNotExist())
                .andExpect(jsonPath("$[1].id").value(2))
                .andExpect(jsonPath("$[1].workspaceId").value("gitlab-workspace"))
                .andExpect(jsonPath("$[2].id").value(3))
                .andExpect(jsonPath("$[2].accountId").value(11));
    }

    private static PullRequest attentionPullRequest(long id)
    {
        return new PullRequest(
                id, "owner/repository", (int) id, "Review this", "alice", "https://github.com/owner/repository/pull/" + id,
                NOW, NOW, PullRequest.Origin.REVIEW_REQUESTED, ImmutableList.of(), ImmutableMap.of(), false,
                null, null, null, ImmutableList.of("viewer"), null, 0, 0, 0, "open", null, null,
                null, null, null, "feature", null, null, null, null);
    }

    @Test
    void looksUpStoredPullRequestsWithoutOpeningOrRefreshingThem()
            throws Exception
    {
        PullRequestService pullRequests = pullRequests();
        PullRequestRefreshService refresh = mock(PullRequestRefreshService.class);
        when(pullRequests.findStored(read("owner/repository", 12))).thenReturn(Optional.of(attentionPullRequest(12)));
        when(pullRequests.findStored(read("owner/repository", 13))).thenReturn(Optional.empty());
        var mvc = routed(new PullRequestController(pullRequests, refresh)).build();

        mvc.perform(get("/prs/stored").queryParam("repo", "owner/repository").queryParam("number", "12"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(12))
                .andExpect(jsonPath("$.repo").value("owner/repository"));
        mvc.perform(get("/prs/stored").queryParam("repo", "owner/repository").queryParam("number", "13"))
                .andExpect(status().isOk())
                .andExpect(content().string("null"));

        verify(pullRequests).findStored(read("owner/repository", 12));
        verify(pullRequests).findStored(read("owner/repository", 13));
        verifyNoMoreInteractions(ignoreStubs(pullRequests));
        verifyNoInteractions(refresh);
    }

    @Test
    void readsStoredActivityWithoutOpeningOrRefreshingThePullRequest()
            throws Exception
    {
        PullRequestService pullRequests = pullRequests();
        PullRequestRefreshService refresh = mock(PullRequestRefreshService.class);
        when(pullRequests.findStoredActivity(read("owner/repository", 12))).thenReturn(ImmutableList.of(new PullRequestDetail.ActivityItem(
                "sam", "review_thread", Instant.parse("2026-08-20T10:00:00Z"), null, 40L,
                PrTimelinePayload.builder().path("Cache.java").diffHunk("@@ -86 +86,5 @@").originalStartLine(86).originalLine(90).side("RIGHT").startSide("LEFT").build())));
        var mvc = routed(new PullRequestController(pullRequests, refresh)).build();

        mvc.perform(get("/prs/stored/activity").queryParam("repo", "owner/repository").queryParam("number", "12"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].remoteId").value(40))
                .andExpect(jsonPath("$[0].payload.diffHunk").value("@@ -86 +86,5 @@"))
                .andExpect(jsonPath("$[0].payload.startSide").value("LEFT"));

        verify(pullRequests).findStoredActivity(read("owner/repository", 12));
        verifyNoMoreInteractions(ignoreStubs(pullRequests));
        verifyNoInteractions(refresh);
    }

    @Test
    void readsStoredDescriptionsWithoutOpeningOrRefreshingThePullRequest()
            throws Exception
    {
        PullRequestService pullRequests = pullRequests();
        PullRequestRefreshService refresh = mock(PullRequestRefreshService.class);
        when(pullRequests.findStoredBrief(read("owner/repository", 12))).thenReturn(Optional.of(new PullRequestBrief("Fixes the flaky test", Optional.of(3), Optional.of(2))));
        when(pullRequests.findStoredBrief(read("owner/repository", 13))).thenReturn(Optional.empty());
        var mvc = routed(new PullRequestController(pullRequests, refresh)).build();

        mvc.perform(get("/prs/stored/description").queryParam("repo", "owner/repository").queryParam("number", "12"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.body").value("Fixes the flaky test"))
                .andExpect(jsonPath("$.changedFiles").value(3))
                .andExpect(jsonPath("$.commits").value(2));
        mvc.perform(get("/prs/stored/description").queryParam("repo", "owner/repository").queryParam("number", "13"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"body\":null,\"changedFiles\":null,\"commits\":null}", true));

        verify(pullRequests).findStoredBrief(read("owner/repository", 12));
        verify(pullRequests).findStoredBrief(read("owner/repository", 13));
        verifyNoMoreInteractions(ignoreStubs(pullRequests));
        verifyNoInteractions(refresh);
    }

    @Test
    void readsTheStoredIntentWithoutRoutingOrRefreshingThePullRequest()
            throws Exception
    {
        PullRequestService pullRequests = pullRequests();
        PullRequestRefreshService refresh = mock(PullRequestRefreshService.class);
        Instant read = Instant.parse("2026-11-19T09:00:00Z");
        EventRead withIntent = new EventRead("pr:owner/repository#12", read, read, false, "alice pushed a fix.", "Only informs you.", ImmutableList.of(), 1,
                Optional.of("Retries storage writes so a brief outage no longer fails the upload."));
        when(pullRequests.findRead("owner/repository", 12)).thenReturn(Optional.of(withIntent));
        // A read made before intents has none.
        when(pullRequests.findRead("owner/repository", 13)).thenReturn(Optional.of(new EventRead("pr:owner/repository#13", read, read, false,
                "alice pushed a fix.", "Only informs you.", ImmutableList.of(), 1, Optional.empty())));
        when(pullRequests.findRead("owner/repository", 14)).thenReturn(Optional.empty());
        var mvc = routed(new PullRequestController(pullRequests, refresh)).build();

        mvc.perform(get("/prs/stored/intent").queryParam("repo", "owner/repository").queryParam("number", "12"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.intent").value("Retries storage writes so a brief outage no longer fails the upload."))
                .andExpect(jsonPath("$.at").value(notNullValue()));
        for (String number : ImmutableList.of("13", "14")) {
            mvc.perform(get("/prs/stored/intent").queryParam("repo", "owner/repository").queryParam("number", number))
                    .andExpect(status().isOk())
                    .andExpect(content().string("null"));
        }

        verify(pullRequests).findRead("owner/repository", 12);
        verify(pullRequests).findRead("owner/repository", 13);
        verify(pullRequests).findRead("owner/repository", 14);
        verify(pullRequests, never()).prepareRead(any(PullRequestRoute.class), anyString(), anyInt());
        verifyNoMoreInteractions(ignoreStubs(pullRequests));
        verifyNoInteractions(refresh);
    }

    @Test
    void readsCheckLogWithoutRefreshingOrWritingThePullRequest()
            throws Exception
    {
        PullRequestService pullRequests = pullRequests();
        PullRequestRefreshService refresh = mock(PullRequestRefreshService.class);
        when(pullRequests.readCheckLog(read("owner/repo", 7), 301)).thenReturn(new PullRequestCheckLog("test failed\n", Optional.empty()));

        routed(new PullRequestController(pullRequests, refresh)).build()
                .perform(get("/prs/checks/log").queryParam("repo", "owner/repo").queryParam("number", "7").queryParam("jobId", "301"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.text").value("test failed\n"))
                .andExpect(jsonPath("$.unavailableReason").value(nullValue()));
        verify(pullRequests).readCheckLog(read("owner/repo", 7), 301);
        verifyNoMoreInteractions(ignoreStubs(pullRequests));
        verifyNoInteractions(refresh);
    }

    @Test
    void returnsCheckAnnotationsAlongsideTheLogDownloadFailure()
            throws Exception
    {
        PullRequestService pullRequests = pullRequests();
        PullRequestRefreshService refresh = mock(PullRequestRefreshService.class);
        String annotations = "GitHub annotation: The self-hosted runner lost communication with the server.\n";
        when(pullRequests.readCheckLog(read("owner/repo", 7), 301)).thenReturn(new PullRequestCheckLog(annotations, Optional.of("GitHub Actions log is missing or expired")));

        routed(new PullRequestController(pullRequests, refresh)).build()
                .perform(get("/prs/checks/log").queryParam("repo", "owner/repo").queryParam("number", "7").queryParam("jobId", "301"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.text").value(annotations))
                .andExpect(jsonPath("$.unavailableReason").value("GitHub Actions log is missing or expired"));
        verify(pullRequests).readCheckLog(read("owner/repo", 7), 301);
        verifyNoMoreInteractions(ignoreStubs(pullRequests));
        verifyNoInteractions(refresh);
    }

    @Test
    void marksDraftReadyForReviewOnlyThroughTheWriteEndpoint()
            throws Exception
    {
        PullRequestService pullRequests = pullRequests();
        PullRequestController controller = new PullRequestController(pullRequests, mock(PullRequestRefreshService.class));
        var mvc = routed(controller).build();

        mvc.perform(get("/prs/ready-for-review").queryParam("repo", "owner/repo").queryParam("number", "7"))
                .andExpect(status().isMethodNotAllowed());
        verifyNoInteractions(pullRequests);
        mvc.perform(post("/prs/ready-for-review").queryParam("repo", "owner/repo").queryParam("number", "7"))
                .andExpect(status().isNoContent());

        verify(pullRequests).markReadyForReview(read("owner/repo", 7));
    }

    @Test
    void convertsToDraftOnlyThroughTheWriteEndpoint()
            throws Exception
    {
        PullRequestService pullRequests = pullRequests();
        var mvc = routed(new PullRequestController(pullRequests, mock(PullRequestRefreshService.class))).build();

        mvc.perform(get("/prs/draft").queryParam("repo", "owner/repo").queryParam("number", "7"))
                .andExpect(status().isMethodNotAllowed());
        verifyNoInteractions(pullRequests);
        mvc.perform(post("/prs/draft").queryParam("repo", "owner/repo").queryParam("number", "7"))
                .andExpect(status().isNoContent());

        verify(pullRequests).markDraft(read("owner/repo", 7));
    }

    @Test
    void reopensAClosedPullRequest()
            throws Exception
    {
        PullRequestService pullRequests = pullRequests();

        routed(new PullRequestController(pullRequests, mock(PullRequestRefreshService.class))).build()
                .perform(post("/prs/reopen").queryParam("repo", "owner/repo").queryParam("number", "7")).andExpect(status().isNoContent());

        verify(pullRequests).reopenPullRequest(read("owner/repo", 7));
    }

    @Test
    void dashboardRefreshCompletesBeforeTheRequestReturns()
    {
        PullRequestService pullRequests = pullRequests();
        PullRequestRefreshService refresh = mock(PullRequestRefreshService.class);
        PullRequestController controller = new PullRequestController(pullRequests, refresh);

        controller.triggerSync(false);

        verify(refresh).refreshDashboard();
    }

    @Test
    void dashboardListRefreshUsesTheExistingNarrowSync()
    {
        PullRequestService pullRequests = pullRequests();
        PullRequestRefreshService refresh = mock(PullRequestRefreshService.class);
        PullRequestController controller = new PullRequestController(pullRequests, refresh);

        controller.triggerSync(true);

        verify(refresh).refreshDashboardRows();
    }

    @Test
    void dashboardListRefreshReportsAnInFlightRefresh()
            throws Exception
    {
        PullRequestService pullRequests = pullRequests();
        PullRequestRefreshService refresh = mock(PullRequestRefreshService.class);
        PullRequestController controller = new PullRequestController(pullRequests, refresh);
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT, "refresh already in progress"))
                .when(refresh).refreshDashboardRows();

        routed(controller).build()
                .perform(post("/api/settings/sync/trigger").queryParam("listOnly", "true"))
                .andExpect(status().isConflict());
    }

    @Test
    void forwardsPullRequestReactionToggleRequestWithoutKnownViewerState()
            throws Exception
    {
        PullRequestService pullRequests = pullRequests();
        PullRequestController controller = new PullRequestController(pullRequests, mock(PullRequestRefreshService.class));
        when(pullRequests.toggleReaction(read("owner/repo", 7), "issue_comment", Optional.of(41L), "heart", Optional.empty())).thenReturn(true);

        routed(controller).build().perform(post("/prs/reactions")
                        .queryParam("repo", "owner/repo")
                        .queryParam("number", "7")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"target":"issue_comment","commentId":41,"content":"heart"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.viewerHasReacted").value(true));

        verify(pullRequests).toggleReaction(read("owner/repo", 7), "issue_comment", Optional.of(41L), "heart", Optional.empty());
    }

    @Test
    void forwardsDesiredPullRequestReactionState()
            throws Exception
    {
        PullRequestService pullRequests = pullRequests();
        PullRequestController controller = new PullRequestController(pullRequests, mock(PullRequestRefreshService.class));

        routed(controller).build().perform(post("/prs/reactions")
                        .queryParam("repo", "owner/repo")
                        .queryParam("number", "7")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"target":"pull_request","content":"heart","viewerHasReacted":false}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.viewerHasReacted").value(false));

        verify(pullRequests).toggleReaction(read("owner/repo", 7), "pull_request", Optional.empty(), "heart", Optional.of(false));
    }

    @Test
    void forwardsPullRequestDescriptionUpdate()
            throws Exception
    {
        PullRequestService pullRequests = pullRequests();
        PullRequestController controller = new PullRequestController(pullRequests, mock(PullRequestRefreshService.class));

        routed(controller).build().perform(patch("/prs/description")
                        .queryParam("repo", "owner/repo")
                        .queryParam("number", "7")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"body":"Updated description"}
                                """))
                .andExpect(status().isNoContent());

        verify(pullRequests).updateDescription(read("owner/repo", 7), "Updated description");
    }

    @Test
    void forwardsTitleEdits()
            throws Exception
    {
        PullRequestService pullRequests = pullRequests();
        PullRequestController controller = new PullRequestController(pullRequests, mock(PullRequestRefreshService.class));

        routed(controller).build().perform(patch("/prs/title")
                        .queryParam("repo", "owner/repo")
                        .queryParam("number", "7")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Updated title"}
                                """))
                .andExpect(status().isNoContent());

        verify(pullRequests).updateTitle(read("owner/repo", 7), "Updated title");
    }

    @Test
    void forwardsCommentEditsAndRejectsAMissingCommentIdBeforeTheService()
            throws Exception
    {
        PullRequestService pullRequests = pullRequests();
        PullRequestController controller = new PullRequestController(pullRequests, mock(PullRequestRefreshService.class));
        when(pullRequests.editComment(read("owner/repo", 7), "review_comment", 41L, "Edited")).thenReturn(detail());
        var mvc = routed(controller).setControllerAdvice(new GlobalExceptionHandler()).build();

        mvc.perform(patch("/prs/comments")
                        .queryParam("repo", "owner/repo")
                        .queryParam("number", "7")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"target":"review_comment","commentId":41,"body":"Edited"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.number").value(7));
        mvc.perform(patch("/prs/comments")
                        .queryParam("repo", "owner/repo")
                        .queryParam("number", "7")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"target":"review_comment","body":"Edited"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("commentId is required"));

        verify(pullRequests).editComment(read("owner/repo", 7), "review_comment", 41L, "Edited");
        verifyNoMoreInteractions(ignoreStubs(pullRequests));
    }

    @Test
    void returnsTheDetailProducedByCommentWrites()
    {
        PullRequestService pullRequests = pullRequests();
        PullRequestController controller = new PullRequestController(pullRequests, mock(PullRequestRefreshService.class));
        PullRequestDetail detail = detail();
        when(pullRequests.commentOnPullRequest(read("owner/repo", 7), "hello")).thenReturn(detail);

        assertThat(controller.comment("owner/repo", 7, new PullRequestController.CommentRequest("hello"), PullRequestRoute.of(null, null))).isSameAs(detail);
    }

    @Test
    void forwardsIssueCloseAndStatusRequests()
            throws Exception
    {
        WorkspaceIssueService issues = mock(WorkspaceIssueService.class);
        WorkspaceController controller = new WorkspaceController(
                mock(WorkspaceRepositoryService.class),
                mock(WorkspaceDeletionService.class), mock(OldWorkspaceFolderService.class),
                pullRequests(),
                mock(PullRequestRefreshService.class),
                mock(WorkspaceMetadataService.class),
                issues,
                mock(ModelSettingsService.class),
                mock(WorkspaceCommitsSettingsService.class), mock(IssueDevelopmentService.class),
                mock(WorkspaceRelationships.class), mock(RelatedWorkspaceAvailability.class), new WriteVersion(), mock(ReviewRound.class), mock(RepositorySignIn.class));

        IssueStatus duplicate = IssueStatus.DUPLICATE;
        when(issues.updateStatus("workspace-id", 9, "Duplicate", Optional.of(4))).thenReturn(new IssueStanding(
                duplicate, ImmutableList.of(duplicate), Optional.empty(), Optional.empty(), ImmutableList.of(), ImmutableList.of()));
        var mvc = standaloneSetup(controller).build();

        mvc.perform(post("/api/workspaces/workspace-id/issues/9/close")).andExpect(status().isNoContent());
        mvc.perform(put("/api/workspaces/workspace-id/issues/9/status").contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"Duplicate\",\"duplicateOf\":4}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status.name").value("Duplicate"));

        verify(issues).close("workspace-id", 9);
    }

    @Test
    void unwatchAndDeleteUseSeparateEndpoints()
            throws Exception
    {
        WorkspaceRepositoryService workspaces = mock(WorkspaceRepositoryService.class);
        WorkspaceDeletionService deletion = mock(WorkspaceDeletionService.class);
        WorkspaceController controller = new WorkspaceController(
                workspaces, deletion, mock(OldWorkspaceFolderService.class), pullRequests(), mock(PullRequestRefreshService.class),
                mock(WorkspaceMetadataService.class), mock(WorkspaceIssueService.class),
                mock(ModelSettingsService.class), mock(WorkspaceCommitsSettingsService.class), mock(IssueDevelopmentService.class),
                mock(WorkspaceRelationships.class), mock(RelatedWorkspaceAvailability.class), new WriteVersion(), mock(ReviewRound.class), mock(RepositorySignIn.class));
        var mvc = standaloneSetup(controller).build();

        mvc.perform(delete("/api/workspaces/workspace-id"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("removed"));
        verify(workspaces).unwatch("workspace-id");
        verifyNoInteractions(deletion);

        mvc.perform(delete("/api/workspaces/workspace-id/data").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"confirmed":true,"repositoryName":"owner/repo"}
                                """))
                .andExpect(status().isOk());
        verify(deletion).delete("workspace-id", true, "owner/repo");
    }

    @Test
    void retiredEndpointReturnsRetainedIdentitiesSeparatelyFromWatchedWorkspaces()
            throws Exception
    {
        WorkspaceRepositoryService workspaces = mock(WorkspaceRepositoryService.class);
        when(workspaces.listRetiredWorkspaces()).thenReturn(ImmutableList.of(workspaceSummary("retired-id", 100)));
        when(workspaces.listWorkspaces()).thenReturn(ImmutableList.of(workspaceSummary("watched-id", 200)));
        WorkspaceDeletionService deletion = mock(WorkspaceDeletionService.class);
        PullRequestRefreshService refresh = mock(PullRequestRefreshService.class);
        WorkspaceController controller = new WorkspaceController(
                workspaces, deletion, mock(OldWorkspaceFolderService.class), pullRequests(), refresh,
                mock(WorkspaceMetadataService.class), mock(WorkspaceIssueService.class),
                mock(ModelSettingsService.class), mock(WorkspaceCommitsSettingsService.class), mock(IssueDevelopmentService.class),
                mock(WorkspaceRelationships.class), mock(RelatedWorkspaceAvailability.class), new WriteVersion(), mock(ReviewRound.class), mock(RepositorySignIn.class));
        var mvc = standaloneSetup(controller).build();

        mvc.perform(get("/api/workspaces/retired"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value("retired-id"))
                .andExpect(jsonPath("$[0].selectedRepositoryId").value(100))
                .andExpect(jsonPath("$[0].localRepositoryPath").value("/tmp/shifting-workspaces/retired-id/repository"));
        mvc.perform(get("/api/workspaces"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value("watched-id"));

        verify(workspaces).listRetiredWorkspaces();
        verify(workspaces).listWorkspaces();
        verifyNoMoreInteractions(workspaces);
        verifyNoInteractions(deletion, refresh);
    }

    @Test
    void workspaceRefreshCompletesBeforeTheRequestReturns()
    {
        WorkspaceRepositoryService workspaces = mock(WorkspaceRepositoryService.class);
        PullRequestService pullRequests = pullRequests();
        PullRequestRefreshService refresh = mock(PullRequestRefreshService.class);
        WorkspaceController controller = new WorkspaceController(
                workspaces,
                mock(WorkspaceDeletionService.class), mock(OldWorkspaceFolderService.class),
                pullRequests,
                refresh,
                mock(WorkspaceMetadataService.class),
                mock(WorkspaceIssueService.class),
                mock(ModelSettingsService.class),
                mock(WorkspaceCommitsSettingsService.class), mock(IssueDevelopmentService.class),
                mock(WorkspaceRelationships.class), mock(RelatedWorkspaceAvailability.class), new WriteVersion(), mock(ReviewRound.class), mock(RepositorySignIn.class));

        controller.syncPullRequests("workspace-id");

        verify(refresh).refreshWorkspace("workspace-id");
        verifyNoInteractions(workspaces);
    }

    @Test
    void readsTheRouteFromOptionalWorkspaceAndAccountParameters()
            throws Exception
    {
        PullRequestService pullRequests = pullRequests();
        var mvc = routed(new PullRequestController(pullRequests, mock(PullRequestRefreshService.class))).setControllerAdvice(new GlobalExceptionHandler()).build();

        mvc.perform(get("/prs/stored").param("repo", "owner/repo").param("number", "4").param("workspaceId", " ").param("accountId", ""))
                .andExpect(status().isOk());
        mvc.perform(get("/prs/stored").param("repo", "owner/repo").param("number", "5").param("workspaceId", "workspace"))
                .andExpect(status().isOk());
        mvc.perform(get("/prs/stored").param("repo", "owner/repo").param("number", "6").param("accountId", "eleven"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(startsWith("Method parameter 'accountId': Failed to convert")));
        mvc.perform(get("/prs/stored").param("repo", "owner/repo").param("number", "7").param("workspaceId", "workspace").param("accountId", "11"))
                .andExpect(status().isBadRequest());

        verify(pullRequests).prepareRead(PullRequestRoute.of(null, null), "owner/repo", 4);
        verify(pullRequests).prepareRead(PullRequestRoute.of("workspace", null), "owner/repo", 5);
        verify(pullRequests, never()).prepareRead(any(PullRequestRoute.class), eq("owner/repo"), eq(6));
        verify(pullRequests, never()).prepareRead(any(PullRequestRoute.class), eq("owner/repo"), eq(7));
    }

    private static StandaloneMockMvcBuilder routed(PullRequestController controller)
    {
        return standaloneSetup(controller).setCustomArgumentResolvers(new PullRequestRouteResolver());
    }

    private static PullRequestService pullRequests()
    {
        PullRequestService service = mock(PullRequestService.class);
        when(service.prepareRead(any(PullRequestRoute.class), anyString(), anyInt())).thenAnswer(call -> read(call.getArgument(1), call.getArgument(2)));
        // The rows are built from the cached reads stubbed in each test.
        when(service.attention(any())).thenCallRealMethod();
        when(service.attentionList()).thenAnswer(_ -> new AttentionList("boot-7-42", service.attention(Optional.empty())));
        return service;
    }

    private static PullRequestRead read(String repo, int number)
    {
        URI url = URI.create("https://github.com/" + repo);
        return new PullRequestRead(SESSION,
                new HostingRepository(1, 1, "repository", repo, url, url, Optional.empty(), Optional.of("main")), number, "viewer");
    }

    private static WorkspaceSummary workspaceSummary(String id, long repositoryId)
    {
        return new WorkspaceSummary(id, "owner/repo", repositoryId, "owner", "repo", null, null, null,
                repositoryId, "owner", "repo", Topology.DIRECT, "main", null,
                "/tmp/shifting-workspaces/" + id + "/repository", NOW, NOW, 0, HostingServer.GITHUB_COM, HostingCapabilities.ALL);
    }

    private static PullRequestDetail detail()
    {
        return new PullRequestDetail(
                12L,
                "owner/repo",
                7,
                "Title",
                "https://github.test/owner/repo/pull/7",
                "open",
                false,
                true,
                "clean",
                "me",
                "https://avatars.test/me",
                NOW,
                NOW,
                null,
                "main",
                "feature",
                "head",
                "body",
                ImmutableList.of(),
                ImmutableList.of(),
                null,
                ImmutableList.of(),
                1,
                1,
                1,
                0,
                PullRequestDetail.CiStatus.NONE,
                ImmutableList.of(),
                ImmutableList.of(),
                ImmutableList.of(),
                true);
    }
}
