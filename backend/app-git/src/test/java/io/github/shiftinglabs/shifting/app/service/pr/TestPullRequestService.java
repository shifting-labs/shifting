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
package io.github.shiftinglabs.shifting.app.service.pr;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.app.config.WriteVersion;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.repository.github.ConditionalList;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubAccountClient;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubActionsClient;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubActionsClient.PrCheckRunsFetch;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubNotificationClient;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubNotificationRef;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubPullRequestReadClient;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubPullRequestSummaryClient;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubPullRequestWriteClient;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubPullRequestWriter;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubRateLimitException;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubRepoClient;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService.GitHubCredential;
import io.github.shiftinglabs.shifting.app.service.hosting.GitHubPullRequestContentReader;
import io.github.shiftinglabs.shifting.app.service.hosting.GitHubPullRequestDiscovery;
import io.github.shiftinglabs.shifting.app.service.hosting.GitHubReadScopes;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingConnection;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingConnectionService;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingIntegrations;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingPullRequestService;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingReadSession;
import io.github.shiftinglabs.shifting.app.service.recent.RecentTouchRecorder;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingRead;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceIssueService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceMetadataService;
import io.github.shiftinglabs.shifting.core.ci.CiHeadSnapshot;
import io.github.shiftinglabs.shifting.core.ci.CiJob;
import io.github.shiftinglabs.shifting.core.ci.CiRerunResult;
import io.github.shiftinglabs.shifting.core.ci.CiRun;
import io.github.shiftinglabs.shifting.core.ci.RerunFailedJobsCommand;
import io.github.shiftinglabs.shifting.core.domain.DiffCommit;
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import io.github.shiftinglabs.shifting.core.domain.DiffFileContent;
import io.github.shiftinglabs.shifting.core.domain.EventRead;
import io.github.shiftinglabs.shifting.core.domain.FetchedPullRequest;
import io.github.shiftinglabs.shifting.core.domain.HandledAction;
import io.github.shiftinglabs.shifting.core.domain.InlineReviewComment;
import io.github.shiftinglabs.shifting.core.domain.MergeResult;
import io.github.shiftinglabs.shifting.core.domain.PrActivitySummary;
import io.github.shiftinglabs.shifting.core.domain.PrCheckRunState;
import io.github.shiftinglabs.shifting.core.domain.PrCommitLine;
import io.github.shiftinglabs.shifting.core.domain.PrDetailFreshness;
import io.github.shiftinglabs.shifting.core.domain.PrDiffEtags;
import io.github.shiftinglabs.shifting.core.domain.PrRawDetail;
import io.github.shiftinglabs.shifting.core.domain.PrReviewState;
import io.github.shiftinglabs.shifting.core.domain.PrStateSummary;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineComment;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.PrTimelinePayload;
import io.github.shiftinglabs.shifting.core.domain.PrViewState;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestCheckLog;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetailRefresh;
import io.github.shiftinglabs.shifting.core.domain.PullRequestIdentity;
import io.github.shiftinglabs.shifting.core.domain.PullRequestPage;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.RecentReason;
import io.github.shiftinglabs.shifting.core.domain.RecentTextKind;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.RepoUser;
import io.github.shiftinglabs.shifting.core.domain.RepositoryLabel;
import io.github.shiftinglabs.shifting.core.domain.RepositoryMetadataSnapshot;
import io.github.shiftinglabs.shifting.core.domain.RepositoryPickerUser;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDiff;
import io.github.shiftinglabs.shifting.core.domain.UserProfile;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.DiscoveryPage;
import io.github.shiftinglabs.shifting.core.hosting.DiscussionProbe;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccess;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccount;
import io.github.shiftinglabs.shifting.core.hosting.HostingCacheTarget;
import io.github.shiftinglabs.shifting.core.hosting.HostingFailure;
import io.github.shiftinglabs.shifting.core.hosting.HostingInstance;
import io.github.shiftinglabs.shifting.core.hosting.HostingPullRequest;
import io.github.shiftinglabs.shifting.core.hosting.HostingPullRequestSnapshot;
import io.github.shiftinglabs.shifting.core.hosting.HostingRepository;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.hosting.HostingTarget;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestCardSummary;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestContentReader;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestDiscovery;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestListPage;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestWriter;
import io.github.shiftinglabs.shifting.core.hosting.ReviewVerdict;
import io.github.shiftinglabs.shifting.core.hosting.SubmittedReview;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import io.github.shiftinglabs.shifting.core.store.EventReadStore;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PrDiffStore;
import io.github.shiftinglabs.shifting.core.store.PrViewStateStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.RepositoryIssueStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.MockMakers;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.stubbing.Answer;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import java.util.stream.IntStream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubReadScope.PUBLIC_ONLY;
import static io.github.shiftinglabs.shifting.app.service.hosting.HostingIntegrationFixtures.capabilities;
import static io.github.shiftinglabs.shifting.app.service.hosting.HostingIntegrationFixtures.integrations;
import static io.github.shiftinglabs.shifting.app.service.hosting.HostingIntegrationFixtures.pullRequests;
import static io.github.shiftinglabs.shifting.app.utils.PullRequestRefUtil.parseRef;
import static io.github.shiftinglabs.shifting.core.hosting.HostingProvider.GITHUB;
import static io.github.shiftinglabs.shifting.core.hosting.HostingProvider.GITLAB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

@ExtendWith(MockitoExtension.class)
class TestPullRequestService
{
    @Mock private GitHubNotificationClient notifications;
    @Mock private AppSettingsStore syncSettings;
    @Mock private WorkspaceIssueService issues;
    @Mock private RepositoryIssueStore repositoryIssues;
    @Mock private GitHubPullRequestReadClient gitHub;
    @Mock private GitHubPullRequestSummaryClient summaries;
    private GitHubPullRequestDiscovery discovery;
    @Mock private GitHubReadScopes scopes;
    @Mock private GitHubPullRequestWriteClient writes;
    @Mock private GitHubRepoClient repositories;
    @Mock private GitHubActionsClient actions;
    @Mock private GitHubAccountClient accounts;
    @Mock private PullRequestStore store;
    @Mock private PrDetailStore detailStore;
    private final WriteVersion writeVersion = new WriteVersion();
    @Mock private PrDiffStore diffStore;
    @Mock private PrViewStateStore viewStateStore;
    @Mock private CredentialService credentialService;
    @Mock private HostingConnectionService connections;
    @Mock private HostingPullRequestService requests;
    private HostingReadSession session;
    @Mock private WorkspaceHostingService workspaceHosting;
    @Mock private WorkspaceMetadataService metadata;
    @Mock private WorkspaceStore workspaces;
    @Mock private RecentTouchRecorder recent;
    @Mock private EventReadStore reads;
    @Mock private ApplicationContext applicationContext;

    private PullRequestContentReader contents;
    private HostingIntegrations integrations;
    private PullRequestService service;
    private PullRequestSnapshotService snapshots;

    private static final Instant REVIEWED_AT = Instant.parse("2026-08-27T00:00:00Z");

    // The hosted rows a saved summary fills, keyed by hosting repository id and number.
    private final Map<String, PullRequest> hostedRows = new ConcurrentHashMap<>();

    @BeforeEach
    void setUp()
    {
        contents = new GitHubPullRequestContentReader(gitHub, actions, accounts, notifications, scopes, Runnable::run);
        discovery = new GitHubPullRequestDiscovery(gitHub, notifications, summaries, scopes);
        lenient().when(scopes.current()).thenReturn(PUBLIC_ONLY);
        integrations = integrations(pullRequests(GITHUB, contents, new GitHubPullRequestWriter(gitHub, writes, actions, accounts, Clock.systemUTC()), discovery));
        snapshots = new PullRequestSnapshotService(integrations, requests, detailStore, diffStore, new GitCommandRunner());
        service = newService(Clock.systemUTC());
        HostingInstance instance = new HostingInstance(1, GITHUB, URI.create("https://github.com"), URI.create("https://api.github.com"));
        session = new HostingReadSession(10, "desktop-scope", new HostingAccess(instance, "pat"));
        lenient().when(credentialService.captureHostingRead()).thenReturn(session);
        lenient().when(credentialService.isGitHubAccountConfigured()).thenReturn(true);
        lenient().when(syncSettings.get(startsWith("hosting.unread-cards."))).thenReturn(Optional.empty());
        lenient().when(credentialService.configuredHostingAccountId()).thenReturn(Optional.of(10L));
        lenient().when(connections.account(session)).thenReturn(new HostingAccount(10, 1, "100", "me"));
        lenient().when(connections.resolveRepository(eq(session), anyString())).thenAnswer(invocation -> hostingRepository(invocation.getArgument(1)));
        lenient().when(connections.discoveredRepository(any(), anyString())).thenAnswer(invocation ->
                connections.findRepository(invocation.getArgument(0), invocation.getArgument(1)).orElseThrow());
        lenient().when(connections.findRepository(eq(session), anyString())).thenAnswer(invocation -> Optional.of(hostingRepository(invocation.getArgument(1))));
        lenient().doAnswer(invocation -> {
            long repositoryId = invocation.getArgument(1);
            invocation.<List<FetchedPullRequest>>getArgument(2).forEach(summary -> hostedRows.put(hostedKey(repositoryId, summary.number()), storedPullRequest(summary)));
            writeVersion.written("pull_requests");
            return null;
        }).when(requests).saveSummaries(any(), anyLong(), anyList());
        lenient().when(store.saveHosted(anyLong(), any())).thenAnswer(invocation -> {
            PullRequest row = storedPullRequest(invocation.<FetchedPullRequest>getArgument(1));
            hostedRows.put(hostedKey(invocation.getArgument(0), row.number()), row);
            return row;
        });
        lenient().when(store.findByHostingRepository(anyLong(), anyInt()))
                .thenAnswer(invocation -> Optional.ofNullable(hostedRows.get(hostedKey(invocation.getArgument(0), invocation.getArgument(1)))));
        // The desktop account reads every stored row unless a test says otherwise.
        lenient().when(requests.readingAccounts(anySet()))
                .thenAnswer(invocation -> invocation.<Set<Long>>getArgument(0).stream().collect(toImmutableMap(id -> id, id -> ImmutableSet.of(10L))));
        lenient().when(detailStore.findCredentialScope(anyLong())).thenReturn(Optional.of(read(PullRequestRef.of("owner", "repo", 7)).scope()));
        Mockito.lenient().when(diffStore.findDefaultEtags(anyLong())).thenReturn(PrDiffEtags.none());
        // Without stored ETags every source answers with a body.
        lenient().when(gitHub.probeDiscussion(anyString(), any(), any())).thenReturn(new DiscussionProbe(ImmutableSet.of(
                StoredPrDetail.REVIEWS, StoredPrDetail.TIMELINE, StoredPrDetail.COMMENTS, StoredPrDetail.REVIEW_THREADS, StoredPrDetail.REACTIONS), ImmutableMap.of()));
        Mockito.lenient().when(credentialService.resolveGitHubToken()).thenReturn("pat");
        lenient().when(credentialService.resolveGitHubCredential()).thenReturn(
                new GitHubCredential("pat", new UserProfile("me", "Me", "", "", 0, 0, 0, "", "", "", "")));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"me", "ME"})
    void attentionRestoresSavedApprovalBeforeStartupSyncWithoutWriting(String login)
    {
        PullRequest row = attentionPullRequest(12, REVIEWED_AT, REVIEWED_AT.plusSeconds(30), REVIEWED_AT.plusSeconds(60),
                PullRequestDetail.CiStatus.FAILING, REVIEWED_AT.plusSeconds(3600));
        PrReviewState review = new PrReviewState(1L, "me", null, false, "APPROVED", REVIEWED_AT, null, null, "reviewed-head");
        cacheClearedApproval(row, ImmutableList.of(review));
        when(credentialService.cachedLogin()).thenReturn(Optional.ofNullable(login));
        // Summary/check activity can be newer than an otherwise fully current discussion snapshot.
        when(store.findDiscussionActivityAt(12L)).thenReturn(Optional.of(REVIEWED_AT.plusSeconds(60)));

        PullRequest projected = service.listAttentionCandidates().getFirst();

        assertThat(projected.handledAction()).isEqualTo(HandledAction.APPROVED);
        assertThat(projected).usingRecursiveComparison().ignoringFields("handledAction").isEqualTo(row);
        assertThat(row.handledAction()).isNull();
        verify(viewStateStore).findByPrIds(ImmutableSet.of(12L));
        verifyNoMoreInteractions(viewStateStore);
        verify(credentialService).cachedLogin();
        verifyNoMoreInteractions(credentialService);
        verify(detailStore).findFreshness(12L);
        verify(detailStore).find(12L);
        verifyNoMoreInteractions(detailStore);
        verifyNoInteractions(gitHub, summaries, writes, notifications, accounts, actions, diffStore);
    }

    @Test
    void readsActivityAgainOnlyForAPullRequestWhoseDetailWasSaved()
    {
        PullRequest first = attentionPullRequest(1, null, null, null, PullRequestDetail.CiStatus.PASSING);
        PullRequest second = attentionPullRequest(2, null, null, null, PullRequestDetail.CiStatus.PASSING);
        PullRequest neverOpened = attentionPullRequest(3, null, null, null, PullRequestDetail.CiStatus.PASSING);
        List<PullRequest> rows = ImmutableList.of(first, second, neverOpened);
        PrActivitySummary comment = activity("commented", REVIEWED_AT);
        PrActivitySummary reply = activity("commented", REVIEWED_AT.plusSeconds(60));
        when(detailStore.findSyncedTimes()).thenReturn(ImmutableMap.of(1L, REVIEWED_AT, 2L, REVIEWED_AT), ImmutableMap.of(1L, REVIEWED_AT, 2L, REVIEWED_AT.plusSeconds(90)));
        when(detailStore.findLatestActivities(ImmutableSet.of(1L, 2L))).thenReturn(ImmutableMap.of(1L, comment, 2L, comment));
        when(detailStore.findLatestActivities(ImmutableSet.of(2L))).thenReturn(ImmutableMap.of(2L, reply));

        assertThat(service.findCachedLatestActivities(rows)).isEqualTo(ImmutableMap.of(1L, comment, 2L, comment));
        writeVersion.written("pull_requests");
        assertThat(service.findCachedLatestActivities(ImmutableList.of(second))).isEqualTo(ImmutableMap.of(2L, comment));
        assertThat(service.findCachedLatestActivities(rows)).isEqualTo(ImmutableMap.of(1L, comment, 2L, comment));
        writeVersion.written("pr_detail");
        assertThat(service.findCachedLatestActivities(rows)).isEqualTo(ImmutableMap.of(1L, comment, 2L, reply));

        verify(detailStore, times(2)).findSyncedTimes();
        verify(detailStore).findLatestActivities(ImmutableSet.of(1L, 2L));
        verify(detailStore).findLatestActivities(ImmutableSet.of(2L));
        verifyNoMoreInteractions(detailStore);
    }

    private static PrActivitySummary activity(String event, Instant at)
    {
        return new PrActivitySummary(event, Optional.of("reviewer"), at, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                OptionalInt.empty());
    }

    @Test
    void attentionListKeepsItsVersionUntilARowChanges()
    {
        PullRequest open = storedPullRequest(pullRequestNumber(91));
        when(store.findAttentionCandidates()).thenReturn(ImmutableList.of(open), ImmutableList.of(open), ImmutableList.of(storedPullRequest("merged", REVIEWED_AT, REVIEWED_AT)));

        AttentionList first = service.attentionList();
        assertThat(service.attentionList()).isSameAs(first);
        writeVersion.written("pull_requests");
        assertThat(service.attentionList()).isEqualTo(first);
        verify(store, times(2)).findAttentionCandidates();

        writeVersion.written("pull_requests");
        AttentionList merged = service.attentionList();
        assertThat(merged.rows()).extracting(row -> row.pullRequest().state()).containsExactly("merged");
        assertThat(merged.version()).isNotEqualTo(first.version());
    }

    @Test
    void storedAndAttentionRowsFollowTheMergeQueue()
    {
        PullRequest row = attentionPullRequest(12, null, null, null, PullRequestDetail.CiStatus.PASSING);
        when(store.findAttentionCandidates()).thenReturn(ImmutableList.of(row));
        when(detailStore.findSyncedTimes()).thenReturn(ImmutableMap.of(12L, REVIEWED_AT), ImmutableMap.of(12L, REVIEWED_AT.plusSeconds(60)));
        when(detailStore.findStates(ImmutableSet.of(12L))).thenReturn(
                ImmutableMap.of(12L, new PrStateSummary("open", false, true, Optional.empty())),
                ImmutableMap.of(12L, new PrStateSummary("open", false, false, Optional.empty())));

        assertThat(service.listed(row).queued()).isTrue();
        AttentionList queued = service.attentionList();
        assertThat(queued.rows().getFirst().queued()).isTrue();

        writeVersion.written("pr_detail");
        AttentionList removed = service.attentionList();
        assertThat(removed.version()).isNotEqualTo(queued.version());
        assertThat(removed.rows().getFirst().queued()).isFalse();
        assertThat(service.listed(row).queued()).isFalse();
    }

    @Test
    void attentionPicksUpANewMentionReadWithoutReloadingCandidates()
    {
        when(store.findAttentionCandidates()).thenReturn(ImmutableList.of(attentionPullRequest(12, null, null, null, null)));
        when(credentialService.cachedLogin()).thenReturn(Optional.of("me"));
        when(notifications.mentions("me")).thenReturn(ImmutableSet.of(PullRequestRef.of("owner", "repo", 12)));
        AttentionList before = service.attentionList();
        assertThat(before.rows().getFirst().mentionRead()).isNull();

        EventRead read = new EventRead("pr:owner/repo#12", REVIEWED_AT, REVIEWED_AT, false, "Thanks", "No reply needed", ImmutableList.of(), 1, Optional.empty());
        when(reads.find(ImmutableSet.of(read.subject()))).thenReturn(ImmutableMap.of(read.subject(), read));
        writeVersion.written("event_read");
        AttentionList after = service.attentionList();

        assertThat(after.rows().getFirst().mentionRead()).isEqualTo(read);
        assertThat(after.version()).isNotEqualTo(before.version());
        verify(store).findAttentionCandidates();
    }

    @Test
    void attentionRoutesFollowNewReadersAndDisconnectedAccountsEvenWithEmptyInboxes()
    {
        HostingInstance github = new HostingInstance(1, GITHUB, URI.create("https://github.com"), URI.create("https://api.github.com"));
        HostingAccount account = new HostingAccount(11, 1, "300", "other");
        when(connections.connections()).thenReturn(ImmutableList.of(connection(account, github, true)));
        when(store.findAttentionCandidates()).thenReturn(ImmutableList.of(attentionPullRequest(12, null, null, null, null)));
        AttentionList desktop = service.attentionList();
        assertThat(desktop.rows().getFirst().accountId()).isNull();

        when(requests.readingAccounts(ImmutableSet.of(12L))).thenReturn(ImmutableMap.of(12L, ImmutableSet.of(11L)));
        writeVersion.written("pr_metadata_snapshots");
        AttentionList connected = service.attentionList();
        assertThat(connected.rows().getFirst().accountId()).isEqualTo(11L);
        assertThat(connected.version()).isNotEqualTo(desktop.version());

        when(connections.connections()).thenReturn(ImmutableList.of(connection(account, github, false)));
        AttentionList disconnected = service.attentionList();
        assertThat(disconnected.rows().getFirst().accountId()).isNull();
        assertThat(disconnected.version()).isNotEqualTo(connected.version());
        verify(store).findAttentionCandidates();
    }

    @Test
    void attentionVersionChangesWithInMemoryInputsTheStoreCannotSee()
    {
        when(credentialService.cachedLogin()).thenReturn(Optional.of("me"));
        when(notifications.mentions("me")).thenReturn(ImmutableSet.of());
        String unchanged = service.attentionVersion();
        verify(connections).connections();

        assertThat(service.attentionVersion()).isEqualTo(unchanged);
        when(notifications.commented("me")).thenReturn(ImmutableSet.of(PullRequestRef.of("owner", "repo", 13)));
        assertThat(service.attentionVersion()).isNotEqualTo(unchanged);
        when(notifications.commented("me")).thenReturn(ImmutableSet.of());
        when(notifications.mentions("me")).thenReturn(ImmutableSet.of(PullRequestRef.of("owner", "repo", 12)));
        assertThat(service.attentionVersion()).isNotEqualTo(unchanged);
        when(credentialService.cachedLogin()).thenReturn(Optional.empty());
        assertThat(service.attentionVersion()).isNotEqualTo(unchanged);
    }

    @Test
    void mentionsFromEveryConnectedDiscoveryAccountCount()
    {
        HostingInstance gitlab = new HostingInstance(2, GITLAB, URI.create("https://gitlab.example.com"), URI.create("https://gitlab.example.com/api/v4"));
        when(connections.connections()).thenReturn(ImmutableList.of(connection(new HostingAccount(11, 2, "200", "alice"), gitlab, true),
                connection(new HostingAccount(13, 2, "400", "gone"), gitlab, false)));
        PullRequestDiscovery gitlabDiscovery = mock(PullRequestDiscovery.class);
        when(gitlabDiscovery.mentions("alice")).thenReturn(ImmutableSet.of(PullRequestRef.of("group", "project", 4)));
        integrations = integrations(pullRequests(GITHUB, contents, new GitHubPullRequestWriter(gitHub, writes, actions, accounts, Clock.systemUTC()), discovery),
                pullRequests(GITLAB, mock(PullRequestContentReader.class), mock(PullRequestWriter.class), gitlabDiscovery));
        service = newService(Clock.systemUTC());
        PullRequest mentioned = rowWithId(4);
        when(mentioned.repo()).thenReturn("group/project");
        when(mentioned.number()).thenReturn(4);
        String version = service.attentionVersion();

        assertThat(service.findMentioned(ImmutableList.of(mentioned))).containsExactly(4L);
        when(gitlabDiscovery.mentions("alice")).thenReturn(ImmutableSet.of());
        assertThat(service.attentionVersion()).isNotEqualTo(version);
        assertThat(service.findMentioned(ImmutableList.of(mentioned))).isEmpty();
        // An account without a credential polls nothing.
        verify(gitlabDiscovery, never()).mentions("gone");
    }

    @Test
    void attentionRowsAreReadAgainOnlyAfterOneOfTheirTablesIsWritten()
    {
        PullRequest open = storedPullRequest(pullRequestNumber(91));
        PullRequest merged = storedPullRequest("merged", REVIEWED_AT, REVIEWED_AT);
        when(store.findAttentionCandidates()).thenReturn(ImmutableList.of(open)).thenReturn(ImmutableList.of(open, merged));

        assertThat(service.listAttentionCandidates()).containsExactly(open);
        writeVersion.written("pr_timeline");
        writeVersion.written("agent_turn");
        assertThat(service.listAttentionCandidates()).containsExactly(open);
        verify(store, times(1)).findAttentionCandidates();

        writeVersion.written("pull_requests");
        assertThat(service.listAttentionCandidates()).containsExactly(open, merged);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void readersOfTheStoredRowsWaitForOneReadAfterAWrite(boolean writesKeepComing)
            throws Exception
    {
        PullRequest open = storedPullRequest(pullRequestNumber(91));
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(store.findAttentionCandidates()).thenAnswer(_ -> {
            entered.countDown();
            assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
            if (writesKeepComing) {
                writeVersion.written("pull_requests");
            }
            return ImmutableList.of(open);
        });
        CompletableFuture<List<PullRequest>> first = CompletableFuture.supplyAsync(service::storedCandidates, Thread::startVirtualThread);
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
        List<CompletableFuture<List<PullRequest>>> others = ImmutableList.of(new CompletableFuture<>(), new CompletableFuture<>(), new CompletableFuture<>());
        List<Thread> waiting = others.stream().map(other -> Thread.ofVirtual().start(() -> other.complete(service.storedCandidates()))).toList();
        try {
            Instant deadline = Instant.now().plusSeconds(5);
            while (!waiting.stream().allMatch(reader -> reader.getState() == Thread.State.BLOCKED) && Instant.now().isBefore(deadline)) {
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
            }
        }
        finally {
            release.countDown();
        }

        assertThat(first.get(5, TimeUnit.SECONDS)).containsExactly(open);
        for (CompletableFuture<List<PullRequest>> other : others) {
            assertThat(other.get(5, TimeUnit.SECONDS)).containsExactly(open);
        }
        // The first read began before the others asked, so a write since then takes one more, which they share.
        verify(store, times(writesKeepComing ? 2 : 1)).findAttentionCandidates();
        // Whoever asks next still gets what the last write changed.
        service.storedCandidates();
        verify(store, times(writesKeepComing ? 3 : 1)).findAttentionCandidates();
    }

    @Test
    void attentionVersionMovesOnlyWithTheTablesAttentionReads()
    {
        String unchanged = service.attentionVersion();

        // A running agent writes its event log and turns many times a minute.
        writeVersion.written("agent_event_outbox");
        writeVersion.written("agent_turn");
        assertThat(service.attentionVersion()).isEqualTo(unchanged);
        writeVersion.written("pr_view_state");
        String viewed = service.attentionVersion();
        assertThat(viewed).isNotEqualTo(unchanged);
        writeVersion.written(WriteVersion.UNNAMED);
        assertThat(service.attentionVersion()).isNotEqualTo(viewed);
        String issues = service.attentionVersion();
        writeVersion.written("hosting_issue_rows");
        assertThat(service.attentionVersion()).isNotEqualTo(issues);
    }

    @ParameterizedTest
    @ValueSource(strings = {"different-viewer", "ambiguous-viewer", "ambiguous-viewer-comment", "different-head", "different-time", "unknown-time"})
    void attentionDoesNotGuessAnApprovalFromUnmatchedReviewEvidence(String mismatch)
    {
        PullRequest row = attentionPullRequest(12, REVIEWED_AT, null, null, null);
        Instant submittedAt = switch (mismatch) {
            case "different-time" -> REVIEWED_AT.minusMillis(100);
            case "unknown-time" -> null;
            default -> REVIEWED_AT;
        };
        PrReviewState review = new PrReviewState(1L, "me", null, false, mismatch.equals("ambiguous-viewer-comment") ? "COMMENTED" : "APPROVED", submittedAt, null, null,
                mismatch.equals("different-head") ? "another-head" : "reviewed-head");
        cacheClearedApproval(row, mismatch.startsWith("ambiguous-viewer") ? ImmutableList.of(review,
                new PrReviewState(2L, "other", null, false, "APPROVED", REVIEWED_AT, null, null, "reviewed-head")) : ImmutableList.of(review));
        if (mismatch.equals("different-viewer")) {
            when(credentialService.cachedLogin()).thenReturn(Optional.of("other"));
        }

        assertThat(service.listAttentionCandidates()).containsExactly(row);
        verify(viewStateStore, never()).markReviewed(anyLong(), any(), any(), any());
    }

    @ParameterizedTest
    @CsvSource({"COMMENTED,60,false", "CHANGES_REQUESTED,60,false", "DISMISSED,60,false", "APPROVED,60,false", "COMMENTED,0,false", "COMMENTED,,false", "PENDING,60,true"})
    void attentionRespectsReviewEvidenceAfterTheSavedApproval(String reviewState, Long offset, boolean restored)
    {
        PullRequest row = attentionPullRequest(12, REVIEWED_AT, null, null, null);
        cacheClearedApproval(row, ImmutableList.of(
                new PrReviewState(1L, "me", null, false, "APPROVED", REVIEWED_AT, null, null, "reviewed-head"),
                new PrReviewState(2L, "me", null, false, reviewState, offset == null ? null : REVIEWED_AT.plusSeconds(offset), null, null, "head")));

        assertThat(service.listAttentionCandidates().getFirst().handledAction()).isEqualTo(restored ? HandledAction.APPROVED : null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"unknown", "older-source", "new-notification", "missing-detail", "reviews", "timeline"})
    void attentionRequiresCompleteCurrentDiscussionBeforeRecoveringApproval(String missing)
    {
        PullRequest row = attentionPullRequest(12, REVIEWED_AT, null, null, null);
        when(store.findAttentionCandidates()).thenReturn(ImmutableList.of(row));
        when(viewStateStore.findByPrIds(ImmutableSet.of(12L)))
                .thenReturn(ImmutableMap.of(12L, new PrViewState(12L, null, REVIEWED_AT, null, "reviewed-head")));
        Instant sourceAt = missing.equals("older-source") ? REVIEWED_AT.minusSeconds(1) : REVIEWED_AT;
        when(detailStore.findFreshness(12L)).thenReturn(missing.equals("unknown") ? PrDetailFreshness.unknown()
                : new PrDetailFreshness(Optional.empty(), Optional.of(REVIEWED_AT.plusSeconds(120)), Optional.empty(), Optional.of(sourceAt)));
        if (missing.equals("new-notification")) {
            when(store.findDiscussionActivityAt(12L)).thenReturn(Optional.of(REVIEWED_AT.plusSeconds(1)));
        }
        if (missing.equals("reviews") || missing.equals("timeline")) {
            when(detailStore.find(12L)).thenReturn(Optional.of(new StoredPrDetail(raw(),
                    ImmutableList.of(new PrReviewState(1L, "me", null, false, "APPROVED", REVIEWED_AT, null, null, "reviewed-head")),
                    ImmutableList.of(), ImmutableList.of(), ImmutableList.of(missing), true)));
        }

        assertThat(service.listAttentionCandidates()).containsExactly(row);
        verify(viewStateStore, never()).markReviewed(anyLong(), any(), any(), any());
        verifyNoInteractions(gitHub, summaries, writes);
    }

    @ParameterizedTest
    @CsvSource({"me,true,false", "me,false,true", "other,true,true"})
    void attentionKeepsActualReviewRequestsAheadOfCachedApproval(String requestedReviewer, boolean active, boolean restored)
    {
        PullRequest row = attentionPullRequest(12, REVIEWED_AT, null, null, null);
        cacheClearedApproval(row, ImmutableList.of());
        PrRawDetail raw = new PrRawDetail(null, null, "open", "alice", null, null, REVIEWED_AT, null, "body", ImmutableList.of(), null, ImmutableList.of(), null,
                false, true, "clean", 4, 2, 1, active ? 1 : 0, active ? ImmutableList.of("me") : ImmutableList.of(), "head", "feature", "main", "base");
        when(detailStore.find(12L)).thenReturn(Optional.of(new StoredPrDetail(raw,
                ImmutableList.of(new PrReviewState(1L, "me", null, false, "APPROVED", REVIEWED_AT, null, null, "reviewed-head")),
                ImmutableList.of(new PrTimelineEvent(2L, "review_requested", "alice", REVIEWED_AT.plusSeconds(60), null,
                        PrTimelinePayload.builder().requestedReviewer(requestedReviewer).build(), Optional.empty())),
                ImmutableList.of(), ImmutableList.of(), true)));

        assertThat(service.listAttentionCandidates().getFirst().handledAction()).isEqualTo(restored ? HandledAction.APPROVED : null);
    }

    @Test
    void attentionDoesNotRecoverOverACanonicalActiveReviewRequest()
    {
        PullRequest row = new PullRequest(12L, "owner/repo", 12, "Title", "alice", "https://github.com/owner/repo/pull/12", REVIEWED_AT, REVIEWED_AT,
                PullRequest.Origin.REVIEW_REQUESTED, ImmutableList.of(), ImmutableMap.of(), false, null, REVIEWED_AT, null, ImmutableList.of("ME"),
                null, 0, 0, 0, "open", null, null, null, null, null, "feature", null, null, REVIEWED_AT.plusSeconds(60), null);
        cacheClearedApproval(row, ImmutableList.of(new PrReviewState(1L, "me", null, false, "APPROVED", REVIEWED_AT, null, null, "reviewed-head")));

        assertThat(service.listAttentionCandidates()).containsExactly(row);
    }

    @Test
    void attentionLeavesExistingActionsAndUnreviewedRowsUnchanged()
    {
        PullRequest handled = new PullRequest(12L, "owner/repo", 12, "Title", "alice", "https://github.com/owner/repo/pull/12", REVIEWED_AT, REVIEWED_AT,
                PullRequest.Origin.REVIEW_REQUESTED, ImmutableList.of(), ImmutableMap.of(), false, null, REVIEWED_AT, HandledAction.CHANGES_REQUESTED, ImmutableList.of(),
                null, 0, 0, 0, "open", null, null, null, null, null, "feature", null, null, null, null);
        PullRequest unreviewed = attentionPullRequest(13, null, REVIEWED_AT, null, null);
        when(store.findAttentionCandidates()).thenReturn(ImmutableList.of(handled, unreviewed));

        assertThat(service.listAttentionCandidates()).containsExactly(handled, unreviewed);
        verifyNoInteractions(viewStateStore, detailStore, credentialService, gitHub, summaries, writes);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void attentionStopsRecoveringApprovalAfterThisSessionReconcilesARequestOrDismissal(boolean dismissed)
    {
        service = newService(Clock.fixed(REVIEWED_AT, ZoneOffset.UTC));
        PullRequest row = attentionPullRequest(12, REVIEWED_AT, null, null, null);
        PrReviewState approval = new PrReviewState(1L, "me", null, false, "APPROVED", REVIEWED_AT, null, null, "reviewed-head");
        cacheClearedApproval(row, ImmutableList.of(approval));
        assertThat(service.listAttentionCandidates().getFirst().handledAction()).isEqualTo(HandledAction.APPROVED);
        verify(viewStateStore, never()).markReviewed(anyLong(), any(), any(), any());
        verifyNoInteractions(gitHub, summaries, writes);

        AtomicReference<PrViewState> state = new AtomicReference<>(new PrViewState(12L, null, REVIEWED_AT, HandledAction.APPROVED, "reviewed-head"));
        when(viewStateStore.findByPrIds(ImmutableSet.of(12L))).thenAnswer(ignored -> ImmutableMap.of(12L, state.get()));
        doAnswer(ignored -> {
            state.set(new PrViewState(12L, null, REVIEWED_AT, null, "reviewed-head"));
            return null;
        }).when(viewStateStore).markNeedsReview(12L);
        FetchedPullRequest fetched = pullRequestNumber(12);
        when(requests.refreshPage(eq(session), eq(20L), anyBoolean(), eq(1), eq(100)))
                .thenReturn(new PullRequestListPage(ImmutableList.of(fetched), false));
        when(store.findByHostingRepository(20, 12)).thenReturn(Optional.of(row));
        PrReviewState latest = dismissed ? new PrReviewState(1L, "me", null, false, "DISMISSED", REVIEWED_AT, null, null, "reviewed-head") : approval;
        when(summaries.fetchSummaries(eq("pat"), anyList(), eq("me"))).thenReturn(ImmutableList.of(new PullRequestCardSummary(
                fetched, PullRequestDetail.CiStatus.PASSING, 4, 2, 1, "head", Optional.of(REVIEWED_AT), Optional.empty(),
                Optional.of(latest), dismissed ? Optional.empty() : Optional.of(REVIEWED_AT.plusSeconds(60)), "v2", fetched.updatedAt(), Optional.empty())));

        when(workspaceHosting.captureRead("workspace")).thenReturn(new WorkspaceHostingRead(session, hostingRepository("owner/repo"), "me"));

        service.syncWorkspace("workspace");

        assertThat(service.listAttentionCandidates()).containsExactly(row);
        verify(viewStateStore).markNeedsReview(12L);
        verify(detailStore).find(12L);
        verify(detailStore).findFreshness(12L);
        verifyNoMoreInteractions(detailStore);
    }

    private void cacheClearedApproval(PullRequest row, List<PrReviewState> reviews)
    {
        when(store.findAttentionCandidates()).thenReturn(ImmutableList.of(row));
        when(viewStateStore.findByPrIds(ImmutableSet.of(row.id())))
                .thenReturn(ImmutableMap.of(row.id(), new PrViewState(row.id(), null, row.reviewedAt(), null, "reviewed-head")));
        when(detailStore.findFreshness(row.id())).thenReturn(new PrDetailFreshness(Optional.empty(), Optional.of(REVIEWED_AT.plusSeconds(120)),
                Optional.empty(), Optional.of(REVIEWED_AT.plusSeconds(60))));
        when(detailStore.find(row.id())).thenReturn(Optional.of(new StoredPrDetail(raw(), reviews, ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), true)));
    }

    @Test
    void exactLookupReusesTheSelectedCredentialSnapshotAndPreservesLocalIdentity()
    {
        PullRequest cached = storedPullRequest();
        when(requests.cached(session, 20, 7)).thenReturn(Optional.of(snapshot(pullRequest())));
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(cached));

        assertThat(service.lookupPullRequest(service.prepareRead("owner/repo", 7))).isEqualTo(cached);

        verify(requests, never()).refresh(any(), anyLong(), anyInt(), anyBoolean());
        verify(store, never()).saveHosted(anyLong(), any());
        verifyNoInteractions(detailStore, gitHub, viewStateStore, diffStore);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void exactLookupKeepsTheExplicitAccountForCacheAndRefresh(boolean cached)
    {
        HostingInstance instance = new HostingInstance(1, GITHUB, URI.create("https://github.com"), URI.create("https://api.github.com"));
        HostingReadSession selected = new HostingReadSession(11, "connected-account", new HostingAccess(instance, "selected-token"));
        PullRequestRead route = new PullRequestRead(selected, hostingRepository("owner/repo"), 7, "alice");
        HostingPullRequestSnapshot metadata = new HostingPullRequestSnapshot(new HostingPullRequest(112, 20, 7), 11, "connected-account",
                pullRequest(), raw(), Optional.of("selected-etag"), Instant.now());
        PullRequest row = storedPullRequest();
        when(requests.cached(selected, 20, 7)).thenReturn(cached ? Optional.of(metadata) : Optional.empty());
        if (!cached) {
            when(requests.refresh(selected, 20, 7, false)).thenReturn(metadata);
        }
        doReturn(row).when(store).saveHosted(20, pullRequest().withViewerOrigin("alice"));

        assertThat(service.lookupPullRequest(route)).isEqualTo(row);

        verify(requests, times(cached ? 0 : 1)).refresh(selected, 20, 7, false);
        verifyNoInteractions(credentialService, connections, gitHub, detailStore, diffStore, viewStateStore);
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://gitlab.com", "https://gitlab.example"})
    void lookupUsesTheSelectedServerWithoutCallingGitHub(String server)
    {
        HostingInstance instance = new HostingInstance(2, GITLAB, URI.create(server), URI.create(server + "/api/v4"));
        HostingReadSession selected = new HostingReadSession(11, "connected-account", new HostingAccess(instance, "gitlab-token"));
        URI url = URI.create(server + "/group/repo");
        HostingRepository repository = new HostingRepository(21, 2, "200", "group/repo", url, url, Optional.empty(), Optional.of("main"));
        PullRequestRead route = new PullRequestRead(selected, repository, 7, "alice");

        PullRequest row = storedPullRequest();
        when(requests.cached(selected, 21, 7)).thenReturn(Optional.of(snapshot(pullRequest())));
        when(store.findByHostingRepository(21, 7)).thenReturn(Optional.of(row));

        assertThat(service.lookupPullRequest(route)).isEqualTo(row);

        verify(store, never()).findIdByRepoAndNumber(anyString(), anyInt());
        verifyNoInteractions(credentialService, connections, gitHub, accounts, actions, diffStore);
    }

    @ParameterizedTest
    @ValueSource(strings = {"open", "closed", "merged"})
    void exactLookupFetchesAndCachesOnlyTheMissingPullRequest(String state)
    {
        FetchedPullRequest fetched = pullRequest(state, REVIEWED_AT, null).withViewerOrigin("me");
        PullRequest row = storedPullRequest(fetched);
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        when(requests.refresh(session, 20, ref.number(), false)).thenReturn(snapshot(fetched));
        doReturn(row).when(store).saveHosted(20, fetched);

        assertThat(service.lookupPullRequest(service.prepareRead("owner/repo", 7))).isEqualTo(row);

        verify(requests).refresh(session, 20, ref.number(), false);
        verifyNoMoreInteractions(gitHub);
        verify(store).saveHosted(20, fetched);
        verifyNoInteractions(viewStateStore, detailStore, diffStore, summaries);
    }

    @Test
    void exactLookupPreservesRemoteFailureWithoutCachingAMissingPullRequest()
    {
        ResponseStatusException missing = new ResponseStatusException(HttpStatus.NOT_FOUND, "Pull request not found");
        when(requests.refresh(session, 20, 7, false)).thenThrow(missing);

        assertThatThrownBy(() -> service.lookupPullRequest(service.prepareRead("owner/repo", 7))).isSameAs(missing);

        verify(store, never()).saveHosted(anyLong(), any());
        verifyNoInteractions(viewStateStore, detailStore, diffStore);
    }

    @Test
    void readsAttentionAvatarsFromTheCachedProjectionWithoutFetchingDetails()
    {
        String avatar = "https://avatars.githubusercontent.com/u/123?v=4";
        when(detailStore.findSyncedTimes()).thenReturn(ImmutableMap.of(12L, REVIEWED_AT, 13L, REVIEWED_AT));
        when(detailStore.findAuthorAvatarUrls(ImmutableSet.of(12L, 13L)))
                .thenReturn(ImmutableMap.of(12L, avatar));

        assertThat(service.findCachedAuthorAvatarUrls(ImmutableSet.of(12L, 13L)))
                .containsExactlyEntriesOf(ImmutableMap.of(12L, avatar));

        verify(detailStore).findSyncedTimes();
        verify(detailStore).findAuthorAvatarUrls(ImmutableSet.of(12L, 13L));
        verifyNoMoreInteractions(detailStore);
        verifyNoInteractions(gitHub, writes, repositories, actions, accounts, diffStore, metadata);
    }

    @Test
    void readsAttentionHeadCommitsWithoutFetchingDetails()
    {
        when(detailStore.findSyncedTimes()).thenReturn(ImmutableMap.of(12L, REVIEWED_AT, 13L, REVIEWED_AT));
        when(detailStore.findHeadShas(ImmutableSet.of(12L, 13L))).thenReturn(ImmutableMap.of(12L, "displayed-head"));

        assertThat(service.findCachedHeadShas(ImmutableSet.of(12L, 13L))).containsExactlyEntriesOf(ImmutableMap.of(12L, "displayed-head"));

        verify(detailStore).findSyncedTimes();
        verify(detailStore).findHeadShas(ImmutableSet.of(12L, 13L));
        verifyNoMoreInteractions(detailStore);
        verifyNoInteractions(gitHub, writes, repositories, actions, accounts, diffStore, metadata);
    }

    @Test
    void findsOpenPullRequestsOfOthersThatCloseAnIssueTheViewerOpened()
    {
        when(credentialService.cachedLogin()).thenReturn(Optional.of("me"));
        when(repositoryIssues.findNumbersOpenedBy("me")).thenReturn(ImmutableMap.of(20L, ImmutableSet.of(5)));
        PullRequest closes = attentionPullRequest(12, null, null, null, null);
        PullRequest related = attentionPullRequest(13, null, null, null, null);
        PullRequest elsewhere = attentionPullRequest(14, null, null, null, null);
        when(store.findHostingIdentities(ImmutableSet.of(12L, 13L, 14L))).thenReturn(ImmutableMap.of(
                12L, new HostingPullRequest(12, 20, 12), 13L, new HostingPullRequest(13, 20, 13), 14L, new HostingPullRequest(14, 21, 14)));
        when(detailStore.findBodies(ImmutableSet.of(12L, 13L))).thenReturn(ImmutableMap.of(12L, "Fixes #5.", 13L, "Related to #5"));

        // The viewer's own pull request and a merged one are left out.
        PullRequest merged = storedPullRequest("merged", REVIEWED_AT, REVIEWED_AT);
        PullRequest mine = new PullRequest(
                15, "owner/repo", 15, "Title", "me", "https://github.com/owner/repo/pull/15", REVIEWED_AT, REVIEWED_AT, PullRequest.Origin.AUTHORED,
                ImmutableList.of(), ImmutableMap.of(), false, null, null, null, ImmutableList.of(), null, 0, 0, 0, "open", null, null,
                null, null, null, "feature", null, null, null, null);
        assertThat(service.findFixedIssues(ImmutableList.of(closes, related, elsewhere, mine, merged))).containsExactlyEntriesOf(ImmutableMap.of(12L, 5));

        when(repositoryIssues.findNumbersOpenedBy("me")).thenReturn(ImmutableMap.of());
        assertThat(service.findFixedIssues(ImmutableList.of(closes))).isEmpty();
        verifyNoInteractions(gitHub, summaries, writes, repositories, actions, accounts);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Fixes #5.", "## Description\r\nfixed: #5", "Closes #4, resolves #5", "This RESOLVES Owner/Repo#5",
            "Close https://github.com/owner/repo/issues/5", "close https://gitlab.example.com/owner/repo/-/issues/5"})
    void readsTheIssueADescriptionCloses(String description)
    {
        assertThat(PullRequestAttention.closedIssue(description, "owner/repo", ImmutableSet.of(5))).contains(5);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "#5", "Related to #5", "Part of #5", "Fixes #55", "Prefixes #5", "Fixes other/repo#5", "Fixes https://github.com/other/repo/issues/5",
            "Fixes https://github.com/owner/repo/pull/5", "Fixes #99999999999999999999"})
    void readsNoIssueFromOtherReferences(String description)
    {
        assertThat(PullRequestAttention.closedIssue(description, "owner/repo", ImmutableSet.of(5))).isEmpty();
    }

    @Test
    void readsTheStoredDescriptionWithoutFetchingOrMarkingThePullRequestViewed()
    {
        PrRawDetail undescribed = new PrRawDetail(null, null, null, null, null, null, REVIEWED_AT, null, null, ImmutableList.of(), null, ImmutableList.of(), null, false, true,
                "clean", 4, 2, 1, 0, ImmutableList.of(), "head", "feature", "main", "base");
        hostedRows.put(hostedKey(20, 7), attentionPullRequest(12L, null, null, null, null));
        hostedRows.put(hostedKey(20, 8), attentionPullRequest(13L, null, null, null, null));
        hostedRows.put(hostedKey(20, 9), attentionPullRequest(14L, null, null, null, null));
        when(detailStore.find(12L)).thenReturn(Optional.of(stored()));
        when(detailStore.find(13L)).thenReturn(Optional.of(new StoredPrDetail(undescribed, ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), false)));

        assertThat(service.findStoredBrief(service.prepareRead("owner/repo", 7))).map(PullRequestBrief::description).contains("body");
        // The host's file count comes along; a detail that read no commits does not know how many there are.
        assertThat(service.findStoredBrief(service.prepareRead("owner/repo", 8)))
                .contains(new PullRequestBrief("", Optional.of(1), Optional.empty()));
        assertThat(service.findStoredBrief(service.prepareRead("owner/repo", 9))).isEmpty();
        assertThat(service.findStoredBrief(service.prepareRead("owner/repo", 10))).isEmpty();

        verifyNoInteractions(gitHub, summaries, writes, actions, accounts, viewStateStore, diffStore);
    }

    @Test
    void readsTheStoredActivityWithoutFetchingOrMarkingThePullRequestViewed()
    {
        PrTimelineEvent thread = new PrTimelineEvent(40L, "review_thread", "sam", REVIEWED_AT, null,
                PrTimelinePayload.builder().path("Cache.java").side("RIGHT").startSide("LEFT").build(), Optional.empty());
        PrTimelineEvent comment = new PrTimelineEvent(41L, "commented", "sam", REVIEWED_AT, "hi", Optional.empty());
        PrTimelineEvent push = new PrTimelineEvent(44L, "head_ref_force_pushed", "maya", REVIEWED_AT, null, Optional.empty());
        hostedRows.put(hostedKey(20, 7), attentionPullRequest(12L, null, null, null, null));
        when(detailStore.find(12L)).thenReturn(Optional.of(new StoredPrDetail(
                rawAt(REVIEWED_AT), ImmutableList.of(), ImmutableList.of(comment, thread, push), ImmutableList.of(), ImmutableList.of(), false)));

        List<PullRequestDetail.ActivityItem> activity = service.findStoredActivity(service.prepareRead("owner/repo", 7));
        assertThat(activity).extracting(PullRequestDetail.ActivityItem::remoteId).containsExactly(40L, 41L, 44L);
        assertThat(activity.getFirst().payload()).isEqualTo(thread.payload());
        assertThat(service.findStoredActivity(service.prepareRead("owner/repo", 8))).isEmpty();

        verifyNoInteractions(gitHub, summaries, writes, actions, accounts, viewStateStore, diffStore);
    }

    @Test
    void cacheOnlyReadsDoNotRequireAnAccount()
    {
        assertThat(service.findPullRequestDetail("owner/repo", 7)).isEmpty();

        verify(credentialService, never()).captureHostingRead();
        verifyNoInteractions(connections, requests, gitHub, actions, accounts, detailStore, diffStore);
    }

    @Test
    void readsCachedActivityWithoutAttributingAnUnexplainedLaterUpdateToItsActor()
    {
        PrActivitySummary activity = activity("commented", REVIEWED_AT);
        when(detailStore.findSyncedTimes()).thenReturn(ImmutableMap.of(12L, REVIEWED_AT));
        when(detailStore.findLatestActivities(ImmutableSet.of(12L))).thenReturn(ImmutableMap.of(12L, activity));

        assertThat(service.findCachedLatestActivities(ImmutableList.of(storedPullRequest("open", REVIEWED_AT, null))))
                .containsExactlyEntriesOf(ImmutableMap.of(12L, activity));
        assertThat(service.findCachedLatestActivities(ImmutableList.of(storedPullRequest("open", REVIEWED_AT.minusSeconds(1), null))))
                .containsExactlyEntriesOf(ImmutableMap.of(12L, activity));
        assertThat(service.findCachedLatestActivities(ImmutableList.of(storedPullRequest("open", REVIEWED_AT.plusSeconds(1), null)))).isEmpty();

        // No detail was saved in between, so the three reads share one load.
        verify(detailStore).findSyncedTimes();
        verify(detailStore).findLatestActivities(ImmutableSet.of(12L));
        verifyNoMoreInteractions(detailStore);
        verifyNoInteractions(gitHub, writes, repositories, actions, accounts, diffStore, metadata);
    }

    @Test
    void readsCommitsSinceTheLastReviewOnlyForPullRequestsWhoseHeadMovedSince()
    {
        Instant requested = REVIEWED_AT.minusSeconds(3600);
        PullRequest reviewedThenPushed = attentionPullRequest(12, REVIEWED_AT, requested, REVIEWED_AT.plusSeconds(60), null, REVIEWED_AT.plusSeconds(60));
        PullRequest requestedThenPushed = attentionPullRequest(13, null, requested, requested.plusSeconds(60), null);
        PullRequest untouchedSinceReview = attentionPullRequest(14, REVIEWED_AT, requested, REVIEWED_AT.minusSeconds(60), null);
        PullRequest neverAsked = attentionPullRequest(15, null, null, REVIEWED_AT, null);
        List<PrCommitLine> commits = ImmutableList.of(new PrCommitLine("abc", "Fix it", Optional.of("alice"), REVIEWED_AT.plusSeconds(60)));
        when(detailStore.findFreshness(ImmutableSet.of(12L)))
                .thenReturn(ImmutableMap.of(12L, new PrDetailFreshness(Optional.empty(), Optional.of(REVIEWED_AT.plusSeconds(60)), Optional.empty(), Optional.empty())));
        when(detailStore.findCommitsAfter(ImmutableMap.of(12L, REVIEWED_AT, 13L, requested))).thenReturn(ImmutableMap.of(12L, commits));

        assertThat(service.findCachedCommitsSinceReview(ImmutableList.of(reviewedThenPushed, requestedThenPushed, untouchedSinceReview, neverAsked)))
                .containsExactlyEntriesOf(ImmutableMap.of(12L, commits));

        verify(detailStore).findCommitsAfter(ImmutableMap.of(12L, REVIEWED_AT, 13L, requested));
        verify(detailStore).findFreshness(ImmutableSet.of(12L));
        verifyNoMoreInteractions(detailStore);
        verifyNoInteractions(gitHub, writes, repositories, actions, accounts, diffStore, metadata);
    }

    @Test
    void namesTheLatestFailingChecksOfFailingPullRequestsOnly()
    {
        PullRequest failing = attentionPullRequest(12, null, null, null, PullRequestDetail.CiStatus.FAILING, REVIEWED_AT);
        PullRequest passing = attentionPullRequest(13, null, null, null, PullRequestDetail.CiStatus.PASSING);
        when(detailStore.findFreshness(ImmutableSet.of(12L)))
                .thenReturn(ImmutableMap.of(12L, new PrDetailFreshness(Optional.empty(), Optional.empty(), Optional.of(REVIEWED_AT.plusSeconds(1)), Optional.empty())));
        when(detailStore.findSyncedTimes()).thenReturn(ImmutableMap.of(12L, REVIEWED_AT, 13L, REVIEWED_AT));
        when(detailStore.findCheckRuns(ImmutableSet.of(12L))).thenReturn(ImmutableMap.of(12L, ImmutableList.of(
                new PrCheckRunState(1L, "ci / test", "completed", "failure", null, "check_run", REVIEWED_AT, REVIEWED_AT),
                new PrCheckRunState(2L, "ci / lint", "completed", "failure", null, "check_run", REVIEWED_AT, REVIEWED_AT),
                new PrCheckRunState(3L, "ci / lint", "completed", "success", null, "check_run", REVIEWED_AT, REVIEWED_AT))));

        assertThat(service.findCachedFailingChecks(ImmutableList.of(failing, passing)))
                .containsExactlyEntriesOf(ImmutableMap.of(12L, ImmutableList.of("ci / test")));

        verify(detailStore).findSyncedTimes();
        verify(detailStore).findCheckRuns(ImmutableSet.of(12L));
        verify(detailStore).findFreshness(ImmutableSet.of(12L));
        verifyNoMoreInteractions(detailStore);
        verifyNoInteractions(gitHub, writes, repositories, actions, accounts, diffStore, metadata);
    }

    /** The checks came to their status a minute after the review, and the times below are seconds from it. */
    @ParameterizedTest
    @CsvSource({
            "PENDING, 60, , true",
            "PENDING, 59, 30, true",
            "PENDING, 59, , true",
            "PENDING, 29, 30, false",
            "PENDING, , 30, false",
            "FAILING, 59, 30, false",
            "FAILING, 60, 30, true",
            ", 59, 30, false"})
    void countsPassedChecksOnlyFromTheRunsTheStatusTellsOf(PullRequestDetail.CiStatus status, Integer read, Integer pushed, boolean known)
    {
        PullRequest open = attentionPullRequest(12, null, null, Optional.ofNullable(pushed).map(REVIEWED_AT::plusSeconds).orElse(null), status);
        PullRequest merged = storedPullRequest("merged", REVIEWED_AT, REVIEWED_AT);
        when(detailStore.findSyncedTimes()).thenReturn(ImmutableMap.of(12L, REVIEWED_AT));
        when(detailStore.findCheckRuns(ImmutableSet.of(12L))).thenReturn(ImmutableMap.of(12L, ImmutableList.of(
                new PrCheckRunState(1L, "ci / test", "in_progress", null, null, "check_run", REVIEWED_AT, null),
                new PrCheckRunState(2L, "ci / lint", "completed", "success", null, "check_run", REVIEWED_AT, REVIEWED_AT),
                new PrCheckRunState(3L, "ci / docs", "completed", "skipped", null, "check_run", REVIEWED_AT, REVIEWED_AT))));
        when(detailStore.findFreshness(ImmutableSet.of(12L))).thenReturn(ImmutableMap.of(12L,
                new PrDetailFreshness(Optional.empty(), Optional.empty(), Optional.ofNullable(read).map(REVIEWED_AT::plusSeconds), Optional.empty())));
        when(store.findCiStatusTimes(ImmutableSet.of(12L))).thenReturn(ImmutableMap.of(12L, REVIEWED_AT.plusSeconds(60)));

        assertThat(service.findCachedPassedChecks(ImmutableList.of(open))).isEqualTo(known ? ImmutableMap.of(12L, new PassedChecks(2, 3)) : ImmutableMap.of());
        assertThat(service.findCachedPassedChecks(ImmutableList.of(merged))).isEmpty();
        verifyNoInteractions(gitHub, summaries, writes, repositories, actions, accounts, diffStore, metadata);
    }

    @Test
    void listsAPageWithItsChecksApproversAndQueueStatusInOneReadEach()
    {
        PullRequest running = attentionPullRequest(12, null, null, null, PullRequestDetail.CiStatus.PENDING);
        PullRequest approved = attentionPullRequest(13, null, null, null, PullRequestDetail.CiStatus.PASSING);
        PullRequest unread = attentionPullRequest(14, null, null, null, PullRequestDetail.CiStatus.PENDING);
        when(store.findPage(1, 3)).thenReturn(new PullRequestPage(ImmutableList.of(running, approved, unread), 1, 3, 9, 7, true));
        when(detailStore.findSyncedTimes()).thenReturn(ImmutableMap.of(12L, REVIEWED_AT, 13L, REVIEWED_AT));
        when(detailStore.findCheckRuns(ImmutableSet.of(12L, 13L))).thenReturn(ImmutableMap.of(12L, ImmutableList.of(
                new PrCheckRunState(1L, "ci / test", "queued", null, null, "check_run", null, null))));
        when(detailStore.findFreshness(ImmutableSet.of(12L))).thenReturn(ImmutableMap.of(12L,
                new PrDetailFreshness(Optional.empty(), Optional.empty(), Optional.of(REVIEWED_AT), Optional.empty())));
        when(detailStore.findApprovers(ImmutableSet.of(12L, 13L))).thenReturn(ImmutableMap.of(13L, ImmutableList.of("maya", "sam")));
        when(detailStore.findStates(ImmutableSet.of(12L, 13L))).thenReturn(ImmutableMap.of(13L, new PrStateSummary("open", false, true, Optional.empty())));

        ListedPullRequestPage page = service.listed(service.listPullRequests(1, 3));
        assertThat(page).isEqualTo(new ListedPullRequestPage(ImmutableList.of(
                new ListedPullRequest(running, Optional.of(new PassedChecks(0, 1)), ImmutableList.of(), false),
                new ListedPullRequest(approved, Optional.empty(), ImmutableList.of("maya", "sam"), true),
                new ListedPullRequest(unread, Optional.empty(), ImmutableList.of(), false)), 1, 3, 9, 7, true));
        // A page that is read again while no detail was saved keeps what it knows, and one row says the same as its page.
        assertThat(service.listed(service.listPullRequests(1, 3))).isEqualTo(page);
        assertThat(service.listed(approved)).isEqualTo(page.pullRequests().get(1));

        verify(detailStore).findSyncedTimes();
        verify(detailStore).findCheckRuns(any());
        verify(detailStore).findApprovers(any());
        verify(detailStore).findStates(any());
        verify(detailStore, never()).find(anyLong());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void summaryChangesSuppressStaleOrMissingCheckNamesAndCommitLists(boolean detailExists)
    {
        Instant activityAt = REVIEWED_AT.plusSeconds(60);
        PullRequest changed = attentionPullRequest(12, REVIEWED_AT, null, activityAt, PullRequestDetail.CiStatus.FAILING, activityAt);
        when(detailStore.findFreshness(ImmutableSet.of(12L))).thenReturn(ImmutableMap.of(12L, new PrDetailFreshness(Optional.of(REVIEWED_AT.plusSeconds(120)),
                detailExists ? Optional.of(REVIEWED_AT) : Optional.empty(), detailExists ? Optional.of(REVIEWED_AT) : Optional.empty(), Optional.empty())));

        assertThat(service.findCachedCommitsSinceReview(ImmutableList.of(changed))).isEmpty();
        assertThat(service.findCachedFailingChecks(ImmutableList.of(changed))).isEmpty();

        verify(detailStore, times(2)).findFreshness(ImmutableSet.of(12L));
        verify(detailStore).findCommitsAfter(ImmutableMap.of());
        verify(detailStore).findSyncedTimes();
        verify(detailStore, never()).findCheckRuns(any());
        // Whether the author pushed at all is still what was stored.
        Map<Long, List<PrCommitLine>> stored = ImmutableMap.of(12L, ImmutableList.of(new PrCommitLine("abc", "Fix it", Optional.of("alice"), activityAt)));
        when(detailStore.findCommitsAfter(ImmutableMap.of(12L, REVIEWED_AT))).thenReturn(stored);
        assertThat(service.findStoredCommitsSinceReview(ImmutableList.of(changed))).isEqualTo(stored);
        verify(detailStore).findCommitsAfter(ImmutableMap.of(12L, REVIEWED_AT));
        verifyNoMoreInteractions(detailStore);
        verifyNoInteractions(gitHub, summaries, writes, repositories, actions, accounts, diffStore, metadata);
    }

    @Test
    void refreshesTaskBranchRowsImmediatelyWithoutSearchOrDetailReads()
    {
        WorkspaceHostingRead route = workspaceRoute();
        RepoRef repository = RepoRef.of("owner", "repo");
        RepoRef source = RepoRef.of("contributor", "repo");
        FetchedPullRequest found = pullRequest();
        when(workspaces.findById("workspace")).thenReturn(Optional.of(branchWorkspace()));
        when(gitHub.fetchPullRequestIdentities("pat", repository, source, "feature")).thenReturn(ImmutableList.of(
                new PullRequestIdentity(PullRequestRef.of("owner", "repo", 7), found.htmlUrl(), source, "feature", "head", repository, "main", "base",
                        PullRequestIdentity.State.OPEN, false, "contributor")));
        when(workspaceHosting.readPullRequest(route, 7)).thenReturn(snapshot(found));

        service.syncRepositoryBranch("workspace", "contributor", "feature");
        service.syncRepositoryBranch("workspace", "contributor", "feature");

        verify(gitHub, times(2)).fetchPullRequestIdentities("pat", repository, source, "feature");
        verify(store, times(2)).findByHostingRepository(route.repository().id(), 7);
        verify(store).saveHosted(route.repository().id(), found.withViewerOrigin("me"));
        verifyNoInteractions(detailStore, diffStore);
    }

    @Test
    void preservesCachedBranchRowsWhenGitHubReturnsNoMatches()
    {
        workspaceRoute();
        RepoRef repository = RepoRef.of("owner", "repo");
        when(workspaces.findById("workspace")).thenReturn(Optional.of(branchWorkspace()));
        when(gitHub.fetchPullRequestIdentities("pat", repository, RepoRef.of("contributor", "repo"), "feature")).thenReturn(ImmutableList.of());

        service.syncRepositoryBranch("workspace", "contributor", "feature");

        verifyNoInteractions(store, detailStore, diffStore);
    }

    @Test
    void monitoringRefreshesTheDetailThroughItsRouteBeforeEnabling()
    {
        service = spy(service);
        PullRequest row = storedPullRequest();
        when(store.findById(row.id())).thenReturn(Optional.of(row));
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(row));
        doReturn(null).when(service).refreshPullRequestDetailFromRemote(any(PullRequestRead.class));

        assertThat(service.setMonitored(row.id(), true, PullRequestRoute.of(null, null))).isEqualTo(row);

        var order = inOrder(service, store);
        order.verify(service).refreshPullRequestDetailFromRemote(read(PullRequestRef.of("owner", "repo", 7)));
        order.verify(store).setMonitored(row.id(), true);
        verifyNoInteractions(summaries, writes);
    }

    @Test
    void mergedPullRequestsCannotBeMonitored()
    {
        PullRequest row = storedPullRequest("merged", REVIEWED_AT, REVIEWED_AT);
        when(store.findById(row.id())).thenReturn(Optional.of(row));

        assertThatThrownBy(() -> service.setMonitored(row.id(), true, PullRequestRoute.of(null, null)))
                .isInstanceOfSatisfying(ResponseStatusException.class, failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));

        verify(store, never()).setMonitored(anyLong(), anyBoolean());
        verifyNoInteractions(credentialService, summaries);
    }

    @Test
    void aMergeTheRefreshFindsKeepsMonitoringDisabled()
    {
        service = spy(service);
        PullRequest open = storedPullRequest();
        PullRequest merged = storedPullRequest("merged", REVIEWED_AT, REVIEWED_AT);
        when(store.findById(open.id())).thenReturn(Optional.of(open), Optional.of(merged));
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(open));
        doReturn(null).when(service).refreshPullRequestDetailFromRemote(any(PullRequestRead.class));

        assertThatThrownBy(() -> service.setMonitored(open.id(), true, PullRequestRoute.of(null, null)))
                .isInstanceOfSatisfying(ResponseStatusException.class, failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));

        verify(service).refreshPullRequestDetailFromRemote(read(PullRequestRef.of("owner", "repo", 7)));
        verify(store, never()).setMonitored(anyLong(), anyBoolean());
    }

    @Test
    void disablingMonitoringStaysLocal()
    {
        PullRequest row = storedPullRequest();
        when(store.findById(row.id())).thenReturn(Optional.of(row));

        service.setMonitored(row.id(), false, PullRequestRoute.of(null, null));

        verify(store).setMonitored(row.id(), false);
        verifyNoInteractions(credentialService, gitHub, summaries, actions, accounts, detailStore, diffStore, viewStateStore);
    }

    @Test
    void monitoringRemainsDisabledWhenTheDetailRefreshFails()
    {
        service = spy(service);
        PullRequest row = storedPullRequest();
        when(store.findById(row.id())).thenReturn(Optional.of(row));
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(row));
        HostingFailure failure = new HostingFailure(HostingFailure.Kind.UNAVAILABLE, "Temporarily unavailable");
        doThrow(failure).when(service).refreshPullRequestDetailFromRemote(any(PullRequestRead.class));

        assertThatThrownBy(() -> service.setMonitored(row.id(), true, PullRequestRoute.of(null, null))).isSameAs(failure);

        verify(store, never()).setMonitored(anyLong(), anyBoolean());
        verifyNoInteractions(gitHub, actions, diffStore, viewStateStore, accounts);
    }

    @Test
    void newerExternalReviewUpdatesTheBaselineBeforeCheckingForNewCommits()
    {
        Instant latestReviewAt = REVIEWED_AT.plusSeconds(30);
        PrReviewState review = new PrReviewState(1L, "me", null, false, "APPROVED", latestReviewAt, null, null, "head");
        StoredPrDetail latest = new StoredPrDetail(raw(), ImmutableList.of(review), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), false);
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(store.findById(12L)).thenReturn(Optional.of(storedPullRequest()));
        when(detailStore.find(12L)).thenReturn(Optional.of(latest));
        when(requests.refresh(session, 20, 7, false)).thenReturn(snapshot(pullRequest()));
        when(actions.refreshPrCheckRuns(eq("pat"), eq("owner"), eq("repo"), eq("head"), anyList(), any(), any()))
                .thenReturn(new PrCheckRunsFetch(ImmutableList.of(), Optional.empty(), Optional.empty()));
        PrViewState previous = new PrViewState(12L, REVIEWED_AT, REVIEWED_AT, HandledAction.APPROVED, "old-head");
        PrViewState updated = new PrViewState(12L, REVIEWED_AT, latestReviewAt, HandledAction.APPROVED, "head");
        when(viewStateStore.findByPrIds(ImmutableSet.of(12L)))
                .thenReturn(ImmutableMap.of(12L, previous), ImmutableMap.of(12L, updated));

        service.refreshPullRequestDetailFromRemote(service.prepareRead("owner/repo", 7));

        verify(viewStateStore).markReviewed(12L, HandledAction.APPROVED, "head", latestReviewAt);
        verify(viewStateStore, never()).markNeedsReview(12L);
    }

    @Test
    void backgroundSyncClearsExistingMergedMonitorsBeforeRequestingSummaries()
    {
        PullRequest merged = storedPullRequest("merged", REVIEWED_AT, REVIEWED_AT);
        List<PullRequest> candidates = new ArrayList<>(ImmutableList.of(monitored(merged)));
        when(store.findAttentionCandidates()).thenAnswer(ignored -> ImmutableList.copyOf(candidates));
        doAnswer(ignored -> {
            candidates.set(0, merged);
            writeVersion.written("pull_requests");
            return null;
        }).when(store).setMonitored(merged.id(), false);
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(), Optional.empty()));

        service.syncAttentionSummaries();
        service.syncAttentionSummaries();

        verify(store).setMonitored(merged.id(), false);
        verifyNoInteractions(summaries);
    }

    @Test
    void notificationPollingDoesNotWaitForRepositorySummariesAndRetainsConcurrentInvalidation()
            throws Exception
    {
        service = newService(Clock.fixed(REVIEWED_AT, ZoneOffset.UTC));
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        FetchedPullRequest fetched = pullRequest();
        PullRequest row = storedPullRequest();
        CountDownLatch summarizing = new CountDownLatch(1);
        CountDownLatch releaseSummary = new CountDownLatch(1);
        CountDownLatch polled = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicInteger polls = new AtomicInteger();
        when(store.findAttentionCandidates()).thenReturn(ImmutableList.of(row));
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(row));
        when(requests.refresh(session, 20, ref.number(), false)).thenReturn(snapshot(fetched));
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(), Optional.empty()));
        when(requests.refreshPage(eq(session), eq(20L), anyBoolean(), eq(1), eq(100))).thenReturn(new PullRequestListPage(ImmutableList.of(fetched), false));
        when(summaries.fetchSummaries("pat", ImmutableList.of(ref), "me")).thenAnswer(invocation -> {
            summarizing.countDown();
            assertThat(releaseSummary.await(5, TimeUnit.SECONDS)).isTrue();
            return ImmutableList.of(summary(fetched, PullRequestDetail.CiStatus.PASSING, "checks-v1"));
        });
        doAnswer(invocation -> {
            if (polls.getAndIncrement() == 0) {
                invocation.<Consumer<GitHubNotificationRef>>getArgument(3).accept(new GitHubNotificationRef(
                        "thread-1", ref, true, "Title", "ci_activity", REVIEWED_AT, Optional.empty()));
            }
            return null;
        }).when(notifications).poll(eq("pat"), eq("me"), any(), any());
        when(workspaceHosting.captureRead("workspace")).thenReturn(new WorkspaceHostingRead(session, hostingRepository("owner/repo"), "me"));
        Thread repository = Thread.ofVirtual().start(() -> {
            try {
                service.syncWorkspace("workspace");
            }
            catch (Throwable error) {
                failure.compareAndSet(null, error);
            }
        });
        assertThat(summarizing.await(5, TimeUnit.SECONDS)).isTrue();
        Thread attention = Thread.ofVirtual().start(() -> {
            try {
                service.syncAttentionSummaries();
                polled.countDown();
            }
            catch (Throwable error) {
                failure.compareAndSet(null, error);
            }
        });
        try {
            assertThat(polled.await(5, TimeUnit.SECONDS)).isTrue();
            verify(requests).refresh(session, 20, ref.number(), false);
            verify(summaries).fetchSummaries("pat", ImmutableList.of(ref), "me");
        }
        finally {
            releaseSummary.countDown();
            repository.join(5000);
            attention.join(5000);
        }
        assertThat(failure.get()).isNull();
        assertThat(repository.isAlive()).isFalse();
        assertThat(attention.isAlive()).isFalse();

        // CI notifications can leave updatedAt unchanged; the older in-flight response must not make this card fresh.
        service.syncAttentionSummaries();

        verify(summaries, times(2)).fetchSummaries("pat", ImmutableList.of(ref), "me");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void attentionSummariesAreBoundedAndAdvancePastFailedOrOmittedCards(boolean failed)
    {
        List<PullRequest> candidates = IntStream.rangeClosed(1, 12)
                .mapToObj(number -> storedPullRequest(pullRequestNumber(number))).collect(toImmutableList());
        when(store.findAttentionCandidates()).thenReturn(candidates);
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(), Optional.empty()));
        if (failed) {
            when(summaries.fetchSummaries(eq("pat"), anyList(), eq("me")))
                    .thenThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Summary unavailable"));
        }

        service.syncAttentionSummaries();
        service.syncAttentionSummaries();
        service.syncAttentionSummaries();

        ArgumentCaptor<List<PullRequestRef>> batches = ArgumentCaptor.forClass(List.class);
        verify(summaries, times(3)).fetchSummaries(eq("pat"), batches.capture(), eq("me"));
        assertThat(batches.getAllValues()).allSatisfy(batch -> assertThat(batch).hasSize(GitHubPullRequestSummaryClient.BATCH_SIZE));
        assertThat(batches.getAllValues().stream().flatMap(List::stream).map(PullRequestRef::number))
                .containsExactly(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 1, 2, 3);
    }

    @Test
    void authoredCardsGetPriorityWithoutStarvingOtherCardsOrExceedingTheBatchLimit()
    {
        List<PullRequest> candidates = IntStream.rangeClosed(1, 14)
                .mapToObj(number -> storedPullRequest(pullRequestNumber(number).withOrigin(number > 8 ? PullRequest.Origin.AUTHORED : PullRequest.Origin.REVIEW_REQUESTED)))
                .collect(toImmutableList());
        when(store.findAttentionCandidates()).thenReturn(candidates);
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(), Optional.empty()));

        service.syncAttentionSummaries();
        service.syncAttentionSummaries();
        service.syncAttentionSummaries();

        ArgumentCaptor<List<PullRequestRef>> batches = ArgumentCaptor.forClass(List.class);
        verify(summaries, times(3)).fetchSummaries(eq("pat"), batches.capture(), eq("me"));
        assertThat(batches.getAllValues()).allSatisfy(batch -> assertThat(batch).hasSize(GitHubPullRequestSummaryClient.BATCH_SIZE));
        assertThat(batches.getAllValues().stream().flatMap(List::stream).map(PullRequestRef::number))
                .containsExactly(9, 10, 11, 12, 1, 13, 14, 9, 10, 2, 11, 12, 13, 14, 3);
    }

    @ParameterizedTest
    @ValueSource(strings = {"inbox", "comment", "search", "card"})
    void aTickEndsAtTheReadTheClosingAppCutOff(String cutOff)
    {
        List<String> reads = new ArrayList<>();
        Consumer<String> read = name -> {
            reads.add(name);
            if (name.equals(cutOff)) {
                Thread.currentThread().interrupt();
                throw new ResourceAccessException("Request was interrupted");
            }
        };
        GitHubNotificationRef notification = new GitHubNotificationRef("thread-1", PullRequestRef.of("owner", "repo", 7), true, "Title", "comment", REVIEWED_AT, Optional.empty());
        when(store.findAttentionCandidates()).thenReturn(ImmutableList.of(storedPullRequest()));
        lenient().when(requests.refresh(session, 20, 7, false)).thenReturn(snapshot(pullRequest()));
        doAnswer(invocation -> {
            read.accept("inbox");
            invocation.<Consumer<GitHubNotificationRef>>getArgument(3).accept(notification);
            return null;
        }).when(notifications).poll(eq("pat"), eq("me"), any(), any());
        lenient().when(notifications.activity("pat", notification)).thenAnswer(ignored -> {
            read.accept("comment");
            return Optional.empty();
        });
        lenient().when(gitHub.searchPullRequests(eq("pat"), anyString(), any(), anyInt())).thenAnswer(ignored -> {
            read.accept("search");
            return new DiscoveryPage(ImmutableList.of(), Optional.empty());
        });
        lenient().when(summaries.fetchCardSummaries(eq("pat"), anyList(), eq("me"))).thenAnswer(ignored -> {
            read.accept("card");
            return ImmutableList.of();
        });

        assertThatThrownBy(() -> service.syncAttentionSummaries()).hasMessage("Request was interrupted");

        assertThat(Thread.interrupted()).isTrue();
        List<String> all = ImmutableList.of("inbox", "comment", "search", "card");
        assertThat(reads).isEqualTo(all.subList(0, all.indexOf(cutOff) + 1));
    }

    @Test
    void notifiedCardsTakeTheNextSummarySlotsOnce()
    {
        List<PullRequest> candidates = IntStream.rangeClosed(1, 14)
                .mapToObj(number -> storedPullRequest(pullRequestNumber(number).withOrigin(number > 8 ? PullRequest.Origin.AUTHORED : PullRequest.Origin.REVIEW_REQUESTED)))
                .collect(toImmutableList());
        when(store.findAttentionCandidates()).thenReturn(candidates);
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(), Optional.empty()));
        service.syncAttentionSummaries();

        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        GitHubNotificationRef notification = new GitHubNotificationRef("thread-1", ref, true, "Title", "comment", REVIEWED_AT, Optional.empty());
        doAnswer(invocation -> {
            invocation.<Consumer<GitHubNotificationRef>>getArgument(3).accept(notification);
            return null;
        }).doNothing().when(notifications).poll(eq("pat"), eq("me"), any(), any());
        when(requests.refresh(session, 20, ref.number(), false)).thenReturn(snapshot(pullRequest()));
        service.syncAttentionSummaries();
        service.syncAttentionSummaries();

        // The notified card goes before the round-robin once; the next tick goes on where the turns stopped. It is someone else's, so it
        // is read without merge state.
        ArgumentCaptor<List<PullRequestRef>> batches = ArgumentCaptor.forClass(List.class);
        verify(summaries, times(3)).fetchSummaries(eq("pat"), batches.capture(), eq("me"));
        assertThat(batches.getAllValues().stream().flatMap(List::stream).map(PullRequestRef::number))
                .containsExactly(9, 10, 11, 12, 1, 13, 14, 9, 2, 10, 11, 12, 13, 3);
        verify(summaries).fetchCardSummaries("pat", ImmutableList.of(PullRequestRef.of("owner", "repo", 7)), "me");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void someoneElsesRunningChecksAreReadEveryMinuteOnlyWhenFollowed(boolean followed)
    {
        FetchedPullRequest fetched = pullRequest().withOrigin(PullRequest.Origin.OTHER);
        PullRequest checking = checksRunning(storedPullRequest(fetched));
        PullRequest row = followed ? monitored(checking) : checking;
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        AtomicReference<Instant> now = new AtomicReference<>(REVIEWED_AT);
        service = serviceAt(now);
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(), Optional.empty()));
        when(store.findAttentionCandidates()).thenReturn(ImmutableList.of(row));
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(row));
        List<PullRequestCardSummary> read = ImmutableList.of(summary(fetched, PullRequestDetail.CiStatus.PENDING, "v1"));
        lenient().when(summaries.fetchSummaries("pat", ImmutableList.of(ref), "me")).thenReturn(read);
        lenient().when(summaries.fetchCardSummaries("pat", ImmutableList.of(ref), "me")).thenReturn(read);

        service.syncAttentionSummaries();
        now.set(REVIEWED_AT.plusSeconds(60));
        service.syncAttentionSummaries();
        // Merge state is asked for only on a followed pull request.
        verify(summaries, times(followed ? 2 : 0)).fetchSummaries("pat", ImmutableList.of(ref), "me");
        verify(summaries, times(followed ? 0 : 1)).fetchCardSummaries("pat", ImmutableList.of(ref), "me");

        now.set(REVIEWED_AT.plusSeconds(600));
        service.syncAttentionSummaries();
        verify(summaries, times(followed ? 3 : 0)).fetchSummaries("pat", ImmutableList.of(ref), "me");
        verify(summaries, times(followed ? 0 : 2)).fetchCardSummaries("pat", ImmutableList.of(ref), "me");
    }

    @ParameterizedTest
    @EnumSource(value = PullRequest.Origin.class, names = {"AUTHORED", "REVIEW_REQUESTED"})
    void personalCardsKeepRefreshingWithoutDiscoveryOrNotifications(PullRequest.Origin origin)
    {
        FetchedPullRequest fetched = pullRequest().withOrigin(origin);
        PullRequest row = storedPullRequest(fetched);
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        AtomicReference<Instant> now = new AtomicReference<>(REVIEWED_AT);
        service = serviceAt(now);
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(), Optional.empty()));
        when(store.findAttentionCandidates()).thenReturn(ImmutableList.of(row));
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(row));
        when(summaries.fetchSummaries("pat", ImmutableList.of(ref), "me")).thenReturn(ImmutableList.of(summary(fetched, PullRequestDetail.CiStatus.PASSING, "v1")));

        service.syncAttentionSummaries();
        now.set(REVIEWED_AT.plusSeconds(59));
        service.syncAttentionSummaries();
        verify(summaries).fetchSummaries("pat", ImmutableList.of(ref), "me");

        now.set(REVIEWED_AT.plusSeconds(60));
        service.syncAttentionSummaries();
        verify(summaries).fetchSummaries("pat", ImmutableList.of(ref), "me");

        now.set(REVIEWED_AT.plusSeconds(600));
        service.syncAttentionSummaries();
        verify(summaries, times(2)).fetchSummaries("pat", ImmutableList.of(ref), "me");
        verifyNoInteractions(detailStore, diffStore, actions);
    }

    @Test
    void ownRunningChecksAreReadEveryMinute()
    {
        FetchedPullRequest fetched = pullRequest().withOrigin(PullRequest.Origin.AUTHORED);
        PullRequest row = checksRunning(storedPullRequest(fetched));
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        AtomicReference<Instant> now = new AtomicReference<>(REVIEWED_AT);
        service = serviceAt(now);
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(), Optional.empty()));
        when(store.findAttentionCandidates()).thenReturn(ImmutableList.of(row));
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(row));
        when(summaries.fetchSummaries("pat", ImmutableList.of(ref), "me")).thenReturn(ImmutableList.of(summary(fetched, PullRequestDetail.CiStatus.PENDING, "v1")));

        service.syncAttentionSummaries();
        now.set(REVIEWED_AT.plusSeconds(60));
        service.syncAttentionSummaries();
        verify(summaries, times(2)).fetchSummaries("pat", ImmutableList.of(ref), "me");
    }

    @Test
    void cardSummariesKeepTheStoredAuthorAndOrigin()
    {
        // The account search lists a pull request Copilot opened for the viewer as the viewer's own, under Copilot's REST login.
        PullRequest row = storedPullRequest(pullRequest().withAuthor("Copilot"));
        FetchedPullRequest read = pullRequest().withAuthor("copilot-swe-agent").withOrigin(PullRequest.Origin.REVIEW_REQUESTED);
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(), Optional.empty()));
        when(store.findAttentionCandidates()).thenReturn(ImmutableList.of(row));
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(row));
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        when(summaries.fetchSummaries("pat", ImmutableList.of(ref), "me")).thenReturn(ImmutableList.of(summary(read, PullRequestDetail.CiStatus.PASSING, "v1")));

        service.syncAttentionSummaries();

        verify(requests).saveSummaries(session, 20, ImmutableList.of(read.withAuthor("Copilot").withOrigin(PullRequest.Origin.AUTHORED)));
    }

    @Test
    void aCardSummaryAddsAReviewRequestTheStoredRowLacks()
    {
        // Someone else's pull request is read on each pass only while it is followed.
        PullRequest row = monitored(storedPullRequest(pullRequest().withAuthor("bob").withOrigin(PullRequest.Origin.OTHER)));
        FetchedPullRequest read = pullRequest().withAuthor("bob").withOrigin(PullRequest.Origin.REVIEW_REQUESTED);
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(), Optional.empty()));
        when(store.findAttentionCandidates()).thenReturn(ImmutableList.of(row));
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(row));
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        when(summaries.fetchSummaries("pat", ImmutableList.of(ref), "me")).thenReturn(ImmutableList.of(summary(read, PullRequestDetail.CiStatus.PASSING, "v1")));

        service.syncAttentionSummaries();

        verify(requests).saveSummaries(session, 20, ImmutableList.of(read));
    }

    @Test
    void olderMonitoredRowsStayCoveredByFastCardSyncWithoutWarmingDetails()
    {
        PullRequest monitored = monitoredPullRequest(91);
        when(store.findAttentionCandidates()).thenReturn(ImmutableList.of(monitored));
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(), Optional.empty()));
        service.syncAttentionSummaries();
        verify(summaries).fetchSummaries("pat", ImmutableList.of(PullRequestRef.of("owner", "repo", 91)), "me");
        verifyNoInteractions(detailStore, diffStore, actions);
    }

    @Test
    void aRestartSummarizesClosedAndOtherPeoplesCardsOnlyAfterNewActivity()
    {
        PullRequest open = storedPullRequest(pullRequestNumber(91));
        // Someone else's open card is summarized again when discovery or the inbox reports activity, so a restart keeps it too.
        PullRequest others = storedPullRequest(pullRequestNumber(92).withOrigin(PullRequest.Origin.OTHER));
        List<PullRequest> candidates = new ArrayList<>(ImmutableList.of(open, storedPullRequest("merged", REVIEWED_AT, REVIEWED_AT), others));
        when(store.findAttentionCandidates()).thenAnswer(ignored -> ImmutableList.copyOf(candidates));
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(), Optional.empty()));

        service.syncAttentionSummaries();
        verify(summaries).fetchSummaries("pat", ImmutableList.of(PullRequestRef.of("owner", "repo", 91)), "me");

        candidates.set(1, storedPullRequest("merged", REVIEWED_AT.plusSeconds(60), REVIEWED_AT));
        writeVersion.written("pull_requests");
        service.syncAttentionSummaries();
        verify(summaries).fetchSummaries("pat", ImmutableList.of(PullRequestRef.of("owner", "repo", 91), PullRequestRef.of("owner", "repo", 7)), "me");
        verify(summaries, never()).fetchSummaries(eq("pat"), ArgumentMatchers.argThat(refs -> refs.contains(PullRequestRef.of("owner", "repo", 92))), eq("me"));
    }

    @Test
    void aCardLeftUnreadWhenTheAppClosesIsReadAfterARestart()
    {
        Map<String, String> settings = new HashMap<>();
        when(syncSettings.get(anyString())).thenAnswer(invocation -> Optional.ofNullable(settings.get(invocation.<String>getArgument(0))));
        doAnswer(invocation -> settings.put(invocation.getArgument(0), invocation.getArgument(1))).when(syncSettings).put(anyString(), anyString());
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        AtomicReference<PullRequest> row = new AtomicReference<>(storedPullRequest(pullRequest().withOrigin(PullRequest.Origin.OTHER)));
        AtomicReference<Instant> now = new AtomicReference<>(REVIEWED_AT);
        when(store.findAttentionCandidates()).thenAnswer(ignored -> ImmutableList.of(row.get()));
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(), Optional.empty()));
        when(store.findByHostingRepository(20, 7)).thenAnswer(ignored -> Optional.of(row.get()));

        // A card nobody touched is taken as read, before and after a restart.
        service = serviceAt(now);
        service.syncAttentionSummaries();
        service.close();
        service = serviceAt(now);
        service.syncAttentionSummaries();
        verifyNoInteractions(summaries);

        // Its new activity is saved, but the app closes on the read of its card.
        row.set(storedPullRequest(pullRequest("open", REVIEWED_AT.plusSeconds(60), null).withOrigin(PullRequest.Origin.OTHER)));
        writeVersion.written("pull_requests");
        when(summaries.fetchCardSummaries("pat", ImmutableList.of(ref), "me")).thenThrow(new ResourceAccessException("Request was interrupted"));
        service.syncAttentionSummaries();
        service.close();
        service = serviceAt(now);
        service.syncAttentionSummaries();
        verify(summaries, times(2)).fetchCardSummaries("pat", ImmutableList.of(ref), "me");
    }

    @Test
    void dashboardDiscoversEveryPageWithoutWarmingDetails()
    {
        service = spy(service);
        List<FetchedPullRequest> rows = IntStream.rangeClosed(1, 120).mapToObj(TestPullRequestService::pullRequestNumber).toList();
        when(gitHub.searchPullRequests(eq("pat"), anyString(), any(), eq(100))).thenAnswer(invocation -> {
            String query = invocation.getArgument(1);
            Optional<String> after = invocation.getArgument(2);
            if (!query.equals("is:pr is:open author:@me is:public")) {
                return new DiscoveryPage(ImmutableList.of(), Optional.empty());
            }
            return new DiscoveryPage(after.isEmpty() ? rows.subList(0, 100) : rows.subList(100, 120), after.isEmpty() ? Optional.of("next") : Optional.empty());
        });

        service.discoverAccountPullRequests();

        ArgumentCaptor<List<FetchedPullRequest>> saved = ArgumentCaptor.forClass(List.class);
        verify(requests, times(120)).saveSummaries(eq(session), eq(20L), saved.capture());
        assertThat(saved.getAllValues().stream().flatMap(List::stream)).containsExactlyElementsOf(rows);
        verify(store, times(120)).setDashboardVisible(10L, 12L, true);
        verify(store).findDashboardVisibleIds(10L);
        ArgumentCaptor<List<PullRequestRef>> summarized = ArgumentCaptor.forClass(List.class);
        verify(summaries, times(24)).fetchSummaries(eq("pat"), summarized.capture(), eq("me"));
        assertThat(summarized.getAllValues()).allSatisfy(batch -> assertThat(batch).hasSize(5));
        assertThat(summarized.getAllValues().stream().flatMap(List::stream)).hasSize(120);
        verify(gitHub).searchPullRequests("pat", "is:pr is:open author:@me is:public", Optional.of("next"), 100);
        verify(gitHub, times(5)).searchPullRequests(eq("pat"), anyString(), any(), eq(100));
        verifyNoMoreInteractions(gitHub);
        verifyNoInteractions(detailStore, diffStore, actions, accounts, metadata);
    }

    @Test
    void dashboardSearchesRestAsLongAsEachPageTook()
    {
        when(gitHub.searchPullRequests(eq("pat"), anyString(), any(), eq(100))).thenAnswer(invocation -> {
            Thread.sleep(50);
            return new DiscoveryPage(ImmutableList.of(), Optional.empty());
        });
        long started = System.nanoTime();

        service.discoverAccountPullRequests();

        // Four searches of 50 ms, each followed by a rest as long.
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isGreaterThanOrEqualTo(Duration.ofMillis(400));
        verify(gitHub, times(4)).searchPullRequests(eq("pat"), anyString(), any(), eq(100));
    }

    @Test
    void involvementFindsTheViewersOwnClosedRequestsAsAuthored()
    {
        FetchedPullRequest closed = new FetchedPullRequest(30L, "owner/repo", 30, "Title", "me", "https://github.com/owner/repo/pull/30", REVIEWED_AT, REVIEWED_AT,
                PullRequest.Origin.OTHER, ImmutableList.of(), ImmutableMap.of(), false, "closed", REVIEWED_AT, null, ImmutableList.of(), null, null, null);
        when(gitHub.searchPullRequests(eq("pat"), anyString(), any(), eq(100))).thenAnswer(invocation -> new DiscoveryPage(
                invocation.<String>getArgument(1).contains("involves:") ? ImmutableList.of(closed) : ImmutableList.of(), Optional.empty()));

        service.discoverAccountPullRequests();

        verify(requests).saveSummaries(session, 20, ImmutableList.of(closed.withOrigin(PullRequest.Origin.AUTHORED)));
    }

    @Test
    void discoveryLimitFailureRetainsObservedRowsWithoutClaimingACompleteSweep()
    {
        when(gitHub.searchPullRequests(eq("pat"), eq("is:pr is:open author:@me is:public"), any(), eq(100)))
                .thenReturn(new DiscoveryPage(ImmutableList.of(pullRequest()), Optional.of("next")));

        assertThatThrownBy(service::discoverAccountPullRequests).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("search result limit");

        verify(gitHub, times(10)).searchPullRequests(eq("pat"), eq("is:pr is:open author:@me is:public"), any(), eq(100));
        verify(requests).saveSummaries(session, 20, ImmutableList.of(pullRequest()));
        verify(store).setDashboardVisible(10L, 12L, true);
        // Only a complete pass hides what it no longer finds.
        verify(store, never()).findDashboardVisibleIds(anyLong());
        verify(store, never()).setDashboardVisible(anyLong(), anyLong(), eq(false));
        verifyNoInteractions(summaries, detailStore, diffStore, actions, accounts);
    }

    @Test
    void recentDiscoveryAtTheSearchLimitKeepsItsRowsAndMovesItsCheckpoint()
    {
        when(gitHub.searchPullRequests(eq("pat"), anyString(), any(), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(pullRequest()), Optional.of("next")));

        service.syncAttentionSummaries();

        verify(gitHub, times(10)).searchPullRequests(eq("pat"), anyString(), any(), eq(100));
        // A checkpoint held at the limit would make this query fail the same way every turn.
        verify(syncSettings).put(ArgumentMatchers.startsWith("hosting.discovery."), anyString());
    }

    @ParameterizedTest
    @ValueSource(ints = {502, 504})
    void failedMiddleCardBatchKeepsEarlierAndLaterSummariesWithoutRetrying(int upstreamStatus)
    {
        service = spy(service);
        List<FetchedPullRequest> rows = IntStream.rangeClosed(1, 31).mapToObj(TestPullRequestService::pullRequestNumber).collect(toImmutableList());
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenAnswer(invocation ->
                new DiscoveryPage(invocation.getArgument(1).equals("is:pr is:open author:@me is:public") ? rows : ImmutableList.of(), Optional.empty()));
        when(summaries.fetchSummaries(eq("pat"), anyList(), eq("me"))).thenAnswer(invocation -> {
            List<PullRequestRef> batch = invocation.getArgument(1);
            if (batch.getFirst().number() == 6) {
                throw new ResponseStatusException(HttpStatus.valueOf(upstreamStatus), "GitHub API request failed with status " + upstreamStatus + ".");
            }
            return batch.stream().map(ref -> summary(rows.get(ref.number() - 1), PullRequestDetail.CiStatus.PASSING, "summary-" + ref.number()))
                    .collect(toImmutableList());
        });

        service.discoverAccountPullRequests();

        ArgumentCaptor<List<FetchedPullRequest>> savedPages = ArgumentCaptor.forClass(List.class);
        verify(requests, times(57)).saveSummaries(eq(session), eq(20L), savedPages.capture());
        List<FetchedPullRequest> saved = savedPages.getAllValues().stream().flatMap(List::stream).collect(toImmutableList());
        assertThat(saved.subList(0, 31)).containsExactlyElementsOf(rows);
        assertThat(saved.subList(31, 57)).containsExactlyElementsOf(rows.stream().filter(row -> row.number() < 6 || row.number() > 10).collect(toImmutableList()));
        // Discovery shows each request once; card summaries leave the dashboard alone.
        verify(store, times(31)).setDashboardVisible(10L, 12L, true);
        ArgumentCaptor<List<PullRequestRef>> summarized = ArgumentCaptor.forClass(List.class);
        verify(summaries, times(7)).fetchSummaries(eq("pat"), summarized.capture(), eq("me"));
        assertThat(summarized.getAllValues()).extracting(List::size).containsExactly(5, 5, 5, 5, 5, 5, 1);
        assertThat(summarized.getAllValues().stream().flatMap(List::stream).map(PullRequestRef::number))
                .containsExactlyElementsOf(IntStream.rangeClosed(1, 31).boxed().collect(toImmutableList()));
        verifyNoMoreInteractions(summaries);
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403, 429})
    void rejectedCardBatchStopsFurtherRequestsAndWarmingButRetainsDiscovery(int status)
    {
        service = spy(service);
        List<FetchedPullRequest> rows = IntStream.rangeClosed(1, 6).mapToObj(TestPullRequestService::pullRequestNumber).collect(toImmutableList());
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenAnswer(invocation ->
                new DiscoveryPage(invocation.getArgument(1).equals("is:pr is:open author:@me is:public") ? rows : ImmutableList.of(), Optional.empty()));
        List<PullRequestRef> firstBatch = rows.subList(0, 5).stream().map(row -> PullRequestRef.of("owner", "repo", row.number())).collect(toImmutableList());
        ResponseStatusException failure = new ResponseStatusException(HttpStatus.valueOf(status), "GitHub rejected the request");
        when(summaries.fetchSummaries("pat", firstBatch, "me")).thenThrow(failure);

        assertThatThrownBy(service::discoverAccountPullRequests).isSameAs(failure);

        verify(store).findDashboardVisibleIds(10L);
        ArgumentCaptor<List<FetchedPullRequest>> saved = ArgumentCaptor.forClass(List.class);
        verify(requests, times(6)).saveSummaries(eq(session), eq(20L), saved.capture());
        assertThat(saved.getAllValues().stream().flatMap(List::stream)).containsExactlyElementsOf(rows);
        verify(store, times(6)).setDashboardVisible(10L, 12L, true);
        verify(summaries).fetchSummaries("pat", firstBatch, "me");
        verifyNoMoreInteractions(summaries);
        verifyNoInteractions(detailStore, diffStore, actions, accounts, metadata);
    }

    @Test
    void fullDetailWarmingUsesTenMinuteGroupsAndContinuesAfterAnUpstreamFailure()
    {
        service = spy(service);
        List<PullRequest> rows = IntStream.rangeClosed(1, 4).mapToObj(number -> storedPullRequest(pullRequestNumber(number))).toList();
        when(store.findAttentionCandidates()).thenReturn(rows);
        doReturn(null).when(service).refreshPullRequestDetailFromRemote(anyString(), anyInt(), eq(Duration.ofMinutes(10)));
        doThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub unavailable"))
                .when(service).refreshPullRequestDetailFromRemote("owner/repo", 3, Duration.ofMinutes(10));

        service.warmRecentDetails(10);

        var order = inOrder(service);
        for (int number = 4; number >= 1; number--) {
            order.verify(service).refreshPullRequestDetailFromRemote("owner/repo", number, Duration.ofMinutes(10));
        }
        verifyNoInteractions(gitHub, actions, accounts, diffStore);
    }

    @Test
    void fullDetailWarmingEndsAtTheReadTheClosingAppCutOff()
    {
        service = spy(service);
        when(store.findAttentionCandidates()).thenReturn(ImmutableList.of(storedPullRequest(pullRequestNumber(1)), storedPullRequest(pullRequestNumber(2))));
        doAnswer(ignored -> {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("cut off");
        }).when(service).refreshPullRequestDetailFromRemote("owner/repo", 2, Duration.ofMinutes(10));

        assertThatThrownBy(() -> service.warmRecentDetails(10)).hasMessage("cut off");

        assertThat(Thread.interrupted()).isTrue();
        verify(service, never()).refreshPullRequestDetailFromRemote("owner/repo", 1, Duration.ofMinutes(10));
    }

    @Test
    void fullDetailWarmingRetriesOnlyThePartialDiscussionGroup()
    {
        StoredPrDetail partial = new StoredPrDetail(raw(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(StoredPrDetail.COMMENTS), false);
        cacheDetail(partial, freshTimes());
        when(store.findAttentionCandidates()).thenReturn(ImmutableList.of(storedPullRequest()));

        service.warmRecentDetails(10);

        verify(gitHub).fetchPrIssueComments("pat", PullRequestRef.of("owner", "repo", 7));
        verify(requests, never()).refresh(any(), anyLong(), anyInt(), anyBoolean());
        verify(detailStore).saveDiscussion(eq(12L), any(), eq(pullRequest().updatedAt()));
    }

    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {"null,unknown,0", "null,draft,0", "true,unknown,0", "true,blocked,1", "null,null,1"})
    void backgroundSummaryWaitsWhileGitHubWorksOutMergeability(Boolean mergeable, String mergeableState, int writes)
    {
        FetchedPullRequest fetched = pullRequest("open", REVIEWED_AT.plusSeconds(60), null, mergeable, mergeableState);
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(fetched), Optional.empty()));
        when(summaries.fetchSummaries("pat", ImmutableList.of(ref), "me")).thenReturn(ImmutableList.of(summary(fetched, PullRequestDetail.CiStatus.PASSING, "v1")));
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest(fetched)));

        service.discoverAccountPullRequests();

        verify(summaries).fetchSummaries("pat", ImmutableList.of(ref), "me");
        verify(store, times(writes)).updateEnrichment(eq(12L), any(), any(), anyInt(), anyInt(), anyInt(), any(), any(), any(), any(), anyList(), any(), any(), any(), any());
    }

    @Test
    void backgroundSummaryWaitingForMergeabilityIsReadAgainNextTurn()
    {
        FetchedPullRequest pending = pullRequest("open", REVIEWED_AT.plusSeconds(60), null, null, "unknown");
        FetchedPullRequest known = pullRequest("open", REVIEWED_AT.plusSeconds(60), null, true, "blocked");
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(pending), Optional.empty()));
        when(summaries.fetchSummaries("pat", ImmutableList.of(ref), "me")).thenReturn(
                ImmutableList.of(summary(pending, PullRequestDetail.CiStatus.PASSING, "v1")),
                ImmutableList.of(summary(known, PullRequestDetail.CiStatus.PASSING, "v2")));
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest(pending)));

        // Moments apart: a summary of one's own pull request that was read and stamped waits a minute for its next read.
        service.discoverAccountPullRequests();
        service.discoverAccountPullRequests();

        verify(summaries, times(2)).fetchSummaries("pat", ImmutableList.of(ref), "me");
        verify(store).updateEnrichment(eq(12L), any(), any(), anyInt(), anyInt(), anyInt(), eq(true), eq("blocked"), any(), any(), anyList(), any(), any(), any(),
                eq(ImmutableMap.of("summary", "v2")));
    }

    @ParameterizedTest
    @CsvSource({"APPROVED,false", "COMMENTED,true", "CHANGES_REQUESTED,true"})
    void backgroundSummaryKeepsApprovalWhenTheHeadChanges(HandledAction action, boolean needsReview)
    {
        service = spy(service);
        FetchedPullRequest fetched = pullRequest("open", REVIEWED_AT.plusSeconds(60), null);
        PullRequest row = storedPullRequest(fetched);
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        PullRequestCardSummary summary = summary(fetched, PullRequestDetail.CiStatus.FAILING, "checks-v2");
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(fetched), Optional.empty()));
        when(summaries.fetchSummaries("pat", ImmutableList.of(ref), "me")).thenReturn(ImmutableList.of(summary));
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(row));
        PrViewState reviewed = new PrViewState(row.id(), REVIEWED_AT, REVIEWED_AT, action, "previous-head");
        when(viewStateStore.findByPrIds(ImmutableSet.of(row.id()))).thenReturn(ImmutableMap.of(row.id(), reviewed));

        service.discoverAccountPullRequests();

        verify(store).updateEnrichment(eq(row.id()), eq(fetched.updatedAt()), eq(Optional.of(PullRequestDetail.CiStatus.FAILING)), eq(4), eq(2), eq(1),
                isNull(), isNull(), any(Instant.class), eq("feature"), eq(ImmutableList.of()), eq(row.origin()), eq(Optional.empty()), eq(Optional.of("APPROVED")),
                eq(ImmutableMap.of("summary", "checks-v2")));
        verify(viewStateStore, times(needsReview ? 1 : 0)).markNeedsReview(row.id());
        verify(summaries).fetchSummaries("pat", ImmutableList.of(ref), "me");
        verifyNoMoreInteractions(summaries);
        verifyNoInteractions(detailStore, diffStore, actions, accounts, metadata);
    }

    @Test
    void backgroundSummaryReconcilesANewerViewerReviewBeforeCheckingForAnotherReview()
    {
        service = spy(service);
        PullRequest row = storedPullRequest();
        Instant reviewedAt = REVIEWED_AT.plusSeconds(60);
        PullRequestCardSummary summary = new PullRequestCardSummary(pullRequest(), PullRequestDetail.CiStatus.PASSING, 4, 2, 1, "head",
                Optional.of(REVIEWED_AT), Optional.of("APPROVED"),
                Optional.of(new PrReviewState(1L, "me", null, false, "APPROVED", reviewedAt, null, null, "head")), Optional.empty(), "review-v2", REVIEWED_AT, Optional.empty());
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(pullRequest()), Optional.empty()));
        when(summaries.fetchSummaries("pat", ImmutableList.of(PullRequestRef.of("owner", "repo", 7)), "me")).thenReturn(ImmutableList.of(summary));
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(row));
        PrViewState previous = new PrViewState(row.id(), REVIEWED_AT, REVIEWED_AT, HandledAction.APPROVED, "old-head");
        PrViewState updated = new PrViewState(row.id(), REVIEWED_AT, reviewedAt, HandledAction.APPROVED, "head");
        when(viewStateStore.findByPrIds(ImmutableSet.of(row.id()))).thenReturn(ImmutableMap.of(row.id(), previous), ImmutableMap.of(row.id(), updated));

        service.discoverAccountPullRequests();

        verify(viewStateStore).markReviewed(row.id(), HandledAction.APPROVED, "head", reviewedAt);
        verify(viewStateStore, never()).markNeedsReview(row.id());
        verifyNoInteractions(detailStore, diffStore, actions, accounts, metadata);
    }

    @Test
    void backgroundSummaryLeavesARecordedReviewClearedOnceItNeedsReviewAgain()
    {
        service = spy(service);
        PullRequest row = storedPullRequest();
        PullRequestCardSummary summary = new PullRequestCardSummary(pullRequest(), PullRequestDetail.CiStatus.PASSING, 4, 2, 1, "head",
                Optional.of(REVIEWED_AT), Optional.empty(),
                Optional.of(new PrReviewState(1L, "me", null, false, "COMMENTED", REVIEWED_AT, null, null, "previous-head")), Optional.empty(), "review-v2", REVIEWED_AT,
                Optional.empty());
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(pullRequest()), Optional.empty()));
        when(summaries.fetchSummaries("pat", ImmutableList.of(PullRequestRef.of("owner", "repo", 7)), "me")).thenReturn(ImmutableList.of(summary));
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(row));
        PrViewState cleared = new PrViewState(row.id(), REVIEWED_AT, REVIEWED_AT, null, "previous-head");
        when(viewStateStore.findByPrIds(ImmutableSet.of(row.id()))).thenReturn(ImmutableMap.of(row.id(), cleared));

        service.discoverAccountPullRequests();

        // Re-applying the recorded review would be cleared again at once, two writes a refresh that each rebuild the attention list.
        verify(viewStateStore, never()).markReviewed(anyLong(), any(), any(), any());
        verify(viewStateStore, never()).markNeedsReview(row.id());
    }

    @ParameterizedTest
    @CsvSource({"APPROVED,true", "APPROVED,false", "COMMENTED,true", "COMMENTED,false", "CHANGES_REQUESTED,true", "CHANGES_REQUESTED,false"})
    void backgroundSummaryKeepsApprovalWhenTheAuthorReplies(HandledAction action, boolean authorReplied)
    {
        service = spy(service);
        FetchedPullRequest fetched = pullRequest("open", REVIEWED_AT.plusSeconds(60), null).withViewerOrigin("me");
        PullRequest row = storedPullRequest(fetched);
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        PullRequestCardSummary summary = summary(fetched, PullRequestDetail.CiStatus.PASSING, "reply-v2");
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(fetched), Optional.empty()));
        when(summaries.fetchCardSummaries("pat", ImmutableList.of(ref), "me")).thenReturn(ImmutableList.of(summary));
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(row));
        PrViewState reviewed = new PrViewState(row.id(), REVIEWED_AT, REVIEWED_AT, action, "head");
        when(viewStateStore.findByPrIds(ImmutableSet.of(row.id()))).thenReturn(ImmutableMap.of(row.id(), reviewed));
        if (action != HandledAction.APPROVED) {
            when(summaries.hasAuthorReplyAfter("pat", ref, "me", "alice", REVIEWED_AT, "reply-v2")).thenReturn(authorReplied);
        }

        service.discoverAccountPullRequests();

        verify(summaries, times(action == HandledAction.APPROVED ? 0 : 1)).hasAuthorReplyAfter("pat", ref, "me", "alice", REVIEWED_AT, "reply-v2");
        verify(viewStateStore, times(action != HandledAction.APPROVED && authorReplied ? 1 : 0)).markNeedsReview(row.id());
        verify(store).updateEnrichment(row.id(), fetched.updatedAt(), Optional.of(PullRequestDetail.CiStatus.PASSING), 4, 2, 1,
                null, null, REVIEWED_AT, "feature", ImmutableList.of(), row.origin(), Optional.empty(), Optional.of("APPROVED"),
                ImmutableMap.of("summary", "reply-v2"));
        verifyNoInteractions(detailStore, diffStore, actions, accounts, metadata);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void backgroundSummaryReopensApprovalWhenRequestedAgainOrDismissed(boolean requestedAgain)
    {
        PullRequest row = storedPullRequest();
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        Instant changedAt = REVIEWED_AT.plusSeconds(60);
        PullRequestCardSummary summary = new PullRequestCardSummary(pullRequest(), PullRequestDetail.CiStatus.PASSING, 4, 2, 1, "head",
                Optional.of(REVIEWED_AT), Optional.empty(),
                requestedAgain ? Optional.empty() : Optional.of(new PrReviewState(1L, "me", null, false, "DISMISSED", changedAt, null, null, "head")),
                requestedAgain ? Optional.of(changedAt) : Optional.empty(), "review-v2", changedAt, Optional.empty());
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(pullRequest()), Optional.empty()));
        when(summaries.fetchSummaries("pat", ImmutableList.of(ref), "me")).thenReturn(ImmutableList.of(summary));
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(row));
        PrViewState reviewed = new PrViewState(row.id(), REVIEWED_AT, REVIEWED_AT, HandledAction.APPROVED, "head");
        when(viewStateStore.findByPrIds(ImmutableSet.of(row.id()))).thenReturn(ImmutableMap.of(row.id(), reviewed));

        service.discoverAccountPullRequests();

        verify(viewStateStore).markNeedsReview(row.id());
    }

    @Test
    void incrementalDiscoveryReadsEveryPageAndCommitsOnlyCompleteQueries()
    {
        List<FetchedPullRequest> rows = IntStream.rangeClosed(1, 120).mapToObj(TestPullRequestService::pullRequestNumber).toList();
        when(gitHub.searchPullRequests(eq("pat"), anyString(), any(), eq(100))).thenAnswer(invocation -> {
            if (!invocation.<String>getArgument(1).startsWith("is:pr review-requested:@me is:public updated:>=")) {
                return new DiscoveryPage(ImmutableList.of(), Optional.empty());
            }
            Optional<String> after = invocation.getArgument(2);
            return new DiscoveryPage(after.isEmpty() ? rows.subList(0, 100) : rows.subList(100, 120), after.isEmpty() ? Optional.of("next") : Optional.empty());
        });
        service.syncAttentionSummaries();
        verify(requests, times(120)).saveSummaries(eq(session), eq(20L), anyList());
        verify(store, times(120)).setDashboardVisible(10L, 12L, true);
        verify(syncSettings).put(anyString(), anyString());
        verify(gitHub, times(2)).searchPullRequests(eq("pat"), anyString(), any(), eq(100));
        verifyNoInteractions(detailStore, diffStore, actions);
    }

    @Test
    void failedIncrementalPageKeepsItsCheckpointAndEarlierRows()
    {
        when(gitHub.searchPullRequests(eq("pat"), anyString(), any(), eq(100))).thenAnswer(invocation -> {
            if (!invocation.<String>getArgument(1).startsWith("is:pr review-requested:@me is:public updated:>=")) {
                return new DiscoveryPage(ImmutableList.of(), Optional.empty());
            }
            if (invocation.<Optional<String>>getArgument(2).isPresent()) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Page unavailable");
            }
            return new DiscoveryPage(ImmutableList.of(pullRequest()), Optional.of("next"));
        });
        service.syncAttentionSummaries();
        verify(requests).saveSummaries(session, 20, ImmutableList.of(pullRequest().withOrigin(PullRequest.Origin.REVIEW_REQUESTED)));
        verify(store).setDashboardVisible(10L, 12L, true);
        verify(syncSettings, never()).put(anyString(), anyString());

        // The failed query used its turn; the next tick moves on instead of retrying it first.
        service.syncAttentionSummaries();
        verify(syncSettings).put(anyString(), anyString());
        verify(gitHub, times(2)).searchPullRequests(eq("pat"), startsWith("is:pr review-requested:@me is:public updated:>="), any(), eq(100));
        verifyNoInteractions(detailStore, diffStore, actions);
    }

    @Test
    void readsARequestThroughTheConnectedAccountThatRouteNames()
    {
        HostingInstance gitlab = new HostingInstance(2, GITLAB, URI.create("https://gitlab.example.com"), URI.create("https://gitlab.example.com/api/v4"));
        HostingReadSession gitlabSession = new HostingReadSession(11, "hosting-account", new HostingAccess(gitlab, "gitlab-token"));
        HostingRepository project = new HostingRepository(21, 2, "500", "group/project", URI.create("https://gitlab.example.com/group/project"),
                URI.create("https://gitlab.example.com/group/project.git"), Optional.empty(), Optional.of("main"));
        when(connections.readSession(11)).thenReturn(gitlabSession);
        when(connections.account(gitlabSession)).thenReturn(new HostingAccount(11, 2, "200", "me"));
        when(connections.findRepository(gitlabSession, "group/project")).thenReturn(Optional.of(project));

        PullRequestRead route = service.prepareRead(PullRequestRoute.account(11), "group/project", 4);

        assertThat(route.target()).isEqualTo(new HostingTarget(gitlabSession.access(), project));
        assertThat(route.number()).isEqualTo(4);
        assertThat(route.login()).isEqualTo("me");
        verify(credentialService, never()).captureHostingRead();
    }

    @Test
    void readsAGitHubRequestThroughTheConnectedAccountThatRouteNames()
    {
        HostingInstance github = new HostingInstance(1, GITHUB, URI.create("https://github.com"), URI.create("https://api.github.com"));
        HostingReadSession other = new HostingReadSession(12, "hosting-account", new HostingAccess(github, "other-token"));
        when(connections.readSession(12)).thenReturn(other);
        when(connections.account(other)).thenReturn(new HostingAccount(12, 1, "300", "other"));
        when(connections.findRepository(other, "owner/repo")).thenReturn(Optional.of(hostingRepository("owner/repo")));

        PullRequestRead route = service.prepareRead(PullRequestRoute.account(12), "owner/repo", 7);

        assertThat(route.target()).isEqualTo(new HostingTarget(other.access(), hostingRepository("owner/repo")));
        assertThat(route.login()).isEqualTo("other");
        verify(credentialService, never()).captureHostingRead();
    }

    @Test
    void readsAStoredRequestWithoutARouteThroughTheAccountThatReadsItWhenThereIsNoDesktopSignIn()
    {
        HostingInstance gitlab = new HostingInstance(2, GITLAB, URI.create("https://gitlab.example.com"), URI.create("https://gitlab.example.com/api/v4"));
        HostingReadSession gitlabSession = new HostingReadSession(11, "hosting-account", new HostingAccess(gitlab, "gitlab-token"));
        HostingRepository project = new HostingRepository(21, 2, "500", "group/project", URI.create("https://gitlab.example.com/group/project"),
                URI.create("https://gitlab.example.com/group/project.git"), Optional.empty(), Optional.of("main"));
        when(credentialService.isGitHubAccountConfigured()).thenReturn(false);
        when(connections.connections()).thenReturn(ImmutableList.of(connection(new HostingAccount(11, 2, "200", "me"), gitlab, true)));
        when(store.findIdByRepoAndNumber("group/project", 4)).thenReturn(Optional.of(5L));
        PullRequest row = rowWithId(5);
        when(row.repo()).thenReturn("group/project");
        when(row.number()).thenReturn(4);
        when(store.findById(5L)).thenReturn(Optional.of(row));
        when(requests.readingAccounts(ImmutableSet.of(5L))).thenReturn(ImmutableMap.of(5L, ImmutableSet.of(11L)));
        when(connections.readSession(11)).thenReturn(gitlabSession);
        when(connections.account(gitlabSession)).thenReturn(new HostingAccount(11, 2, "200", "me"));
        when(connections.findRepository(gitlabSession, "group/project")).thenReturn(Optional.of(project));

        PullRequestRead route = service.prepareRead("group/project", 4);

        assertThat(route.target()).isEqualTo(new HostingTarget(gitlabSession.access(), project));
        assertThat(route.login()).isEqualTo("me");
        assertThat(service.attentionRead(row)).isEqualTo(route);
        verify(credentialService, never()).captureHostingRead();
    }

    @Test
    void readsAStoredRequestWithoutARouteThroughTheDesktopSignInWhenItReadsIt()
    {
        when(store.findIdByRepoAndNumber("owner/repo", 7)).thenReturn(Optional.of(5L));
        when(requests.readingAccounts(ImmutableSet.of(5L))).thenReturn(ImmutableMap.of(5L, ImmutableSet.of(10L)));

        PullRequestRead route = service.prepareRead("owner/repo", 7);

        assertThat(route.target()).isEqualTo(new HostingTarget(session.access(), hostingRepository("owner/repo")));
        verify(store, never()).findById(5L);
    }

    @Test
    void routesAttentionRowsInOneWorkspaceLookupWithoutReadingAccounts()
    {
        Workspace watched = workspace("watched");
        Workspace alone = workspace("alone");
        when(workspaces.findByHostingRepositoryIds(ImmutableSet.of(30L, 31L))).thenReturn(ImmutableMap.of(30L, watched, 31L, alone));
        when(store.findHostingIdentities(ImmutableSet.of(1L, 2L, 3L))).thenReturn(ImmutableMap.of(
                1L, new HostingPullRequest(1, 30, 1), 2L, new HostingPullRequest(2, 31, 2), 3L, new HostingPullRequest(3, 30, 3)));

        assertThat(service.attentionRoutes(ImmutableList.of(rowWithId(1), rowWithId(2), rowWithId(3)))).containsExactlyInAnyOrderEntriesOf(ImmutableMap.of(
                1L, PullRequestRoute.of("watched", null), 2L, PullRequestRoute.of("alone", null), 3L, PullRequestRoute.of("watched", null)));
        verify(workspaces).findByHostingRepositoryIds(ImmutableSet.of(30L, 31L));
        verifyNoMoreInteractions(workspaces);
        verifyNoInteractions(connections, requests);
        verify(store, never()).findHostingIdentity(anyLong());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void discoversEveryOtherConnectedAccountIntoItsOwnRowsAndReportsAFailureAfterTheOthers(boolean credentialFailure)
    {
        HostingInstance gitlab = new HostingInstance(2, GITLAB, URI.create("https://gitlab.example.com"), URI.create("https://gitlab.example.com/api/v4"));
        HostingInstance github = new HostingInstance(1, GITHUB, URI.create("https://github.com"), URI.create("https://api.github.com"));
        HostingReadSession gitlabSession = new HostingReadSession(11, "hosting-account", new HostingAccess(gitlab, "gitlab-token"));
        HostingReadSession githubSession = new HostingReadSession(12, "other-account", new HostingAccess(github, "other-token"));
        HostingAccount account = new HostingAccount(11, 2, "200", "me");
        // The desktop sign-in is also a connected account; it discovers once.
        when(connections.connections()).thenReturn(ImmutableList.of(connection(new HostingAccount(10, 1, "100", "me"), github, true),
                connection(account, gitlab, true), connection(new HostingAccount(12, 1, "300", "other"), github, true)));
        when(connections.readSession(11)).thenReturn(gitlabSession);
        when(connections.account(gitlabSession)).thenReturn(account);
        when(connections.readSession(12)).thenReturn(githubSession);
        when(connections.account(githubSession)).thenReturn(new HostingAccount(12, 1, "300", "other"));
        when(gitHub.searchPullRequests(eq("other-token"), anyString(), eq(Optional.empty()), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(), Optional.empty()));
        FetchedPullRequest merge = new FetchedPullRequest(400L, "group/project", 4, "Title", "me", "https://gitlab.example.com/group/project/-/merge_requests/4",
                Instant.parse("2026-08-20T00:00:00Z"), Instant.parse("2026-08-21T00:00:00Z"), PullRequest.Origin.OTHER, ImmutableList.of(), ImmutableMap.of(),
                false, "open", null, null, ImmutableList.of(), null, null, "feature");
        PullRequestDiscovery gitlabDiscovery = mock(PullRequestDiscovery.class);
        when(gitlabDiscovery.find(eq(gitlabSession.access()), any(), eq(Optional.empty()), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(merge), Optional.empty()));
        when(gitlabDiscovery.summaryBatchSize()).thenReturn(5);
        HostingRepository project = new HostingRepository(21, 2, "500", "group/project", URI.create("https://gitlab.example.com/group/project"),
                URI.create("https://gitlab.example.com/group/project.git"), Optional.empty(), Optional.of("main"));
        when(connections.findRepository(gitlabSession, "group/project")).thenReturn(Optional.of(project));
        when(store.findByHostingRepository(21, 4)).thenReturn(Optional.of(storedPullRequest(merge)));
        when(store.findDashboardVisibleIds(11L)).thenReturn(ImmutableSet.of(99L));
        integrations = integrations(pullRequests(GITHUB, contents, new GitHubPullRequestWriter(gitHub, writes, actions, accounts, Clock.systemUTC()), discovery),
                pullRequests(GITLAB, mock(PullRequestContentReader.class), mock(PullRequestWriter.class), gitlabDiscovery));
        service = newService(Clock.systemUTC());
        RuntimeException failure = new IllegalStateException("search failed");
        if (credentialFailure) {
            when(credentialService.captureHostingRead()).thenThrow(failure);
        }
        else {
            when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenThrow(failure);
        }

        assertThatThrownBy(service::discoverAccountPullRequests).isSameAs(failure);

        verify(requests).saveSummaries(gitlabSession, 21, ImmutableList.of(merge.withOrigin(PullRequest.Origin.AUTHORED)));
        verify(gitlabDiscovery).summaries(gitlabSession.access(), ImmutableList.of(PullRequestRef.of("group", "project", 4)), ImmutableSet.of(), "me");
        verify(connections, never()).readSession(10);
        verify(gitHub, times(4)).searchPullRequests(eq("other-token"), anyString(), eq(Optional.empty()), eq(100));
        verify(store).setDashboardVisible(11L, 12L, true);
        // Only the account that discovered a stale request hides its own mark.
        verify(store).setDashboardVisible(11L, 99L, false);
    }

    @Test
    void routesOtherAttentionRowsThroughTheFirstConnectedAccountThatReadsThemElseTheDesktop()
    {
        HostingInstance gitlab = new HostingInstance(2, GITLAB, URI.create("https://gitlab.example.com"), URI.create("https://gitlab.example.com/api/v4"));
        HostingInstance github = new HostingInstance(1, GITHUB, URI.create("https://github.com"), URI.create("https://api.github.com"));
        when(connections.connections()).thenReturn(ImmutableList.of(connection(new HostingAccount(11, 2, "200", "me"), gitlab, true),
                connection(new HostingAccount(12, 1, "300", "other"), github, true),
                connection(new HostingAccount(13, 1, "400", "gone"), github, false)));
        when(requests.readingAccounts(ImmutableSet.of(1L, 2L, 3L)))
                .thenReturn(ImmutableMap.of(1L, ImmutableSet.of(12L, 11L), 2L, ImmutableSet.of(12L), 3L, ImmutableSet.of(9L, 13L)));
        when(store.findHostingIdentities(ImmutableSet.of(1L, 2L, 3L))).thenReturn(ImmutableMap.of(1L, new HostingPullRequest(101, 30, 1)));

        assertThat(service.attentionRoutes(ImmutableList.of(rowWithId(1), rowWithId(2), rowWithId(3)))).containsExactlyInAnyOrderEntriesOf(ImmutableMap.of(
                1L, PullRequestRoute.account(11), 2L, PullRequestRoute.account(12), 3L, PullRequestRoute.of(null, null)));
    }

    @Test
    void eachAttentionTickSearchesOneQueryInTurnFromItsOwnCheckpoint()
    {
        Instant completed = Instant.now().minus(Duration.ofMinutes(10)).truncatedTo(ChronoUnit.SECONDS);
        when(syncSettings.get(anyString())).thenReturn(Optional.of(completed.toString()));
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(), Optional.empty()));

        for (int tick = 0; tick < 5; tick++) {
            service.syncAttentionSummaries();
        }

        ArgumentCaptor<String> queries = ArgumentCaptor.forClass(String.class);
        verify(gitHub, times(5)).searchPullRequests(eq("pat"), queries.capture(), eq(Optional.empty()), eq(100));
        String since = " updated:>=" + completed.minusSeconds(300);
        assertThat(queries.getAllValues()).containsExactly(
                "is:pr review-requested:@me is:public" + since, "is:pr reviewed-by:@me is:public" + since, "is:pr involves:@me is:public" + since,
                "is:pr review-requested:@me is:public" + since, "is:pr reviewed-by:@me is:public" + since);
    }

    @Test
    void aSummaryBehindTheNotificationMarkerRetriesUntilDiscussionCatchesUp()
    {
        FetchedPullRequest fetched = pullRequest();
        PullRequest row = storedPullRequest(fetched);
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        PullRequestCardSummary stale = summary(fetched, PullRequestDetail.CiStatus.PASSING, "old-discussion");
        Instant notificationAt = fetched.updatedAt().plusSeconds(60);
        PullRequestCardSummary caughtUp = new PullRequestCardSummary(fetched, stale.ciStatus(), 4, 2, 1, "head", stale.headCommittedAt(),
                stale.reviewDecision(), Optional.empty(), Optional.empty(), "new-discussion", notificationAt, Optional.empty());
        service = serviceAt(new AtomicReference<>(notificationAt.plusSeconds(5)));
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(), Optional.empty()));
        when(store.findAttentionCandidates()).thenReturn(ImmutableList.of(row));
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(row));
        when(store.findDiscussionActivityAt(row.id())).thenReturn(Optional.of(notificationAt));
        when(store.findDiscussionActivities(anySet())).thenReturn(ImmutableMap.of(row.id(), notificationAt));
        when(summaries.fetchSummaries("pat", ImmutableList.of(ref), "me")).thenReturn(ImmutableList.of(stale), ImmutableList.of(caughtUp));

        service.syncAttentionSummaries();
        service.syncAttentionSummaries();
        service.syncAttentionSummaries();

        verify(summaries, times(2)).fetchSummaries("pat", ImmutableList.of(ref), "me");
        verify(store).observeActivity(row.id(), Optional.empty(), notificationAt);
        verifyNoInteractions(detailStore, diffStore, actions);
    }

    @Test
    void aNotificationMarkerTheTimelineNeverReachesStopsRetryingOnceItSettles()
    {
        FetchedPullRequest fetched = pullRequest();
        PullRequest row = storedPullRequest(fetched);
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        // GitHub stamps the notification after the activity it reports, so the timeline stays behind this marker.
        Instant notificationAt = fetched.updatedAt().plusSeconds(20);
        AtomicReference<Instant> now = new AtomicReference<>(notificationAt.plusSeconds(5));
        service = serviceAt(now);
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(), Optional.empty()));
        when(store.findAttentionCandidates()).thenReturn(ImmutableList.of(row));
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(row));
        when(store.findDiscussionActivityAt(row.id())).thenReturn(Optional.of(notificationAt));
        when(store.findDiscussionActivities(anySet())).thenReturn(ImmutableMap.of(row.id(), notificationAt));
        when(summaries.fetchSummaries("pat", ImmutableList.of(ref), "me")).thenReturn(ImmutableList.of(summary(fetched, PullRequestDetail.CiStatus.PASSING, "v1")));

        service.syncAttentionSummaries();
        now.set(notificationAt.plus(Duration.ofMinutes(3)));
        service.syncAttentionSummaries();
        service.syncAttentionSummaries();

        verify(summaries, times(2)).fetchSummaries("pat", ImmutableList.of(ref), "me");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failedAuthorReplyCheckRemainsEligibleForTheNextFastPass(boolean rateLimited)
    {
        // A requested review is summarized on its own clock, also right after a restart.
        FetchedPullRequest fetched = pullRequest("open", REVIEWED_AT.plusSeconds(60), null).withOrigin(PullRequest.Origin.REVIEW_REQUESTED);
        PullRequest row = storedPullRequest(fetched);
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(), Optional.empty()));
        when(store.findAttentionCandidates()).thenReturn(ImmutableList.of(row));
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(row));
        when(summaries.fetchSummaries("pat", ImmutableList.of(ref), "me"))
                .thenReturn(ImmutableList.of(summary(fetched, PullRequestDetail.CiStatus.PASSING, "reply-v2")));
        PrViewState reviewed = new PrViewState(row.id(), REVIEWED_AT, REVIEWED_AT, HandledAction.COMMENTED, "head");
        when(viewStateStore.findByPrIds(ImmutableSet.of(row.id()))).thenReturn(ImmutableMap.of(row.id(), reviewed));
        ResponseStatusException failure = new ResponseStatusException(rateLimited ? HttpStatus.TOO_MANY_REQUESTS : HttpStatus.BAD_GATEWAY, "Reply unavailable");
        when(summaries.hasAuthorReplyAfter("pat", ref, "me", "alice", REVIEWED_AT, "reply-v2")).thenThrow(failure).thenReturn(true);

        if (rateLimited) {
            assertThatThrownBy(service::syncAttentionSummaries).isSameAs(failure);
        }
        else {
            service.syncAttentionSummaries();
        }
        service.syncAttentionSummaries();
        service.syncAttentionSummaries();

        verify(summaries, times(2)).fetchSummaries("pat", ImmutableList.of(ref), "me");
        verify(summaries, times(2)).hasAuthorReplyAfter("pat", ref, "me", "alice", REVIEWED_AT, "reply-v2");
        verify(viewStateStore).markNeedsReview(row.id());
        verifyNoInteractions(detailStore, diffStore, actions);
    }

    @Test
    void notificationsSaveCardsAndDiscussionMarkersEvenWhenSearchIsRateLimited()
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        GitHubNotificationRef notification = new GitHubNotificationRef("thread-1", ref, true, "Title", "review_requested", REVIEWED_AT, Optional.empty());
        doAnswer(invocation -> {
            invocation.<Consumer<GitHubNotificationRef>>getArgument(3).accept(notification);
            return null;
        }).when(notifications).poll(eq("pat"), eq("me"), any(), any());
        when(requests.refresh(session, 20, ref.number(), false)).thenReturn(snapshot(askingTeam(pullRequest())));
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100)))
                .thenThrow(new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Search limit reached"));

        service.syncAttentionSummaries();

        verify(requests).saveSummaries(session, 20, ImmutableList.of(askingTeam(pullRequest()).withOrigin(PullRequest.Origin.REVIEW_REQUESTED)));
        verify(store).setDashboardVisible(10L, 12L, true);
        verify(store).observeActivity(12L, Optional.empty(), REVIEWED_AT);
        verify(syncSettings, never()).put(anyString(), anyString());
        verifyNoInteractions(detailStore, diffStore, actions);
    }

    @Test
    void watchedRepositoryNotificationsDoNotSavePullRequests()
    {
        GitHubNotificationRef notification = new GitHubNotificationRef("thread-1", PullRequestRef.of("owner", "repo", 7), true,
                "Title", "subscribed", REVIEWED_AT, Optional.empty());
        doAnswer(invocation -> {
            invocation.<Consumer<GitHubNotificationRef>>getArgument(3).accept(notification);
            return null;
        }).when(notifications).poll(eq("pat"), eq("me"), any(), any());
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(), Optional.empty()));

        service.syncAttentionSummaries();

        verify(requests, never()).refresh(session, 20, 7, false);
        verify(requests, never()).saveSummaries(any(), anyLong(), anyList());
    }

    @Test
    void notificationIssuesUseTheirCardProjectionWithoutFetchingPullRequestDetails()
    {
        GitHubNotificationRef notification = new GitHubNotificationRef("issue-1", PullRequestRef.of("owner", "repo", 7), false, "Issue", "mention", REVIEWED_AT, Optional.empty());
        doAnswer(invocation -> {
            invocation.<Consumer<GitHubNotificationRef>>getArgument(3).accept(notification);
            return null;
        }).when(notifications).poll(eq("pat"), eq("me"), any(), any());
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(), Optional.empty()));
        service.syncAttentionSummaries();
        verify(issues).refreshNotifiedIssue(20, 7);
        verifyNoInteractions(detailStore, diffStore, actions);
    }

    @Test
    void activityFingerprintDetectsIndividualCheckChangesEvenWithSameAggregateAndUpdateTime()
    {
        PrCheckRunState first = new PrCheckRunState(1L, "one", "completed", "failure", null, "check_run", null, null);
        PrCheckRunState second = new PrCheckRunState(2L, "two", "completed", "success", null, "check_run", null, null);
        StoredPrDetail baseline = new StoredPrDetail(raw(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(first, second), ImmutableList.of(), false);
        StoredPrDetail reordered = new StoredPrDetail(raw(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(second, first), ImmutableList.of(), false);
        StoredPrDetail changed = new StoredPrDetail(raw(), ImmutableList.of(), ImmutableList.of(),
                ImmutableList.of(first, new PrCheckRunState(2L, "two", "completed", "failure", null, "check_run", null, null)), ImmutableList.of(), false);
        assertThat(PullRequestAttention.activityFingerprints(reordered)).isEqualTo(PullRequestAttention.activityFingerprints(baseline));
        assertThat(PullRequestAttention.activityFingerprints(changed)).isNotEqualTo(PullRequestAttention.activityFingerprints(baseline));
        assertThat(PullRequestDetailMapper.aggregateCiStatus(changed.checkRuns())).isEqualTo(PullRequestDetailMapper.aggregateCiStatus(baseline.checkRuns()));
    }

    @Test
    void partialTimelineStillProducesCiFingerprintAndCollectionOrderingDoesNotChangeRawFingerprint()
    {
        PrRawDetail first = new PrRawDetail(
                "title", "url", "open", "author", null, REVIEWED_AT, REVIEWED_AT, null, "body",
                ImmutableList.of("a", "b"), ImmutableMap.of("a", "111", "b", "222"), ImmutableList.of("a", "b"), null,
                false, true, "clean", 0, 0, 0, 2, ImmutableList.of("a", "b"), "head", "feature", "main");
        PrRawDetail reordered = new PrRawDetail(
                "title", "url", "open", "author", null, REVIEWED_AT, REVIEWED_AT, null, "body",
                ImmutableList.of("b", "a"), ImmutableMap.of("b", "222", "a", "111"), ImmutableList.of("b", "a"), null,
                false, true, "clean", 0, 0, 0, 2, ImmutableList.of("b", "a"), "head", "feature", "main");
        StoredPrDetail baseline = new StoredPrDetail(first, ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), false);
        StoredPrDetail partial = new StoredPrDetail(reordered, ImmutableList.of(), ImmutableList.of(),
                ImmutableList.of(new PrCheckRunState(1L, "ci", "completed", "failure", null, "check_run", null, null)), ImmutableList.of(StoredPrDetail.TIMELINE), false);

        assertThat(PullRequestAttention.activityFingerprints(partial)).containsKey("checks").doesNotContainKey("timeline");
        assertThat(PullRequestAttention.activityFingerprints(partial).get("raw")).isEqualTo(PullRequestAttention.activityFingerprints(baseline).get("raw"));
        assertThat(PullRequestAttention.activityFingerprints(partial).get("checks")).isNotEqualTo(PullRequestAttention.activityFingerprints(baseline).get("checks"));
    }

    @Test
    void detailFingerprintLeavesOutTheCommitCountAndMatchesStoredRows()
    {
        PrRawDetail counted = new PrRawDetail(null, null, null, null, null, null, REVIEWED_AT, null, "body", ImmutableList.of(), null, ImmutableList.of(), null,
                false, true, "clean", 4, 2, 1, 0, ImmutableList.of(), "head", "feature", "main", "base", Optional.of(3));
        StoredPrDetail known = new StoredPrDetail(counted, ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), false);
        StoredPrDetail unknown = new StoredPrDetail(rawAt(REVIEWED_AT), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), false);

        // Learning the count on a later read is not activity.
        assertThat(PullRequestAttention.activityFingerprints(known)).isEqualTo(PullRequestAttention.activityFingerprints(unknown));
        // The hash a stored row holds for this detail, written when a detail had no commit count: the row still reads as unchanged.
        assertThat(PullRequestAttention.activityFingerprints(unknown).get("raw")).isEqualTo("2aa6a31e400e30ae4b4114034338bc071795f84546885d5633e6f8b80bdd67ba");
    }

    @Test
    void timelineFingerprintLeavesOutTheStartSideAndMatchesStoredRows()
    {
        // A comment's own words can look like a field of its thread.
        PrTimelineComment comment = new PrTimelineComment(
                9L, "sam", null, false, REVIEWED_AT, "why, startSide=null], localEventKey=Optional.empty]?", "url", 1L, null, ImmutableList.of());
        PrTimelineEvent thread = new PrTimelineEvent(9L, "review_thread", "sam", REVIEWED_AT, null,
                PrTimelinePayload.builder().path("Foo.java").diffHunk("@@ -1,2 +1,2 @@\n-old\n+new")
                        .line(2).startLine(1).side("RIGHT").comments(ImmutableList.of(comment)).build(),
                Optional.empty());
        StoredPrDetail detail = new StoredPrDetail(rawAt(REVIEWED_AT), ImmutableList.of(), ImmutableList.of(thread), ImmutableList.of(), ImmutableList.of(), false);

        // The hash a stored row holds for this thread, written when a thread had no start side: the row still reads as unchanged.
        assertThat(PullRequestAttention.activityFingerprints(detail).get("timeline")).isEqualTo("a889f61d7f4615f91785e565f5aeb1a38d31bbdcf7e26badf1f50bd9151f0a6d");

        // Learning the side on a later read is not activity. A change to the thread still is.
        assertThat(PullRequestAttention.activityFingerprints(withThread(thread.payload().toBuilder().startSide("LEFT").build(), thread)))
                .isEqualTo(PullRequestAttention.activityFingerprints(detail));
        assertThat(PullRequestAttention.activityFingerprints(withThread(thread.payload().toBuilder().state(PrTimelinePayload.INTERNAL).build(), thread)))
                .isEqualTo(PullRequestAttention.activityFingerprints(detail));
        assertThat(PullRequestAttention.activityFingerprints(withThread(thread.payload().toBuilder().startSide("LEFT").resolved(true).build(), thread)))
                .isNotEqualTo(PullRequestAttention.activityFingerprints(detail));
    }

    @Test
    void detailFingerprintWaitsWhileGitHubWorksOutMergeability()
    {
        assertThat(PullRequestAttention.activityFingerprints(detailWithMergeability("open", null, "unknown"))).containsKey("checks").doesNotContainKey("raw");
        assertThat(PullRequestAttention.activityFingerprints(detailWithMergeability("open", null, "draft"))).doesNotContainKey("raw");
        assertThat(PullRequestAttention.activityFingerprints(detailWithMergeability("open", true, "blocked"))).containsKey("raw");
        // A closed pull request has nothing to work out, and GitLab reports no state while a request is unapproved.
        assertThat(PullRequestAttention.activityFingerprints(detailWithMergeability("closed", null, "unknown"))).containsKey("raw");
        assertThat(PullRequestAttention.activityFingerprints(detailWithMergeability("open", null, null))).containsKey("raw");
    }

    @Test
    void attentionActivitySkipsQuietEventsBotsAndOtherReviewers()
    {
        PrTimelinePayload bot = PrTimelinePayload.builder().actorBot(true).build();
        Instant human = REVIEWED_AT.plusSeconds(10);
        List<PrTimelineEvent> quiet = ImmutableList.of(
                new PrTimelineEvent(1L, "commented", "alice", human, "hi", Optional.empty()),
                new PrTimelineEvent(2L, "head_ref_force_pushed", "alice", human.plusSeconds(1), null, Optional.empty()),
                new PrTimelineEvent(3L, "labeled", "github-actions[bot]", human.plusSeconds(2), null, Optional.empty()),
                new PrTimelineEvent(4L, "commented", "coderabbitai[bot]", human.plusSeconds(3), "Walkthrough", bot, Optional.empty()),
                new PrTimelineEvent(5L, "reviewed", "coderabbit", human.plusSeconds(4), null, bot, Optional.empty()),
                new PrTimelineEvent(6L, "review_requested", "alice", human.plusSeconds(5), null, PrTimelinePayload.builder().requestedReviewer("bob").build(), Optional.empty()),
                new PrTimelineEvent(7L, "convert_to_draft", "alice", human.plusSeconds(6), null, Optional.empty()),
                new PrTimelineEvent(8L, "review_thread", "coderabbitai[bot]", human.plusSeconds(7), null, PrTimelinePayload.builder().comments(ImmutableList.of(
                        new PrTimelineComment(9L, "coderabbitai[bot]", null, true, human.plusSeconds(7), "nit", null, null, null, ImmutableList.of()))).build(), Optional.empty()),
                new PrTimelineEvent(null, "commented", "me", human.plusSeconds(8), "posting", Optional.of("local")));

        assertThat(PullRequestAttention.attentionActivityAt(quiet, "Me")).contains(human);
        PrTimelinePayload requestedFromMe = PrTimelinePayload.builder().requestedReviewer("me").build();
        assertThat(PullRequestAttention.attentionActivityAt(ImmutableList.<PrTimelineEvent>builder().addAll(quiet)
                .add(new PrTimelineEvent(10L, "review_requested", "alice", human.plusSeconds(9), null, requestedFromMe, Optional.empty()))
                .build(), "Me")).contains(human.plusSeconds(9));
        PrTimelineComment reply = new PrTimelineComment(12L, "bob", null, false, human.plusSeconds(20), "why?", null, null, null, ImmutableList.of());
        assertThat(PullRequestAttention.attentionActivityAt(ImmutableList.of(new PrTimelineEvent(11L, "review_thread", "bob", human, null,
                PrTimelinePayload.builder().comments(ImmutableList.of(reply)).build(), Optional.empty())), "me")).contains(human.plusSeconds(20));
        assertThat(PullRequestAttention.attentionActivityAt(ImmutableList.of(new PrTimelineEvent(13L, "added_to_merge_queue", "alice", human, null, Optional.empty())), "me"))
                .contains(human);
        assertThat(PullRequestAttention.attentionActivityAt(ImmutableList.of(quiet.get(1)), "me")).isEmpty();
    }

    @Test
    void reviewDecisionUsesActualLatestVerdictsAndDismissals()
    {
        assertThat(PullRequestAttention.reviewDecision(ImmutableList.of(
                new PrReviewState(null, "reviewer", null, false, "CHANGES_REQUESTED", REVIEWED_AT, null, null, null),
                new PrReviewState(null, "reviewer", null, false, "APPROVED", REVIEWED_AT.plusSeconds(1), null, null, null),
                new PrReviewState(null, "reviewer", null, false, "COMMENTED", REVIEWED_AT.plusSeconds(2), null, null, null)), ImmutableList.of()))
                .contains("APPROVED");
        assertThat(PullRequestAttention.reviewDecision(ImmutableList.of(
                new PrReviewState(null, "reviewer", null, false, "CHANGES_REQUESTED", REVIEWED_AT, null, null, null),
                new PrReviewState(null, "reviewer", null, false, "DISMISSED", REVIEWED_AT.plusSeconds(1), null, null, null)), ImmutableList.of()))
                .isEmpty();
    }

    @Test
    void reviewDecisionIgnoresReviewersWhoCannotPush()
    {
        List<PrReviewState> approvals = ImmutableList.of(
                new PrReviewState(1L, "contributor", null, false, "APPROVED", REVIEWED_AT, null, null, null),
                new PrReviewState(2L, "committer", null, false, "APPROVED", REVIEWED_AT, null, null, null));
        PrTimelineEvent contributor = new PrTimelineEvent(1L, "reviewed", "contributor", REVIEWED_AT, null,
                PrTimelinePayload.builder().authorCanPush(false).build(), Optional.empty());
        PrTimelineEvent committer = new PrTimelineEvent(2L, "reviewed", "committer", REVIEWED_AT, null,
                PrTimelinePayload.builder().authorCanPush(true).build(), Optional.empty());

        assertThat(PullRequestAttention.reviewDecision(approvals.subList(0, 1), ImmutableList.of(contributor))).isEmpty();
        assertThat(PullRequestAttention.reviewDecision(approvals, ImmutableList.of(contributor, committer))).contains("APPROVED");
    }

    @Test
    void updatesPullRequestAssigneesAndLabelsThenMarksDetailForRefresh()
    {
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));

        service.updateMetadata(service.prepareRead("owner/repo", 7), Optional.of(ImmutableList.of(" alice ")), Optional.of(ImmutableList.of("bug")));

        verify(writes).updateIssueMetadata("pat", PullRequestRef.of("owner", "repo", 7), Optional.of(ImmutableList.of("alice")), Optional.of(ImmutableList.of("bug")));
        verify(detailStore).invalidateMetadataAndDiscussion(12L);
        verify(diffStore, never()).deleteByPrIds(any());
    }

    @Test
    void updatesOnlyTheSelectedMetadataField()
    {
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));

        service.updateMetadata(service.prepareRead("owner/repo", 7), Optional.of(ImmutableList.of(" alice ")), Optional.empty());
        service.updateMetadata(service.prepareRead("owner/repo", 7), Optional.empty(), Optional.of(ImmutableList.of()));

        verify(writes).updateIssueMetadata("pat", PullRequestRef.of("owner", "repo", 7), Optional.of(ImmutableList.of("alice")), Optional.empty());
        verify(writes).updateIssueMetadata("pat", PullRequestRef.of("owner", "repo", 7), Optional.empty(), Optional.of(ImmutableList.of()));
        assertThatThrownBy(() -> service.updateMetadata(service.prepareRead("owner/repo", 7), Optional.empty(), Optional.empty()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("assignees or labels");
    }

    @Test
    void updatesPullRequestReviewerThenMarksDetailForRefresh()
    {
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));

        service.updateReviewerRequest(service.prepareRead("owner/repo", 7), " alice ", true);

        verify(writes).updateReviewerRequest("pat", PullRequestRef.of("owner", "repo", 7), "alice", true);
        verify(detailStore).invalidateMetadataAndDiscussion(12L);
        verify(diffStore, never()).deleteByPrIds(any());
    }

    @Test
    void listsRepositoryLabelsForMetadataPicker()
    {
        RepositoryLabel label = new RepositoryLabel(1, "bug", "d73a4a");
        when(repositories.fetchLabels("pat", RepoRef.of("owner", "repo")))
                .thenReturn(ImmutableList.of(label));

        assertThat(service.listRepositoryLabels("owner/repo")).containsExactly(label);
    }

    @Test
    void readsWorkspacePickerUsersAndAvatarsFromLocalMetadata()
    {
        when(metadata.getSnapshot("workspace")).thenReturn(pickerSnapshot());

        assertThat(service.listRepositoryUsers("owner/repo", PullRequestRoute.of("workspace", null)))
                .extracting(user -> user.login() + ":" + user.avatarUrl() + ":" + user.bot())
                .containsExactly("alice:/api/avatars/avatar-key:false", "robot[bot]:null:true");
        verify(gitHub, never()).fetchAssignableUsers(anyString(), any());
    }

    @Test
    void readsWatchedRepositoryPickerUsersFromLocalMetadataWithoutWorkspaceId()
    {
        when(metadata.findSnapshot(20)).thenReturn(Optional.of(pickerSnapshot()));

        assertThat(service.listRepositoryUsers("owner/repo", PullRequestRoute.of(null, null)))
                .extracting(RepoUser::login)
                .containsExactly("alice", "robot[bot]");
        verify(gitHub, never()).fetchAssignableUsers(anyString(), any());
    }

    @Test
    void readsWatchedRepositoryPickerUsersByThePathFromBeforeAMove()
    {
        when(connections.findRepository(session, "old-owner/old-repo")).thenReturn(Optional.of(hostingRepository("owner/repo")));
        when(metadata.findSnapshot(20)).thenReturn(Optional.of(pickerSnapshot()));

        assertThat(service.listRepositoryUsers("old-owner/old-repo", PullRequestRoute.of(null, null)))
                .extracting(RepoUser::login)
                .containsExactly("alice", "robot[bot]");
        // A workspace names the repository itself, so another path there is a mistake.
        when(metadata.getSnapshot("workspace")).thenReturn(pickerSnapshot());
        assertThatThrownBy(() -> service.listRepositoryUsers("old-owner/old-repo", PullRequestRoute.of("workspace", null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void fetchesPickerUsersFromGitHubForUnwatchedRepository()
    {
        RepoRef repository = RepoRef.of("owner", "repo");
        RepoUser user = new RepoUser("alice", "https://avatars.example/alice", false);
        when(metadata.findSnapshot(20)).thenReturn(Optional.empty());
        when(gitHub.fetchAssignableUsers("pat", repository)).thenReturn(ImmutableList.of(user));

        assertThat(service.listRepositoryUsers("owner/repo", PullRequestRoute.of(null, null))).containsExactly(user);
        verify(gitHub).fetchAssignableUsers("pat", repository);
    }

    @Test
    void readsOnlyAFailedJobOnTheRequestedPullRequest()
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        String headSha = "1111111111111111111111111111111111111111";
        CiJob failed = new CiJob(301, 101, "test", 3, "completed", Optional.of("failure"), "https://github.com/owner/repo/actions/runs/101/job/301", ImmutableList.of());
        CiJob passing = new CiJob(302, 101, "build", 3, "completed", Optional.of("success"), "https://github.com/owner/repo/actions/runs/101/job/302", ImmutableList.of());
        CiRun run = new CiRun(101, 201, "CI", 3, "completed", Optional.of("failure"), headSha,
                "https://github.com/owner/repo/actions/runs/101", ImmutableList.of(failed, passing));
        when(actions.inspect(pat(), eq(7))).thenReturn(new CiHeadSnapshot(
                ref, true, "alice", RepoRef.of("owner", "repo"), "feature", headSha, "main",
                "2222222222222222222222222222222222222222", "https://github.com/owner/repo/pull/7", ImmutableList.of(run)));
        when(actions.readJobLog(pat(), eq(7), eq(301L))).thenReturn("test failed");

        assertThat(service.readCheckLog(service.prepareRead("owner/repo", 7), 301)).isEqualTo(new PullRequestCheckLog("test failed", Optional.empty()));
        when(actions.failureNotes(pat(), eq(7), eq(301L))).thenReturn(ImmutableList.of("The self-hosted runner lost communication with the server."));
        assertThat(service.readCheckLog(service.prepareRead("owner/repo", 7), 301))
                .isEqualTo(new PullRequestCheckLog("GitHub annotation: The self-hosted runner lost communication with the server.\n\ntest failed", Optional.empty()));
        for (long jobId : ImmutableList.of(302L, 999L)) {
            assertThatThrownBy(() -> service.readCheckLog(service.prepareRead("owner/repo", 7), jobId))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("no longer part of the current PR checks");
            verify(actions, never()).readJobLog(any(), anyInt(), eq(jobId));
        }
        assertThatThrownBy(() -> service.readCheckLog(service.prepareRead("owner/repo", 7), 0)).isInstanceOf(IllegalArgumentException.class);
        verify(actions, never()).rerunFailedJobs(any(), anyInt(), any());
    }

    @ParameterizedTest
    @ValueSource(ints = {404, 403, 502})
    void preservesAnnotationsAndUnavailableReasonWhenTheLogCannotBeDownloaded(int status)
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        String headSha = "1111111111111111111111111111111111111111";
        CiJob failed = new CiJob(301, 101, "test", 1, "completed", Optional.of("failure"), "https://github.com/owner/repo/actions/runs/101/job/301", ImmutableList.of());
        CiRun run = new CiRun(101, 201, "CI", 1, "completed", Optional.of("failure"), headSha,
                "https://github.com/owner/repo/actions/runs/101", ImmutableList.of(failed));
        when(actions.inspect(pat(), eq(7))).thenReturn(new CiHeadSnapshot(ref, true, "alice", RepoRef.of("owner", "repo"), "feature", headSha, "main",
                "2222222222222222222222222222222222222222", "https://github.com/owner/repo/pull/7", ImmutableList.of(run)));
        when(actions.failureNotes(pat(), eq(7), eq(301L))).thenReturn(ImmutableList.of("The self-hosted runner lost communication with the server."), ImmutableList.of());
        when(actions.readJobLog(pat(), eq(7), eq(301L))).thenThrow(new ResponseStatusException(HttpStatus.valueOf(status), "Log unavailable"));

        assertThat(service.readCheckLog(service.prepareRead("owner/repo", 7), 301))
                .isEqualTo(new PullRequestCheckLog("GitHub annotation: The self-hosted runner lost communication with the server.\n", Optional.of("Log unavailable")));
        assertThat(service.readCheckLog(service.prepareRead("owner/repo", 7), 301)).isEqualTo(new PullRequestCheckLog("", Optional.of("Log unavailable")));
        verify(actions, never()).rerunFailedJobs(any(), anyInt(), any());
    }

    @Test
    void rerunsFailedGitHubActionsForTheCurrentHead()
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        String headSha = "1111111111111111111111111111111111111111";
        CiJob failedJob = new CiJob(301, 101, "test", 3, "completed", Optional.of("failure"), "https://github.com/owner/repo/actions/runs/101/job/301", ImmutableList.of());
        CiRun failedRun = new CiRun(
                101, 201, "CI", 3, "completed", Optional.of("failure"), headSha,
                "https://github.com/owner/repo/actions/runs/101", ImmutableList.of(failedJob));
        when(actions.inspect(pat(), eq(7))).thenReturn(new CiHeadSnapshot(
                ref, true, "alice", RepoRef.of("owner", "repo"), "feature", headSha, "main",
                "2222222222222222222222222222222222222222",
                "https://github.com/owner/repo/pull/7", ImmutableList.of(failedRun)));
        when(actions.rerunFailedJobs(pat(), eq(7), any())).thenReturn(new CiRerunResult(CiRerunResult.Outcome.ACCEPTED, "accepted"));
        PullRequest row = storedPullRequest(pullRequest());
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(row));

        service.rerunFailedChecks(service.prepareRead("owner/repo", 7));

        verify(store).markChecksRunning(row.id());
        ArgumentCaptor<RerunFailedJobsCommand> command = ArgumentCaptor.forClass(RerunFailedJobsCommand.class);
        verify(actions).rerunFailedJobs(pat(), eq(7), command.capture());
        assertThat(command.getValue()).isEqualTo(new RerunFailedJobsCommand(101, headSha, 3, true));
    }

    @ParameterizedTest
    @CsvSource({"true,true", "true,false", "false,true"})
    void workspaceSyncPreservesNotificationReviewRequestsWithoutPruningRows(boolean notified, boolean team)
    {
        WorkspaceHostingRead route = workspaceRoute();
        service = newService(Clock.fixed(REVIEWED_AT, ZoneOffset.UTC));
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        // The inbox keeps its reason after a request ends, so it counts only while a team the viewer may belong to is asked.
        FetchedPullRequest fetched = (team ? askingTeam(pullRequest()) : pullRequest()).withViewerOrigin("me");
        PullRequestCardSummary summary = summary(fetched, PullRequestDetail.CiStatus.PASSING, "v1");
        when(requests.refreshPage(eq(route.session()), eq(1L), anyBoolean(), eq(1), eq(100))).thenAnswer(invocation ->
                new PullRequestListPage(invocation.<Boolean>getArgument(2) ? ImmutableList.of() : ImmutableList.of(pullRequest()), false));
        when(notifications.reviewRequests("me")).thenReturn(notified ? ImmutableSet.of(ref) : ImmutableSet.of());
        when(summaries.fetchSummaries("pat", ImmutableList.of(ref), "me")).thenReturn(ImmutableList.of(summary));

        service.syncWorkspace("workspace");

        verify(requests).refreshPage(route.session(), 1, false, 1, 100);
        verify(requests).refreshPage(route.session(), 1, true, 1, 100);
        verifyNoInteractions(gitHub);
        verify(requests).saveSummaries(route.session(), 1, ImmutableList.of(fetched.withOrigin(notified && team ? PullRequest.Origin.REVIEW_REQUESTED : PullRequest.Origin.OTHER)));
        verify(store, never()).findDashboardVisibleIds(anyLong());
        verify(store, never()).setDashboardVisible(anyLong(), anyLong(), anyBoolean());
        verifyNoInteractions(detailStore, diffStore, actions, accounts, metadata);
    }

    @Test
    void workspaceDiscoversAllRecentAndOpenPagesWithoutWarmingDetails()
    {
        WorkspaceHostingRead route = workspaceRoute();
        service = newService(Clock.fixed(REVIEWED_AT, ZoneOffset.UTC));
        List<FetchedPullRequest> rows = IntStream.rangeClosed(1, 120).mapToObj(number -> pullRequestNumber(121 - number)).collect(toImmutableList());
        FetchedPullRequest olderOpen = pullRequestNumber(121, REVIEWED_AT.minus(Duration.ofDays(60))).withViewerOrigin("me");
        when(requests.refreshPage(eq(route.session()), eq(1L), anyBoolean(), anyInt(), eq(100))).thenAnswer(invocation -> {
            if (invocation.<Boolean>getArgument(2)) {
                return new PullRequestListPage(ImmutableList.of(olderOpen), false);
            }
            int page = invocation.getArgument(3);
            return new PullRequestListPage(page == 1 ? rows.subList(0, 100) : rows.subList(100, 120), page == 1);
        });

        service.syncWorkspace("workspace");

        verify(requests).refreshPage(route.session(), 1, false, 1, 100);
        verify(requests).refreshPage(route.session(), 1, false, 2, 100);
        verify(requests).refreshPage(route.session(), 1, true, 1, 100);
        ArgumentCaptor<List<PullRequestRef>> summarized = ArgumentCaptor.forClass(List.class);
        verify(summaries, times(25)).fetchSummaries(eq("pat"), summarized.capture(), eq("me"));
        assertThat(summarized.getAllValues().subList(0, 24)).allSatisfy(batch -> assertThat(batch).hasSize(5));
        assertThat(summarized.getValue()).containsExactly(PullRequestRef.of("owner", "repo", 121));
        assertThat(summarized.getAllValues().stream().flatMap(List::stream)).hasSize(121);
        verifyNoInteractions(detailStore, diffStore, actions, accounts, metadata);
    }

    @Test
    void scansLeaveTimerRechecksToTheInboxTick()
    {
        AtomicReference<Instant> now = new AtomicReference<>(REVIEWED_AT);
        service = serviceAt(now);
        when(gitHub.searchPullRequests(eq("pat"), anyString(), any(), eq(100))).thenAnswer(invocation -> {
            String query = invocation.getArgument(1);
            if (query.equals("is:pr is:open author:@me is:public")) {
                return new DiscoveryPage(ImmutableList.of(pullRequestNumber(7)), Optional.empty());
            }
            return new DiscoveryPage(query.contains("involves:") ? ImmutableList.of(pullRequestNumber(8)) : ImmutableList.of(), Optional.empty());
        });
        Answer<List<PullRequestCardSummary>> read = invocation -> invocation.<List<PullRequestRef>>getArgument(1).stream()
                .map(ref -> summary(pullRequestNumber(ref.number()), PullRequestDetail.CiStatus.PASSING, "v1")).toList();
        when(summaries.fetchSummaries(eq("pat"), anyList(), eq("me"))).thenAnswer(read);
        when(summaries.fetchCardSummaries(eq("pat"), anyList(), eq("me"))).thenAnswer(read);
        when(store.findAttentionCandidates()).thenAnswer(ignored -> ImmutableList.copyOf(hostedRows.values()));
        PullRequestRef mine = PullRequestRef.of("owner", "repo", 7);
        PullRequestRef others = PullRequestRef.of("owner", "repo", 8);

        service.discoverAccountPullRequests();
        now.set(REVIEWED_AT.plus(Duration.ofMinutes(11)));
        service.discoverAccountPullRequests();

        // Someone else's card is read without merge state, which Home shows only on the viewer's own work.
        verify(summaries).fetchSummaries("pat", ImmutableList.of(mine), "me");
        verify(summaries).fetchCardSummaries("pat", ImmutableList.of(others), "me");
        verifyNoMoreInteractions(summaries);

        // The inbox tick rereads the viewer's unchanged card on its timer; someone else's waits for activity.
        service.syncAttentionSummaries();

        verify(summaries, times(2)).fetchSummaries("pat", ImmutableList.of(mine), "me");
        verifyNoMoreInteractions(summaries);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void workspaceSyncReadsOnlyChangesSinceItsLastCompletePass(boolean rowsCached)
    {
        WorkspaceHostingRead route = workspaceRoute();
        AtomicReference<Instant> now = new AtomicReference<>(REVIEWED_AT);
        service = serviceAt(now);
        Map<String, String> settings = new HashMap<>();
        when(syncSettings.get(anyString())).thenAnswer(invocation -> Optional.ofNullable(settings.get(invocation.<String>getArgument(0))));
        doAnswer(invocation -> {
            settings.put(invocation.getArgument(0), invocation.getArgument(1));
            return null;
        }).when(syncSettings).put(anyString(), anyString());
        doAnswer(invocation -> {
            settings.remove(invocation.<String>getArgument(0));
            return null;
        }).when(syncSettings).delete(anyString());
        // Deleting the repository's last workspace removes its cached rows.
        when(requests.cachedPage(route.session(), 1, 1, 1)).thenReturn(new PullRequestListPage(rowsCached ? ImmutableList.of(pullRequest()) : ImmutableList.of(), false));
        when(requests.refreshPage(eq(route.session()), eq(1L), anyBoolean(), eq(1), anyInt())).thenReturn(new PullRequestListPage(ImmutableList.of(), false));

        service.syncWorkspace("workspace");
        now.set(REVIEWED_AT.plus(Duration.ofMinutes(30)));
        service.syncWorkspace("workspace");

        ArgumentCaptor<Boolean> openOnly = ArgumentCaptor.forClass(Boolean.class);
        ArgumentCaptor<Integer> pageSize = ArgumentCaptor.forClass(Integer.class);
        verify(requests, times(rowsCached ? 3 : 4)).refreshPage(eq(route.session()), eq(1L), openOnly.capture(), eq(1), pageSize.capture());
        assertThat(openOnly.getAllValues()).containsExactlyElementsOf(rowsCached ? ImmutableList.of(false, true, false) : ImmutableList.of(false, true, false, true));
        // A pass after the checkpoint finds a few changes, so it reads small pages.
        assertThat(pageSize.getAllValues()).containsExactlyElementsOf(rowsCached ? ImmutableList.of(100, 100, 10) : ImmutableList.of(100, 100, 100, 100));
        assertThat(settings).containsEntry("hosting.repository-sync." + route.session().cacheScope() + ".1", now.get().toString());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void workspaceSyncKeepsItsPlaceWhenTheAppClosesOnItsCards(boolean closing)
    {
        WorkspaceHostingRead route = workspaceRoute();
        service = newService(Clock.fixed(REVIEWED_AT, ZoneOffset.UTC));
        String key = "hosting.repository-sync." + route.session().cacheScope() + ".1";
        when(syncSettings.get(key)).thenReturn(Optional.of(REVIEWED_AT.minusSeconds(60).toString()));
        when(requests.cachedPage(route.session(), 1, 1, 1)).thenReturn(new PullRequestListPage(ImmutableList.of(pullRequest()), false));
        when(requests.refreshPage(route.session(), 1, false, 1, 10)).thenReturn(new PullRequestListPage(ImmutableList.of(pullRequestNumber(7)), false));
        when(summaries.fetchSummaries("pat", ImmutableList.of(PullRequestRef.of("owner", "repo", 7)), "me")).thenAnswer(ignored -> {
            if (closing) {
                Thread.currentThread().interrupt();
            }
            throw new ResourceAccessException("GitHub did not answer");
        });

        catchThrowable(() -> service.syncWorkspace("workspace"));

        assertThat(Thread.interrupted()).isEqualTo(closing);
        verify(syncSettings, times(closing ? 0 : 1)).put(key, REVIEWED_AT.toString());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void workspaceStopsPagingAfterTheUpdateCutoff(boolean incremental)
    {
        WorkspaceHostingRead route = workspaceRoute();
        service = newService(Clock.fixed(REVIEWED_AT, ZoneOffset.UTC));
        String key = "hosting.repository-sync." + route.session().cacheScope() + ".1";
        Instant cutoff = incremental ? REVIEWED_AT.minusSeconds(300) : REVIEWED_AT.minus(Duration.ofDays(30));
        int pageSize = incremental ? 10 : 100;
        if (incremental) {
            when(syncSettings.get(key)).thenReturn(Optional.of(REVIEWED_AT.toString()));
            when(requests.cachedPage(route.session(), 1, 1, 1)).thenReturn(new PullRequestListPage(ImmutableList.of(pullRequest()), false));
        }
        else {
            when(requests.refreshPage(route.session(), 1, true, 1, 100)).thenReturn(new PullRequestListPage(ImmutableList.of(), false));
        }
        FetchedPullRequest boundary = pullRequestNumber(7, cutoff);
        FetchedPullRequest older = pullRequestNumber(8, cutoff.minusSeconds(1));
        when(requests.refreshPage(route.session(), 1, false, 1, pageSize)).thenReturn(new PullRequestListPage(ImmutableList.of(boundary, older), true));

        service.syncWorkspace("workspace");

        verify(requests, never()).refreshPage(route.session(), 1, false, 2, pageSize);
        // Only the pull request updated at the cutoff is summarized.
        verify(summaries).fetchSummaries("pat", ImmutableList.of(PullRequestRef.of("owner", "repo", 7)), "me");
        verifyNoMoreInteractions(summaries);
        verify(syncSettings).put(key, REVIEWED_AT.toString());
    }

    @Test
    void workspaceKeepsSavedPagesWithoutAdvancingTheCheckpointWhenALaterPageFails()
    {
        WorkspaceHostingRead route = workspaceRoute();
        service = newService(Clock.fixed(REVIEWED_AT, ZoneOffset.UTC));
        String key = "hosting.repository-sync." + route.session().cacheScope() + ".1";
        when(syncSettings.get(key)).thenReturn(Optional.of(REVIEWED_AT.minusSeconds(60).toString()));
        when(requests.cachedPage(route.session(), 1, 1, 1)).thenReturn(new PullRequestListPage(ImmutableList.of(pullRequest()), false));
        FetchedPullRequest fetched = pullRequestNumber(7);
        when(requests.refreshPage(route.session(), 1, false, 1, 10)).thenReturn(new PullRequestListPage(ImmutableList.of(fetched), true));
        HostingFailure failure = new HostingFailure(HostingFailure.Kind.UNAVAILABLE, "Temporarily unavailable");
        when(requests.refreshPage(route.session(), 1, false, 2, 10)).thenThrow(failure);

        assertThatThrownBy(() -> service.syncWorkspace("workspace")).isSameAs(failure);

        // The first page was stored as it was read.
        verify(requests).refreshPage(route.session(), 1, false, 1, 10);
        verify(syncSettings, never()).put(eq(key), anyString());
        verify(syncSettings, never()).delete(key);
        verifyNoInteractions(summaries);
    }

    @Test
    void gitLabWorkspaceRefreshUsesSharedPagesAndItsOwnSummaries()
    {
        PullRequestDiscovery gitlabDiscovery = mock(PullRequestDiscovery.class);
        when(gitlabDiscovery.summaryBatchSize()).thenReturn(5);
        integrations = integrations(pullRequests(GITHUB, contents, new GitHubPullRequestWriter(gitHub, writes, actions, accounts, Clock.systemUTC()), discovery),
                pullRequests(GITLAB, mock(PullRequestContentReader.class), mock(PullRequestWriter.class), gitlabDiscovery));
        service = newService(Clock.fixed(REVIEWED_AT, ZoneOffset.UTC));
        HostingInstance instance = new HostingInstance(1, GITLAB,
                URI.create("https://gitlab.example.test/code"), URI.create("https://gitlab.example.test/code/api/v4"));
        HostingReadSession selected = new HostingReadSession(1, "hosting-account", new HostingAccess(instance, "gitlab-token"));
        URI url = URI.create("https://gitlab.example.test/code/group/subgroup/project");
        HostingRepository repository = new HostingRepository(1, 1, "123", "group/subgroup/project", url, URI.create(url + ".git"), Optional.empty(), Optional.of("main"));
        when(workspaceHosting.captureRead("workspace")).thenReturn(new WorkspaceHostingRead(selected, repository, "alice"));
        when(connections.findRepository(selected, repository.fullPath())).thenReturn(Optional.of(repository));
        FetchedPullRequest item = new FetchedPullRequest(42L, repository.fullPath(), 7, "Change", "alice", url + "/-/merge_requests/7", REVIEWED_AT, REVIEWED_AT,
                PullRequest.Origin.AUTHORED, ImmutableList.of(), ImmutableMap.of(), false, "open", null, null, ImmutableList.of(), null, null, "topic");
        when(requests.refreshPage(eq(selected), eq(1L), anyBoolean(), eq(1), eq(100))).thenReturn(new PullRequestListPage(ImmutableList.of(item), false));

        service.syncWorkspace("workspace");

        verify(requests).refreshPage(selected, 1, false, 1, 100);
        verify(requests).refreshPage(selected, 1, true, 1, 100);
        verify(gitlabDiscovery).summaries(eq(selected.access()), eq(ImmutableList.of(parseRef(repository.fullPath(), 7))), anySet(), eq("alice"));
        verify(store, never()).findIdByRepoAndNumber(anyString(), anyInt());
        verifyNoInteractions(gitHub, summaries, credentialService);
    }

    @Test
    void workspaceSyncUsesTheSelectedAccountInsteadOfTheGlobalCredential()
    {
        service = newService(Clock.fixed(REVIEWED_AT, ZoneOffset.UTC));
        WorkspaceHostingRead route = workspaceRoute("selected-account", "workspace-pat", "alice");
        when(workspaceHosting.captureRead("workspace")).thenReturn(route);
        when(requests.refreshPage(eq(route.session()), eq(1L), anyBoolean(), eq(1), eq(100)))
                .thenReturn(new PullRequestListPage(ImmutableList.of(pullRequest()), false));

        service.syncWorkspace("workspace");

        verify(requests).refreshPage(route.session(), 1, false, 1, 100);
        verify(requests).refreshPage(route.session(), 1, true, 1, 100);
        verify(summaries).fetchSummaries("workspace-pat", ImmutableList.of(PullRequestRef.of("owner", "repo", 7)), "alice");
        // Its rows are looked up through the selected account only.
        verify(connections, atLeastOnce()).findRepository(route.session(), "owner/repo");
        verifyNoMoreInteractions(connections);
        verifyNoInteractions(credentialService, gitHub);
    }

    @Test
    void workspaceSyncDoesNotReuseAnotherCredentialScopesCheckpoint()
    {
        AtomicReference<Instant> now = new AtomicReference<>(REVIEWED_AT);
        service = serviceAt(now);
        WorkspaceHostingRead first = workspaceRoute("scope-one", "pat-one", "me");
        WorkspaceHostingRead second = workspaceRoute("scope-two", "pat-two", "me");
        when(workspaceHosting.captureRead("workspace")).thenReturn(first, first, second);
        Map<String, String> settings = new HashMap<>();
        when(syncSettings.get(anyString())).thenAnswer(invocation -> Optional.ofNullable(settings.get(invocation.<String>getArgument(0))));
        doAnswer(invocation -> {
            settings.put(invocation.getArgument(0), invocation.getArgument(1));
            return null;
        }).when(syncSettings).put(anyString(), anyString());
        when(requests.cachedPage(any(), eq(1L), eq(1), eq(1))).thenReturn(new PullRequestListPage(ImmutableList.of(pullRequest()), false));
        when(requests.refreshPage(any(), eq(1L), anyBoolean(), eq(1), anyInt()))
                .thenReturn(new PullRequestListPage(ImmutableList.of(), false));

        service.syncWorkspace("workspace");
        now.set(REVIEWED_AT.plusSeconds(60));
        service.syncWorkspace("workspace");
        now.set(REVIEWED_AT.plusSeconds(120));
        service.syncWorkspace("workspace");

        verify(requests).refreshPage(first.session(), 1, false, 1, 100);
        verify(requests).refreshPage(first.session(), 1, false, 1, 10);
        verify(requests).refreshPage(first.session(), 1, true, 1, 100);
        verify(requests).refreshPage(second.session(), 1, false, 1, 100);
        verify(requests).refreshPage(second.session(), 1, true, 1, 100);
        assertThat(settings.keySet()).hasSize(2).anySatisfy(key -> assertThat(key).contains("scope-one"))
                .anySatisfy(key -> assertThat(key).contains("scope-two"));
    }

    @Test
    void exactFetchesCreatedPullRequestIntoWorkspaceProjection()
    {
        WorkspaceHostingRead route = workspaceRoute();
        FetchedPullRequest fetched = pullRequest();
        when(workspaceHosting.readPullRequest(route, 7)).thenReturn(snapshot(fetched));

        service.observeWorkspacePullRequest("workspace", 7);

        verify(store).saveHosted(route.repository().id(), fetched.withViewerOrigin("me"));
        verify(gitHub, never()).searchPullRequests(anyString(), anyString(), any(), anyInt());
    }

    @Test
    void unchangedDefaultDiffRetainsBytesAndAdvancesItsOwnValidation()
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        StoredPrDiff stored = new StoredPrDiff(
                ImmutableList.of(new DiffFile("a.txt", "modified", 1, 0, "+line")), ImmutableList.of(), ImmutableMap.of(),
                Optional.of("base"), Optional.of("head"), Optional.of(REVIEWED_AT));
        when(diffStore.find(12L, null, null)).thenReturn(Optional.of(stored));
        when(diffStore.findDefaultEtags(12L))
                .thenReturn(new PrDiffEtags(Optional.of("\"files-1\""), Optional.of("\"commits-1\"")));
        when(gitHub.fetchPrDiffFiles(eq("pat"), eq(ref), anyList(), eq(Optional.of("\"files-1\""))))
                .thenReturn(new ConditionalList<>(Optional.empty(), Optional.of("\"files-1\"")));
        when(gitHub.fetchPrDiffCommits(eq("pat"), eq(ref), anyList(), eq(Optional.of("\"commits-1\""))))
                .thenReturn(new ConditionalList<>(Optional.empty(), Optional.of("\"commits-1\"")));

        when(detailStore.find(12L)).thenReturn(Optional.of(stored()));
        when(requests.refresh(session, 20, ref.number(), true)).thenReturn(snapshot(pullRequest()));
        snapshots.refreshDefaultDiff(read(ref), 12L);

        verify(diffStore).saveDefault(eq(12L), any(), any());
    }

    @Test
    void changedCommitsKeepUnchangedFilesAndTheirExpandedBodies()
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        List<DiffFile> files = ImmutableList.of(new DiffFile("a.txt", "modified", 1, 0, "+line"));
        StoredPrDiff stored = new StoredPrDiff(
                files, ImmutableList.of(), ImmutableMap.of("a.txt", new DiffFileContent("old", "new")), Optional.of("base"), Optional.of("head"), Optional.of(REVIEWED_AT));
        List<DiffCommit> commits = ImmutableList.of(new DiffCommit("sha1", null, "reworded", "me", Instant.parse("2026-08-27T00:00:00Z")));
        when(diffStore.find(12L, null, null)).thenReturn(Optional.of(stored));
        when(diffStore.findDefaultEtags(12L))
                .thenReturn(new PrDiffEtags(Optional.of("\"files-1\""), Optional.of("\"commits-1\"")));
        when(gitHub.fetchPrDiffFiles(eq("pat"), eq(ref), anyList(), any()))
                .thenReturn(new ConditionalList<>(Optional.empty(), Optional.of("\"files-1\"")));
        when(gitHub.fetchPrDiffCommits(eq("pat"), eq(ref), anyList(), any()))
                .thenReturn(new ConditionalList<>(Optional.of(commits), Optional.of("\"commits-2\"")));

        when(detailStore.find(12L)).thenReturn(Optional.of(stored()));
        when(requests.refresh(session, 20, ref.number(), true)).thenReturn(snapshot(pullRequest()));
        snapshots.refreshDefaultDiff(read(ref), 12L);

        ArgumentCaptor<StoredPrDiff> saved = ArgumentCaptor.forClass(StoredPrDiff.class);
        verify(diffStore).saveDefault(eq(12L), saved.capture(), eq(new PrDiffEtags(Optional.of("\"files-1\""), Optional.of("\"commits-2\""))));
        assertThat(saved.getValue().files()).isEqualTo(files);
        assertThat(saved.getValue().commits()).isEqualTo(commits);
        assertThat(saved.getValue().fileContents()).containsKey("a.txt");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "previous-scope"})
    void explicitReadsClearOnlyRemoteProjectionsWhenTheirCredentialOwnerIsMissingOrDifferent(String owner)
    {
        AtomicReference<Optional<StoredPrDetail>> cached = new AtomicReference<>(Optional.of(stored()));
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(detailStore.findCredentialScope(12L)).thenReturn(owner.isEmpty() ? Optional.empty() : Optional.of(owner));
        when(detailStore.find(12L)).thenAnswer(ignored -> cached.get());
        doAnswer(ignored -> {
            cached.set(Optional.empty());
            return null;
        }).when(detailStore).clearRemote(12L);

        assertThat(service.findPullRequestDetail(read(PullRequestRef.of("owner", "repo", 7)))).isEmpty();

        verify(detailStore).clearRemote(12L);
        verify(diffStore).deleteByPrIds(ImmutableSet.of(12L));
        verifyNoInteractions(viewStateStore, writes, recent);
    }

    @Test
    void explicitDetailReadClearsAnotherAccountsRemoteProjection()
    {
        HostingInstance instance = new HostingInstance(1, GITHUB, URI.create("https://github.com"), URI.create("https://api.github.com"));
        HostingReadSession selected = new HostingReadSession(11, "connected-account", new HostingAccess(instance, "selected-token"));
        PullRequestRead route = new PullRequestRead(selected, hostingRepository("owner/repo"), 7, "alice");
        AtomicReference<Optional<StoredPrDetail>> cached = new AtomicReference<>(Optional.of(stored()));
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(detailStore.find(12L)).thenAnswer(ignored -> cached.get());
        doAnswer(ignored -> {
            cached.set(Optional.empty());
            return null;
        }).when(detailStore).clearRemote(12L);

        assertThat(service.findPullRequestDetail(route)).isEmpty();

        verify(detailStore).clearRemote(12L);
        verify(diffStore).deleteByPrIds(ImmutableSet.of(12L));
        verifyNoInteractions(credentialService, connections, requests, writes, viewStateStore);
    }

    @Test
    void credentialSwitchDuringAStoredReadSendsThatReadThroughTheSnapshotLock()
            throws Exception
    {
        PullRequestRead first = read(PullRequestRef.of("owner", "repo", 7));
        HostingReadSession other = new HostingReadSession(11, "connected-account", first.session().access());
        PullRequestRead second = new PullRequestRead(other, first.repository(), first.number(), "alice");
        CountDownLatch reading = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Optional<StoredPrDetail>> cached = new AtomicReference<>(Optional.of(stored()));
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(detailStore.find(12L)).thenAnswer(invocation -> {
            Optional<StoredPrDetail> value = cached.get();
            if (reading.getCount() > 0) {
                reading.countDown();
                assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
            }
            return value;
        });
        doAnswer(invocation -> {
            cached.set(Optional.empty());
            return null;
        }).when(detailStore).clearRemote(12L);

        AtomicReference<Optional<StoredPrDetail>> firstResult = new AtomicReference<>();
        Thread firstRead = Thread.ofVirtual().start(() -> firstResult.set(service.findStoredDetail(first)));
        try {
            assertThat(reading.await(5, TimeUnit.SECONDS)).isTrue();
            // The first reader's row is in its own scope, so it holds no lock and the other credential clears without waiting.
            assertThat(service.findStoredDetail(second)).isEmpty();
            verify(detailStore).clearRemote(12L);
        }
        finally {
            release.countDown();
            firstRead.join(5000);
        }
        // What the first reader saw before the clear is dropped and read again under the lock.
        assertThat(firstResult.get()).isEmpty();
    }

    @Test
    void storedReadsDoNotWaitForARefreshStalledOnTheProvider()
            throws Exception
    {
        cacheDetail(stored(), new PrDetailFreshness(Optional.of(Instant.now()), Optional.of(Instant.now().minusSeconds(120)),
                Optional.of(Instant.EPOCH), Optional.of(pullRequest().updatedAt())));
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean stalled = new AtomicBoolean(true);
        when(actions.refreshPrCheckRuns(eq("pat"), eq("owner"), eq("repo"), eq("head"), anyList(), any(), any())).thenAnswer(invocation -> {
            entered.countDown();
            release.await(5, TimeUnit.SECONDS);
            stalled.set(false);
            return new PrCheckRunsFetch(stored().checkRuns(), Optional.empty(), Optional.empty());
        });
        workspaceReadsWith("desktop-scope");
        Thread refresh = Thread.ofVirtual().start(() -> service.refreshPullRequestDetailFromRemote(service.prepareRead("owner/repo", 7)));
        try {
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            PullRequestRead route = service.prepareRead("owner/repo", 7);
            assertThat(service.findPullRequestDetail(route)).isPresent();
            assertThat(service.findStoredDetail(route)).isPresent();
            assertThat(service.findWorkspacePullRequestDetail("workspace", "owner/repo", 7)).isPresent();
            // A read that waited for the refresh would have come back only after its stall.
            assertThat(stalled).isTrue();
        }
        finally {
            release.countDown();
            refresh.join(5000);
        }
        assertThat(refresh.isAlive()).isFalse();
    }

    @Test
    void workspaceReadLeavesOutADetailFetchedWithAnotherCredential()
    {
        cacheDetail(stored(), PrDetailFreshness.unknown());
        workspaceReadsWith("another-scope");

        assertThat(service.findWorkspacePullRequestDetail("workspace", "owner/repo", 7)).isEmpty();
        verify(detailStore, never()).clearRemote(12L);
    }

    private void workspaceReadsWith(String credentialScope)
    {
        when(workspaces.findById("workspace")).thenReturn(Optional.of(branchWorkspace()));
        when(workspaces.findHostingRepositoryId("workspace")).thenReturn(Optional.of(20L));
        when(workspaceHosting.cacheTarget("workspace")).thenReturn(Optional.of(new HostingCacheTarget(10, 20, credentialScope)));
    }

    @ParameterizedTest
    @EnumSource(value = HostingFailure.Kind.class, names = {"AUTHENTICATION_REQUIRED", "FORBIDDEN", "MISSING_OR_INACCESSIBLE"})
    void inaccessibleMetadataClearsDesktopRemoteProjectionsWithoutDeletingLocalIdentity(HostingFailure.Kind kind)
    {
        cacheDetail(stored(), new PrDetailFreshness(Optional.of(Instant.EPOCH), Optional.of(Instant.now()), Optional.of(Instant.now()),
                Optional.of(pullRequest().updatedAt())));
        HostingFailure denied = new HostingFailure(kind, "request inaccessible");
        when(requests.refresh(session, 20, 7, false)).thenThrow(denied);

        assertThatThrownBy(() -> service.refreshPullRequestDetailFromRemote(service.prepareRead("owner/repo", 7))).isSameAs(denied);

        verify(detailStore).clearRemote(12L);
        verify(diffStore).deleteByPrIds(ImmutableSet.of(12L));
        verify(store, never()).saveHosted(anyLong(), any());
        verifyNoInteractions(viewStateStore, writes, recent);
    }

    @Test
    void readsCachedDetail()
    {
        StoredPrDetail stored = stored();
        when(store.findIdByRepoAndNumber("owner/repo", 7)).thenReturn(Optional.of(12L));
        when(detailStore.find(12L)).thenReturn(Optional.of(stored));

        PullRequestDetail result = service.findPullRequestDetail("owner/repo", 7).orElseThrow();

        assertThat(result.body()).isEqualTo("body");
        assertThat(result.approvalCount()).isEqualTo(1);
        assertThat(result.viewerCanWrite()).isTrue();
        verifyNoInteractions(credentialService);
    }

    @Test
    void onlyOpeningDetailMarksThePullRequestViewed()
    {
        when(store.findIdByRepoAndNumber("owner/repo", 7)).thenReturn(Optional.of(12L));
        when(detailStore.find(12L)).thenReturn(Optional.of(stored()));
        hostedRows.put(hostedKey(20, 7), storedPullRequest());
        PullRequestRead route = service.prepareRead("owner/repo", 7);

        service.getPullRequestDetail(route);
        verify(viewStateStore, never()).markViewed(12L);

        service.openPullRequestDetail(route);
        verify(viewStateStore).markViewed(12L);
    }

    @Test
    void detailReadDoesNotMutateTheStoredListRow()
    {
        Instant updatedAt = Instant.parse("2026-08-21T01:00:00Z");
        Instant mergedAt = Instant.parse("2026-08-21T00:59:00Z");
        StoredPrDetail stored = new StoredPrDetail(
                new PrRawDetail(
                        "title", "url", "merged", "alice", null, null, updatedAt, mergedAt,
                        "body", ImmutableList.of(), ImmutableMap.of(), ImmutableList.of(), null, false, false, "unknown",
                        1, 1, 1, 0, ImmutableList.of(), "head", "feature", "main"),
                ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), true);
        when(store.findIdByRepoAndNumber("owner/repo", 7)).thenReturn(Optional.of(12L));
        when(detailStore.find(12L)).thenReturn(Optional.of(stored));

        service.findPullRequestDetail("owner/repo", 7);

        verify(store, never()).updateDetails(anyLong(), any());
    }

    @Test
    void missingDetailReturnsTheFreshResultWithoutRereadingTheCache()
    {
        PullRequestDetail refreshed = PullRequestDetailMapper.toPullRequestDetail(12L, "owner/repo", 7, stored(), true, Optional.empty());
        PullRequestRead route = read(PullRequestRef.of("owner", "repo", 7));
        hostedRows.put(hostedKey(20, 7), storedPullRequest());
        when(detailStore.find(12L)).thenReturn(Optional.empty());
        service = spy(service);
        doReturn(new PullRequestService.DetailRefresh(true, refreshed))
                .when(service).refreshPullRequestDetailFromRemote(route);

        PullRequestDetail result = service.getPullRequestDetail(route);

        assertThat(result.body()).isEqualTo("body");
        verify(service).refreshPullRequestDetailFromRemote(route);
        verify(detailStore).find(12L);
    }

    @Test
    void aLinksCardNeverReadsTheDiffWhichOpeningReadsOnce()
    {
        cacheDetail(null, PrDetailFreshness.unknown());
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        AtomicBoolean diffStored = new AtomicBoolean();
        when(diffStore.defaultDiffValidated(12L, "base", "head")).thenAnswer(invocation -> diffStored.get());
        doAnswer(invocation -> {
            diffStored.set(true);
            return null;
        }).when(diffStore).saveDefault(eq(12L), any(), any());
        when(requests.refresh(eq(session), eq(20L), eq(7), anyBoolean())).thenReturn(snapshot(pullRequest()));
        when(actions.refreshPrCheckRuns(eq("pat"), eq("owner"), eq("repo"), eq("head"), anyList(), any(), any()))
                .thenReturn(new PrCheckRunsFetch(ImmutableList.of(), Optional.empty(), Optional.empty()));
        when(gitHub.fetchPrDiffFiles(eq("pat"), eq(ref), anyList(), any())).thenReturn(new ConditionalList<>(Optional.of(ImmutableList.of()), Optional.empty()));
        when(gitHub.fetchPrDiffCommits(eq("pat"), eq(ref), anyList(), any())).thenReturn(new ConditionalList<>(Optional.of(ImmutableList.of()), Optional.empty()));
        PullRequestRead route = service.prepareRead("owner/repo", 7);

        assertThat(service.previewPullRequestDetail(route).body()).isEqualTo("body");
        // As the chat does while the card is on screen, a review comment's card too.
        service.refreshPullRequestPreviewFromRemote(route, false);
        service.refreshPullRequestPreviewFromRemote(route, true);

        verify(gitHub).fetchPrIssueComments("pat", ref);
        verify(gitHub, never()).fetchPrDiffFiles(anyString(), any(), anyList(), any());

        // As the page does: what is stored, then a refresh for having been opened, then one while it stays open.
        service.openPullRequestDetail(route);
        service.refreshOpenedPullRequestDetailFromRemote(route);
        service.refreshPullRequestDetailFromRemote(route);

        verify(gitHub).fetchPrDiffFiles(eq("pat"), eq(ref), anyList(), any());
        verify(gitHub).fetchPrIssueComments("pat", ref);
    }

    @Test
    void aFirstReadsChecksAreReadAgainOnlyWhenItsCardsCiChanges()
    {
        cacheDetail(null, PrDetailFreshness.unknown());
        // No summary has set its CI yet.
        AtomicReference<PullRequest> row = new AtomicReference<>(attentionPullRequest(12, null, null, null, null, REVIEWED_AT));
        when(store.findByHostingRepository(20, 7)).thenAnswer(invocation -> Optional.of(row.get()));
        when(requests.refresh(session, 20, 7, false)).thenReturn(snapshot(pullRequest(), rawAt(REVIEWED_AT)));
        when(actions.refreshPrCheckRuns(eq("pat"), eq("owner"), eq("repo"), eq("head"), anyList(), any(), any()))
                .thenReturn(new PrCheckRunsFetch(stored().checkRuns(), Optional.empty(), Optional.empty()));
        PullRequestRead route = service.prepareRead("owner/repo", 7);

        service.getPullRequestDetail(route);
        service.refreshOpenedPullRequestDetailFromRemote(route);
        verify(actions).refreshPrCheckRuns(eq("pat"), eq("owner"), eq("repo"), eq("head"), anyList(), any(), any());

        row.set(attentionPullRequest(12, null, null, null, PullRequestDetail.CiStatus.FAILING, Instant.now().plusSeconds(1)));
        service.refreshOpenedPullRequestDetailFromRemote(route);
        verify(actions, times(2)).refreshPrCheckRuns(eq("pat"), eq("owner"), eq("repo"), eq("head"), anyList(), any(), any());
        verify(requests).refresh(session, 20, 7, false);
    }

    @Test
    void readsTwoFirstPreviewsAtATimeWhileAStoredOneNeverWaits()
            throws Exception
    {
        cacheDetail(stored(), freshTimes());
        Semaphore asked = new Semaphore(0);
        CountDownLatch release = new CountDownLatch(1);
        when(requests.refresh(eq(session), eq(20L), anyInt(), eq(false))).thenAnswer(invocation -> {
            asked.release();
            assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
            throw new HostingFailure(HostingFailure.Kind.UNAVAILABLE, "Offline");
        });
        List<Thread> cards = IntStream.of(21, 22, 23)
                .mapToObj(number -> Thread.ofVirtual().start(() -> catchThrowable(() -> service.previewPullRequestDetail(read(PullRequestRef.of("owner", "repo", number))))))
                .toList();
        try {
            assertThat(asked.tryAcquire(2, 5, TimeUnit.SECONDS)).isTrue();
            assertThat(asked.tryAcquire(200, TimeUnit.MILLISECONDS)).isFalse();

            assertThat(service.previewPullRequestDetail(read(PullRequestRef.of("owner", "repo", 7))).body()).isEqualTo("body");
        }
        finally {
            release.countDown();
            for (Thread card : cards) {
                card.join(5000);
            }
        }
        // A failed read lets the next one in too.
        assertThat(asked.tryAcquire()).isTrue();
    }

    @Test
    void aFirstReadAsksForTheDiscussionBesideWriteAccessAndSavesItAfterTheMetadata()
    {
        cacheDetail(null, PrDetailFreshness.unknown());
        when(requests.refresh(session, 20, 7, false)).thenReturn(snapshot(pullRequest()));
        CountDownLatch discussionAsked = new CountDownLatch(1);
        AtomicBoolean meanwhile = new AtomicBoolean();
        when(gitHub.fetchPrIssueComments("pat", PullRequestRef.of("owner", "repo", 7))).thenAnswer(invocation -> {
            discussionAsked.countDown();
            return ImmutableList.of();
        });
        when(accounts.fetchViewerCanWrite("pat", RepoRef.of("owner", "repo"))).thenAnswer(invocation -> {
            meanwhile.set(discussionAsked.await(5, TimeUnit.SECONDS));
            return true;
        });
        when(actions.refreshPrCheckRuns(eq("pat"), eq("owner"), eq("repo"), eq("head"), anyList(), any(), any()))
                .thenReturn(new PrCheckRunsFetch(stored().checkRuns(), Optional.empty(), Optional.empty()));

        PullRequestDetail detail = service.previewPullRequestDetail(service.prepareRead("owner/repo", 7));

        assertThat(meanwhile).isTrue();
        assertThat(detail.viewerCanWrite()).isTrue();
        assertThat(detail.checkRuns()).hasSize(1);
        InOrder saves = inOrder(detailStore);
        saves.verify(detailStore).saveMetadata(eq(12L), any());
        // The discussion was asked for before anyone knew the viewer may write, and is saved with what was found out since.
        saves.verify(detailStore).saveDiscussion(eq(12L), argThat(StoredPrDetail::viewerCanWrite), eq(pullRequest().updatedAt()));
        saves.verify(detailStore).saveStatus(eq(12L), any());
    }

    @Test
    void aRateLimitedFirstDiscussionFailsTheReadAfterItsMetadataIsSaved()
    {
        cacheDetail(null, PrDetailFreshness.unknown());
        when(requests.refresh(session, 20, 7, false)).thenReturn(snapshot(pullRequest()));
        GitHubRateLimitException limited = new GitHubRateLimitException("core", REVIEWED_AT.getEpochSecond());
        when(gitHub.fetchPrIssueComments("pat", PullRequestRef.of("owner", "repo", 7))).thenThrow(limited);

        assertThatThrownBy(() -> service.previewPullRequestDetail(service.prepareRead("owner/repo", 7))).isSameAs(limited);

        verify(detailStore).saveMetadata(eq(12L), any());
        verify(detailStore, never()).saveDiscussion(anyLong(), any(), any());
        verify(detailStore, never()).saveStatus(anyLong(), any());
    }

    @Test
    void aFirstReadInAnUnknownRepositoryAsksForThePullRequestOnce()
    {
        cacheDetail(null, PrDetailFreshness.unknown());
        when(store.findIdByRepoAndNumber("owner/repo", 7)).thenReturn(Optional.empty());
        when(connections.findRepository(session, "owner/repo")).thenReturn(Optional.empty());
        doAnswer(invocation -> {
            when(connections.findRepository(session, "owner/repo")).thenReturn(Optional.of(hostingRepository("owner/repo")));
            when(requests.cached(session, 20, 7)).thenReturn(Optional.of(snapshot(pullRequest())));
            return null;
        }).when(requests).readWithRepository(session, "owner/repo", 7);
        when(actions.refreshPrCheckRuns(eq("pat"), eq("owner"), eq("repo"), eq("head"), anyList(), any(), any()))
                .thenReturn(new PrCheckRunsFetch(ImmutableList.of(), Optional.empty(), Optional.empty()));

        assertThat(service.previewPullRequestDetail(service.prepareDetailRead(PullRequestRoute.of(null, null), "owner/repo", 7)).body()).isEqualTo("body");

        verify(requests).readWithRepository(session, "owner/repo", 7);
        verify(connections, never()).resolveRepository(any(), anyString());
        verify(requests, never()).refresh(any(), anyLong(), anyInt(), anyBoolean());
        verify(accounts).fetchViewerCanWrite("pat", RepoRef.of("owner", "repo"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"known repository", "stored request", "workspace"})
    void onlyAFirstReadInAnUnknownRepositoryReadsItWithTheRequest(String variant)
    {
        PullRequestRoute routing = PullRequestRoute.of(variant.equals("workspace") ? "workspace" : null, null);
        if (variant.equals("workspace")) {
            workspaceRoute();
        }
        if (variant.equals("stored request")) {
            when(store.findIdByRepoAndNumber("owner/repo", 7)).thenReturn(Optional.of(12L));
            when(connections.findRepository(session, "owner/repo")).thenReturn(Optional.empty());
        }

        assertThat(service.prepareDetailRead(routing, "owner/repo", 7)).isEqualTo(service.prepareRead(routing, "owner/repo", 7));

        verify(requests, never()).readWithRepository(any(), anyString(), anyInt());
    }

    @ParameterizedTest
    @CsvSource({"30, false, 0", "90, false, 1", "30, true, 1"})
    void aFirstReadReusesOnlyMetadataReadAMomentAgo(long ageSeconds, boolean warm, int reads)
    {
        cacheDetail(null, PrDetailFreshness.unknown());
        HostingPullRequestSnapshot read = snapshot(pullRequest());
        when(requests.cached(session, 20, 7)).thenReturn(Optional.of(new HostingPullRequestSnapshot(read.request(), read.accountId(), read.credentialScope(),
                read.pullRequest(), read.detail(), read.etag(), Instant.now().minusSeconds(ageSeconds))));
        lenient().when(requests.refresh(session, 20, 7, false)).thenReturn(read);
        when(actions.refreshPrCheckRuns(eq("pat"), eq("owner"), eq("repo"), eq("head"), anyList(), any(), any()))
                .thenReturn(new PrCheckRunsFetch(ImmutableList.of(), Optional.empty(), Optional.empty()));

        if (warm) {
            service.warmDetail("owner/repo", 7, Duration.ofMinutes(10));
        }
        else {
            service.previewPullRequestDetail(service.prepareRead("owner/repo", 7));
        }

        verify(requests, times(reads)).refresh(session, 20, 7, false);
        verify(gitHub).fetchPrIssueComments("pat", PullRequestRef.of("owner", "repo", 7));
    }

    @Test
    void missingDetailReturnsGitHubNotFound()
    {
        ResponseStatusException notFound = new ResponseStatusException(HttpStatus.NOT_FOUND, "Pull request does not exist");
        PullRequestRead route = read(PullRequestRef.of("owner", "repo", 7));
        service = spy(service);
        doThrow(notFound).when(service).refreshPullRequestDetailFromRemote(route);

        assertThatThrownBy(() -> service.getPullRequestDetail(route))
                .isSameAs(notFound);
    }

    @ParameterizedTest
    @CsvSource({"false,false", "true,false", "false,true", "true,true"})
    void fullDetailRefreshPreservesStoredIdentityAndNotificationReviewRequests(boolean backgroundWarm, boolean reviewRequested)
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        when(credentialService.cachedLogin()).thenReturn(Optional.of("me"));
        FetchedPullRequest pullRequest = pullRequest(99, "open", Instant.parse("2026-08-21T00:00:00Z"), null);
        List<DiffFile> files = ImmutableList.of(new DiffFile("a.txt", "modified", 1, 0, "+line"));
        cacheDetail(null, PrDetailFreshness.unknown());
        when(diffStore.find(12L, null, null)).thenReturn(Optional.empty());
        when(diffStore.defaultDiffValidated(12L, "base", "head")).thenReturn(false);
        when(notifications.reviewRequests("me")).thenReturn(reviewRequested ? ImmutableSet.of(ref) : ImmutableSet.of());
        when(requests.refresh(session, 20, ref.number(), false)).thenReturn(snapshot(pullRequest, rawAskingTeam()));
        when(requests.refresh(session, 20, ref.number(), true)).thenReturn(snapshot(pullRequest, rawAskingTeam()));
        when(accounts.fetchViewerCanWrite("pat", RepoRef.of("owner", "repo"))).thenReturn(true);
        when(gitHub.fetchPrReviews("pat", ref)).thenReturn(ImmutableList.of());
        when(gitHub.fetchPrTimeline("pat", ref, PUBLIC_ONLY)).thenReturn(ImmutableList.of());
        when(gitHub.fetchPrIssueComments("pat", ref)).thenReturn(ImmutableList.of());
        when(gitHub.fetchPrCommits("pat", ref)).thenReturn(ImmutableList.of());
        when(gitHub.fetchPrReviewThreads("pat", ref)).thenReturn(ImmutableList.of());
        when(gitHub.fetchPrDescriptionReactions("pat", ref)).thenReturn(ImmutableList.of());
        when(actions.refreshPrCheckRuns(eq("pat"), eq("owner"), eq("repo"), eq("head"), anyList(), any(), any()))
                .thenReturn(new PrCheckRunsFetch(ImmutableList.of(), Optional.empty(), Optional.empty()));
        when(viewStateStore.findByPrIds(ImmutableSet.of(12L)))
                .thenReturn(ImmutableMap.of());
        when(gitHub.fetchPrDiffFiles(eq("pat"), eq(ref), anyList(), any()))
                .thenReturn(new ConditionalList<>(Optional.of(files), Optional.of("\"files-1\"")));
        when(gitHub.fetchPrDiffCommits(eq("pat"), eq(ref), anyList(), any()))
                .thenReturn(new ConditionalList<>(Optional.of(ImmutableList.of()), Optional.of("\"commits-1\"")));

        if (backgroundWarm) {
            when(store.findAttentionCandidates()).thenReturn(ImmutableList.of(storedPullRequest(pullRequest)));
            service.warmRecentDetails(10);
        }
        else {
            PullRequestService.DetailRefresh refreshed = service.refreshPullRequestDetailFromRemote(service.prepareRead("owner/repo", 7));
            assertThat(refreshed.full()).isTrue();
            assertThat(refreshed.detail().body()).isEqualTo("body");
        }

        // The stored row keeps its identity although the provider names it 99.
        verify(store, never()).saveHosted(anyLong(), any());
        ArgumentCaptor<PullRequest.Origin> enrichedOrigin = ArgumentCaptor.forClass(PullRequest.Origin.class);
        verify(store).updateEnrichment(eq(12L), any(), any(), anyInt(), anyInt(), anyInt(), any(), any(), any(), any(), anyList(), enrichedOrigin.capture(), any(), any(), any());
        assertThat(enrichedOrigin.getValue()).isEqualTo(reviewRequested ? PullRequest.Origin.REVIEW_REQUESTED : PullRequest.Origin.OTHER);
        ArgumentCaptor<StoredPrDetail> detail = ArgumentCaptor.forClass(StoredPrDetail.class);
        verify(detailStore).saveDiscussion(eq(12L), detail.capture(), any());
        assertThat(detail.getValue().viewerCanWrite()).isTrue();
        verify(detailStore, never()).invalidateMetadataAndDiscussion(anyLong());
        verify(detailStore, times(3)).setCredentialScope(12L, read(PullRequestRef.of("owner", "repo", 7)).scope());
        verify(diffStore).saveDefault(eq(12L), any(StoredPrDiff.class), eq(new PrDiffEtags(Optional.of("\"files-1\""), Optional.of("\"commits-1\""))));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void reviewRequestsFromAnotherConnectedAccountMarkTheRefreshedRequestWhileATeamIsAsked(boolean team)
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        HostingInstance github = new HostingInstance(1, GITHUB, URI.create("https://github.com"), URI.create("https://api.github.com"));
        // Without a team asked, the other account's inbox is not read.
        lenient().when(connections.connections()).thenReturn(ImmutableList.of(connection(new HostingAccount(12, 1, "300", "other"), github, true)));
        when(notifications.reviewRequests("me")).thenReturn(ImmutableSet.of());
        lenient().when(notifications.reviewRequests("other")).thenReturn(ImmutableSet.of(ref));
        FetchedPullRequest pullRequest = pullRequest(99, "open", Instant.parse("2026-08-21T00:00:00Z"), null);
        cacheDetail(null, PrDetailFreshness.unknown());
        when(requests.refresh(session, 20, ref.number(), false)).thenReturn(snapshot(pullRequest, team ? rawAskingTeam() : raw()));
        when(gitHub.fetchPrReviews("pat", ref)).thenReturn(ImmutableList.of());
        when(gitHub.fetchPrTimeline("pat", ref, PUBLIC_ONLY)).thenReturn(ImmutableList.of());
        when(gitHub.fetchPrIssueComments("pat", ref)).thenReturn(ImmutableList.of());
        when(gitHub.fetchPrCommits("pat", ref)).thenReturn(ImmutableList.of());
        when(gitHub.fetchPrReviewThreads("pat", ref)).thenReturn(ImmutableList.of());
        when(gitHub.fetchPrDescriptionReactions("pat", ref)).thenReturn(ImmutableList.of());
        when(actions.refreshPrCheckRuns(eq("pat"), eq("owner"), eq("repo"), eq("head"), anyList(), any(), any()))
                .thenReturn(new PrCheckRunsFetch(ImmutableList.of(), Optional.empty(), Optional.empty()));
        when(viewStateStore.findByPrIds(ImmutableSet.of(12L))).thenReturn(ImmutableMap.of());

        service.refreshPullRequestDetailFromRemote(service.prepareRead("owner/repo", 7));

        ArgumentCaptor<PullRequest.Origin> origin = ArgumentCaptor.forClass(PullRequest.Origin.class);
        verify(store).updateEnrichment(eq(12L), any(), any(), anyInt(), anyInt(), anyInt(), any(), any(), any(), any(), anyList(), origin.capture(), any(), any(), any());
        assertThat(origin.getValue()).isEqualTo(team ? PullRequest.Origin.REVIEW_REQUESTED : PullRequest.Origin.OTHER);
    }

    @Test
    void failedDiffRefreshRetriesOnlyTheDiffAndPreservesItsCachedBytes()
    {
        cacheDetail(stored(), freshTimes());
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        List<DiffFile> oldFiles = ImmutableList.of(new DiffFile("old.txt", "modified", 1, 0, "+old"));
        List<DiffFile> newFiles = ImmutableList.of(new DiffFile("new.txt", "modified", 1, 0, "+new"));
        when(diffStore.find(12L, null, null)).thenReturn(Optional.of(new StoredPrDiff(oldFiles, ImmutableList.of(), ImmutableMap.of(),
                Optional.of("base"), Optional.of("old-head"), Optional.of(REVIEWED_AT))));
        when(diffStore.defaultDiffValidated(12L, "base", "head")).thenReturn(false);
        when(gitHub.fetchPrDiffFiles("pat", ref, oldFiles, Optional.empty()))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Diff unavailable"))
                .thenReturn(new ConditionalList<>(Optional.of(newFiles), Optional.of("new-files")));
        when(gitHub.fetchPrDiffCommits(eq("pat"), eq(ref), anyList(), any()))
                .thenReturn(new ConditionalList<>(Optional.of(ImmutableList.of()), Optional.of("commits")));
        when(requests.refresh(session, 20, ref.number(), true)).thenReturn(snapshot(pullRequest()));

        service.refreshPullRequestDetailFromRemote(service.prepareRead("owner/repo", 7));
        verify(diffStore, never()).saveDefault(anyLong(), any(), any());
        service.refreshPullRequestDetailFromRemote(service.prepareRead("owner/repo", 7));

        verify(gitHub, times(2)).fetchPrDiffFiles("pat", ref, oldFiles, Optional.empty());
        verify(diffStore).saveDefault(eq(12L), any(), eq(new PrDiffEtags(Optional.of("new-files"), Optional.of("commits"))));
        verify(detailStore, never()).invalidateMetadataAndDiscussion(anyLong());
        verify(gitHub, never()).fetchPrIssueComments(anyString(), any());
    }

    @ParameterizedTest
    @CsvSource({"AUTHORED, 1", "OTHER, 0"})
    void warmingDownloadsDiffsOnlyForTheViewersOwnWork(PullRequest.Origin origin, int diffReads)
    {
        cacheDetail(storedPullRequest(pullRequest().withOrigin(origin)), stored(), freshTimes());
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        lenient().when(diffStore.defaultDiffValidated(12L, "base", "head")).thenReturn(false);
        lenient().when(gitHub.fetchPrDiffFiles(eq("pat"), eq(ref), anyList(), any())).thenReturn(new ConditionalList<>(Optional.of(ImmutableList.of()), Optional.empty()));
        lenient().when(gitHub.fetchPrDiffCommits(eq("pat"), eq(ref), anyList(), any())).thenReturn(new ConditionalList<>(Optional.of(ImmutableList.of()), Optional.empty()));
        lenient().when(requests.refresh(eq(session), eq(20L), eq(7), anyBoolean())).thenReturn(snapshot(pullRequest()));

        service.warmDetail("owner/repo", 7, Duration.ofMinutes(10));

        // Someone else's diff waits until the pull request is opened.
        verify(gitHub, times(diffReads)).fetchPrDiffFiles(eq("pat"), eq(ref), anyList(), any());
    }

    @ParameterizedTest
    @CsvSource({"true, true", "true, false", "false, true", "false, false"})
    void refreshesChangedPermissionsEvenForUnchangedMetadata(boolean force, boolean canWrite)
    {
        StoredPrDetail old = stored();
        cacheDetail(new StoredPrDetail(old.raw(), old.reviews(), old.timeline(), old.checkRuns(), old.unavailableSections(), !canWrite),
                new PrDetailFreshness(Optional.of(Instant.EPOCH), Optional.of(Instant.now()), Optional.of(Instant.EPOCH), Optional.of(pullRequest().updatedAt())));
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        when(requests.refresh(session, 20, ref.number(), force)).thenReturn(snapshot(pullRequest()));
        when(accounts.fetchViewerCanWrite("pat", RepoRef.of("owner", "repo"))).thenReturn(canWrite);
        when(actions.refreshPrCheckRuns(eq("pat"), eq("owner"), eq("repo"), eq("head"), anyList(), any(), any()))
                .thenReturn(new PrCheckRunsFetch(ImmutableList.of(), Optional.empty(), Optional.empty()));
        if (force) {
            when(gitHub.fetchPrDiffFiles(eq("pat"), eq(ref), anyList(), any()))
                    .thenReturn(new ConditionalList<>(Optional.of(ImmutableList.of()), Optional.empty()));
            when(gitHub.fetchPrDiffCommits(eq("pat"), eq(ref), anyList(), any()))
                    .thenReturn(new ConditionalList<>(Optional.of(ImmutableList.of()), Optional.empty()));
        }

        PullRequestDetail refreshed = force
                ? service.refreshAllPullRequestDetailFromRemote(service.prepareRead("owner/repo", 7))
                : service.refreshPullRequestDetailFromRemote(service.prepareRead("owner/repo", 7)).detail();

        assertThat(refreshed.viewerCanWrite()).isEqualTo(canWrite);
        assertThat(detailStore.find(12L).orElseThrow().viewerCanWrite()).isEqualTo(canWrite);
        assertThat(PullRequestDetailRefresh.status(refreshed).status().viewerCanWrite()).isEqualTo(canWrite);
        verify(accounts).fetchViewerCanWrite("pat", RepoRef.of("owner", "repo"));
    }

    @Test
    void unchangedSharedMetadataKeepsDiscussionAndRefreshesOnlyStatuses()
    {
        PrCheckRunState latest = new PrCheckRunState(2L, "build", "completed", "failure", null, "check_run", null, null);
        cacheDetail(stored(), new PrDetailFreshness(Optional.of(Instant.EPOCH), Optional.of(Instant.now()), Optional.of(Instant.EPOCH), Optional.of(pullRequest().updatedAt())));
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        when(requests.refresh(session, 20, ref.number(), false)).thenReturn(snapshot(pullRequest()));
        when(actions.refreshPrCheckRuns(eq("pat"), eq("owner"), eq("repo"), eq("head"), anyList(), any(), any()))
                .thenReturn(new PrCheckRunsFetch(ImmutableList.of(latest), Optional.of("checks"), Optional.of("statuses")));

        PullRequestService.DetailRefresh refreshed = service.refreshPullRequestDetailFromRemote(service.prepareRead("owner/repo", 7));

        assertThat(refreshed.full()).isFalse();
        assertThat(refreshed.detail().body()).isEqualTo("body");
        verify(gitHub, never()).fetchPrIssueComments(anyString(), any());
        verify(requests).refresh(session, 20, ref.number(), false);
        verify(store, never()).saveHosted(anyLong(), any());
        ArgumentCaptor<StoredPrDetail> saved = ArgumentCaptor.forClass(StoredPrDetail.class);
        verify(detailStore).saveStatus(eq(12L), saved.capture());
        assertThat(saved.getValue().raw().mergeable()).isTrue();
        assertThat(saved.getValue().reviews()).isEqualTo(stored().reviews());
        assertThat(saved.getValue().checkRuns()).containsExactly(latest);
        verify(detailStore, never()).invalidateMetadataAndDiscussion(anyLong());
        verify(detailStore).updateStatusEtags(12L, Optional.of("checks"), Optional.of("statuses"));
        verify(gitHub, never()).fetchPrReviews(anyString(), any());
        verify(gitHub, never()).fetchPrDiffFiles(anyString(), any(), anyList(), any());
    }

    @Test
    void unchangedMetadataStillReachesTheStoredRow()
    {
        // While GitHub answers "not modified", only the saved detail can tell a row from before they were kept its base branch and file count.
        PrRawDetail raw = new PrRawDetail("Title", "url", "open", "alice", null, REVIEWED_AT, REVIEWED_AT, null, "body", ImmutableList.of(), ImmutableMap.of(),
                ImmutableList.of(), null, false, true, "clean", 4, 2, 1, 0, ImmutableList.of(), "head", "feature", "main", "base");
        FetchedPullRequest pullRequest = pullRequest("open", REVIEWED_AT, null);
        cacheDetail(storedPullRequest(pullRequest), new StoredPrDetail(raw, ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), true),
                new PrDetailFreshness(Optional.of(Instant.EPOCH), Optional.of(Instant.now()), Optional.of(Instant.now()), Optional.of(REVIEWED_AT)));
        when(requests.refresh(session, 20, 7, false)).thenReturn(snapshot(pullRequest, raw));

        service.refreshPullRequestDetailFromRemote(service.prepareRead("owner/repo", 7));

        verify(store).updateDetails(12L, raw);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(longs = {-60, 60})
    void detailRefreshNeverRegressesTheLatestObservedHeadTimestamp(Long commitOffset)
    {
        Instant observedPush = REVIEWED_AT.plusSeconds(3600);
        PullRequest beforeSummary = attentionPullRequest(12, null, null, null, null);
        PullRequest current = attentionPullRequest(12, null, null, observedPush, null);
        List<PrTimelineEvent> timeline = commitOffset == null ? ImmutableList.of() : ImmutableList.of(
                new PrTimelineEvent(1L, "committed", "alice", observedPush.plusSeconds(commitOffset), "Commit", Optional.empty()));
        StoredPrDetail cached = new StoredPrDetail(rawAt(REVIEWED_AT), ImmutableList.of(), timeline, ImmutableList.of(), ImmutableList.of(), false);
        when(store.findByHostingRepository(20, 12)).thenReturn(Optional.of(beforeSummary));
        when(store.findById(12L)).thenReturn(Optional.of(current));
        when(requests.cached(session, 20, 12)).thenReturn(Optional.of(snapshot(pullRequestNumber(12), cached.raw())));
        when(detailStore.find(12L)).thenReturn(Optional.of(cached));
        when(actions.refreshPrCheckRuns(eq("pat"), eq("owner"), eq("repo"), eq("head"), anyList(), any(), any()))
                .thenReturn(new PrCheckRunsFetch(ImmutableList.of(), Optional.empty(), Optional.empty()));

        service.refreshPullRequestChecksFromRemote(service.prepareRead("owner/repo", 12));

        ArgumentCaptor<Instant> pushedAt = ArgumentCaptor.forClass(Instant.class);
        verify(store).updateEnrichment(eq(12L), any(), any(), anyInt(), anyInt(), anyInt(), any(), any(), pushedAt.capture(), any(), anyList(), any(), any(), any(), any());
        assertThat(pushedAt.getValue()).isEqualTo(commitOffset != null && commitOffset > 0 ? observedPush.plusSeconds(commitOffset) : observedPush);
    }

    @Test
    void manualDetailRefreshForcesSharedMetadataRevalidation()
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        IllegalStateException failure = new IllegalStateException("stop after request");
        when(requests.refresh(session, 20, ref.number(), true)).thenThrow(failure);

        assertThatThrownBy(() -> service.refreshAllPullRequestDetailFromRemote(service.prepareRead("owner/repo", 7)))
                .isSameAs(failure);
    }

    @Test
    void detailRefreshAppliesChangedMergeabilityFromThePrEndpoint()
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        FetchedPullRequest conflicted = pullRequest("open", pullRequest().updatedAt(), null, false, "dirty");
        cacheDetail(stored(), new PrDetailFreshness(Optional.of(Instant.EPOCH), Optional.of(Instant.now()), Optional.of(Instant.now()), Optional.of(conflicted.updatedAt())));
        when(requests.refresh(session, 20, ref.number(), false)).thenReturn(snapshot(conflicted, rawAt(pullRequest().updatedAt(), false, "dirty")));

        PullRequestDetail refreshed = service.refreshPullRequestDetailFromRemote(service.prepareRead("owner/repo", 7)).detail();

        assertThat(refreshed.mergeable()).isFalse();
        assertThat(refreshed.mergeableState()).isEqualTo("dirty");
        verify(detailStore, never()).invalidateMetadataAndDiscussion(anyLong());
        verify(gitHub, never()).fetchPrReviews(anyString(), any());
    }

    @Test
    void postsCommentAndPatchesCachedTimeline()
    {
        PrTimelineEvent posted = new PrTimelineEvent(99L, "commented", "me", Instant.now(), "hello", Optional.empty());
        when(writes.createIssueComment("pat", PullRequestRef.of("owner", "repo", 7), "hello"))
                .thenReturn(posted);
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(detailStore.find(12L)).thenReturn(Optional.of(stored()));

        PullRequestDetail detail = service.commentOnPullRequest(service.prepareRead("owner/repo", 7), "hello");

        ArgumentCaptor<StoredPrDetail> saved = ArgumentCaptor.forClass(StoredPrDetail.class);
        verify(detailStore).saveCached(eq(12L), saved.capture());
        assertThat(saved.getValue().timeline()).contains(posted);
        assertThat(detail.recentActivity())
                .extracting(PullRequestDetail.ActivityItem::remoteId)
                .containsExactly(99L);
        verifyNoInteractions(diffStore, gitHub);
    }

    @ParameterizedTest
    @ValueSource(strings = {"comment", "review", "inline", "reply-review"})
    void acceptedCommandClearsRemoteCachesAndSurvivesAFailedRefresh(String kind)
    {
        PullRequestWriter writer = mock(PullRequestWriter.class);
        integrations = integrations(pullRequests(GITHUB, contents, writer, discovery));
        snapshots = new PullRequestSnapshotService(integrations, requests, detailStore, diffStore, new GitCommandRunner());
        service = newService(Clock.systemUTC());
        PrTimelineEvent result = new PrTimelineEvent(null, "system_note", null, null, "Closed", Optional.empty());
        var inline = new InlineReviewComment("file.txt", "/close", 4, "RIGHT", null, null, "head", OptionalLong.empty());
        var reply = new InlineReviewComment("", "/close", 0, null, null, null, null, OptionalLong.of(10));
        List<InlineReviewComment> comments = "reply-review".equals(kind) ? ImmutableList.of(reply) : ImmutableList.of();
        if ("review".equals(kind) || "reply-review".equals(kind)) {
            when(writer.submitReview(any(), eq(7), eq(ReviewVerdict.COMMENT), eq("/close"), eq(comments), eq("head")))
                    .thenReturn(new SubmittedReview(Optional.empty(), ImmutableList.of(result)));
        }
        else if ("inline".equals(kind)) {
            when(writer.createReviewComment(any(), eq(7), eq(inline))).thenReturn(result);
        }
        else {
            when(writer.comment(any(), eq(7), eq("/close"))).thenReturn(result);
        }
        AtomicReference<Optional<StoredPrDetail>> cached = new AtomicReference<>(Optional.of(stored()));
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(detailStore.find(12L)).thenAnswer(ignored -> cached.get());
        doAnswer(ignored -> {
            cached.set(Optional.empty());
            return null;
        }).when(detailStore).clearRemote(12L);
        when(requests.refresh(session, 20, 7, false)).thenThrow(new IllegalStateException("unavailable"));

        PullRequestDetail detail;
        if ("comment".equals(kind)) {
            detail = service.commentOnPullRequest(service.prepareRead("owner/repo", 7), "/close");
        }
        else {
            var posted = "inline".equals(kind) ? service.createReviewComment(service.prepareRead("owner/repo", 7), inline)
                    : service.submitReview(service.prepareRead("owner/repo", 7), 12L, "COMMENT", "/close", comments, "head");
            assertThat(posted.threads()).isEmpty();
            detail = posted.detail();
        }

        assertThat(detail).isNotNull();
        verify(detailStore).clearRemote(12L);
        verify(diffStore).deleteByPrIds(ImmutableSet.of(12L));
        verify(requests).refresh(session, 20, 7, false);
        verify(detailStore, never()).saveCached(anyLong(), any());
        verifyNoInteractions(recent);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void commandOnlyCommentsReturnRefreshedDetailWithoutRecordingAReview(boolean review)
    {
        PullRequestWriter writer = mock(PullRequestWriter.class);
        integrations = integrations(pullRequests(GITHUB, contents, writer, discovery));
        var comment = new InlineReviewComment("file.txt", "/close", 4, "RIGHT", null, null, "head", OptionalLong.empty());
        PrTimelineEvent result = new PrTimelineEvent(null, "system_note", null, null, "Closed", Optional.empty());
        if (review) {
            when(writer.submitReview(any(), eq(7), eq(ReviewVerdict.COMMENT), eq(""), eq(ImmutableList.of(comment)), eq("head")))
                    .thenReturn(new SubmittedReview(Optional.empty(), ImmutableList.of(result)));
        }
        else {
            when(writer.createReviewComment(any(), eq(7), eq(comment))).thenReturn(result);
        }
        PullRequestDetail before = PullRequestDetailMapper.toPullRequestDetail(12L, "owner/repo", 7, stored(), true, Optional.empty());
        PrRawDetail closed = new PrRawDetail(null, null, "closed", null, null, null, REVIEWED_AT, null, "body", ImmutableList.of(), null, ImmutableList.of(), null,
                false, true, "clean", 4, 2, 1, 0, ImmutableList.of(), "head", "feature", "main", "base");
        StoredPrDetail latest = new StoredPrDetail(closed, ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), true);
        PullRequestDetail refreshed = PullRequestDetailMapper.toPullRequestDetail(12L, "owner/repo", 7, latest, true, Optional.empty());
        AtomicReference<PullRequestDetail> detail = new AtomicReference<>(before);
        doAnswer(ignored -> {
            detail.set(refreshed);
            return null;
        }).when(detailStore).clearRemote(12L);
        var requestActions = new PullRequestActions(integrations, store, snapshots, detailStore, viewStateStore, recent, requests,
                route -> detail.get(), route -> Optional.of(12L), route -> {});

        PullRequestRead route = read(PullRequestRef.of("owner", "repo", 7));
        var posted = review ? requestActions.submitReview(route, 12L, "COMMENT", "", ImmutableList.of(comment), "head")
                : requestActions.createReviewComment(route, comment);

        assertThat(posted.detail()).isSameAs(refreshed);
        assertThat(posted.detail().state()).isEqualTo("closed");
        assertThat(posted.threads()).isEmpty();
        verify(detailStore).clearRemote(12L);
        verify(diffStore).deleteByPrIds(ImmutableSet.of(12L));
        verify(detailStore, never()).saveCached(anyLong(), any());
        verifyNoInteractions(recent, viewStateStore);
    }

    @Test
    void postsInlineCommentAndReturnsPatchedCachedTimeline()
    {
        InlineReviewComment comment = new InlineReviewComment("src/Main.java", "Please simplify this", 18, "RIGHT", 16, "RIGHT", "head", OptionalLong.empty());
        PrTimelineEvent posted = new PrTimelineEvent(99L, "review_thread", "me", Instant.now(), null, Optional.empty());
        StoredPrDetail cached = stored();
        cached = new StoredPrDetail(cached.raw(), cached.reviews(), ImmutableList.of(posted), cached.checkRuns(), cached.unavailableSections(), cached.viewerCanWrite());
        when(writes.createReviewComment("pat", PullRequestRef.of("owner", "repo", 7), comment))
                .thenReturn(posted);
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(detailStore.find(12L)).thenReturn(Optional.of(cached));

        PullRequestDetail detail = service.createReviewComment(service.prepareRead("owner/repo", 7), comment).detail();

        ArgumentCaptor<StoredPrDetail> saved = ArgumentCaptor.forClass(StoredPrDetail.class);
        verify(detailStore).saveCached(eq(12L), saved.capture());
        assertThat(saved.getValue().timeline()).containsExactly(posted);
        assertThat(detail.recentActivity())
                .extracting(PullRequestDetail.ActivityItem::remoteId)
                .containsExactly(99L);
        verify(viewStateStore).markReviewed(eq(12L), eq(HandledAction.COMMENTED), eq("head"), any(Instant.class));
        verifyNoInteractions(diffStore, gitHub);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(booleans = {true, false})
    void routesEachSupportedReactionTargetThroughTheViewerCredential(Boolean viewerHasReacted)
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);

        service.toggleReaction(service.prepareRead("owner/repo", 7), " pull_request ", Optional.empty(), " HEART ", Optional.ofNullable(viewerHasReacted));
        service.toggleReaction(service.prepareRead("owner/repo", 7), "issue_comment", Optional.of(41L), "+1", Optional.ofNullable(viewerHasReacted));
        service.toggleReaction(service.prepareRead("owner/repo", 7), "review_comment", Optional.of(42L), "eyes", Optional.ofNullable(viewerHasReacted));

        verify(writes).togglePullRequestReaction("pat", ref, "heart", viewerHasReacted);
        verify(writes).toggleIssueCommentReaction("pat", ref, 41, "+1", viewerHasReacted);
        verify(writes).toggleReviewCommentReaction("pat", ref, 42, "eyes", viewerHasReacted);
    }

    @Test
    void setsKnownReactionStateAndMarksCachedDetailForRefresh()
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        when(writes.toggleIssueCommentReaction("pat", ref, 41, "heart", false)).thenReturn(false);
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));

        assertThat(service.toggleReaction(service.prepareRead("owner/repo", 7), "issue_comment", Optional.of(41L), "heart", Optional.of(false))).isFalse();

        verify(writes).toggleIssueCommentReaction("pat", ref, 41, "heart", false);
        verify(detailStore).invalidateMetadataAndDiscussion(12L);
        verify(diffStore, never()).deleteByPrIds(any());
    }

    @Test
    void preservesCachedDetailWhenReactionWriteFails()
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        when(writes.toggleIssueCommentReaction("pat", ref, 41, "heart", false))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY));
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));

        assertThatThrownBy(() -> service.toggleReaction(service.prepareRead("owner/repo", 7), "issue_comment", Optional.of(41L), "heart", Optional.of(false)))
                .isInstanceOf(ResponseStatusException.class);

        verify(detailStore).invalidateMetadataAndDiscussion(12L);
        verify(diffStore, never()).deleteByPrIds(any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void keepsTheReactionResultWhenLocalInvalidationFails(boolean reacted)
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        when(writes.toggleIssueCommentReaction("pat", ref, 41, "heart", false)).thenReturn(reacted);
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        doThrow(new IllegalStateException("database is locked")).when(detailStore).invalidateMetadataAndDiscussion(12L);

        assertThat(service.toggleReaction(service.prepareRead("owner/repo", 7), "issue_comment", Optional.of(41L), "heart", Optional.of(false))).isEqualTo(reacted);

        verify(writes).toggleIssueCommentReaction("pat", ref, 41, "heart", false);
        verify(detailStore).invalidateMetadataAndDiscussion(12L);
    }

    @Test
    void keepsTheGitHubReactionFailureWhenLocalInvalidationAlsoFails()
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        ResponseStatusException failure = new ResponseStatusException(HttpStatus.FORBIDDEN, "Reaction was refused");
        when(writes.toggleIssueCommentReaction("pat", ref, 41, "heart", false)).thenThrow(failure);
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        doThrow(new IllegalStateException("database is locked")).when(detailStore).invalidateMetadataAndDiscussion(12L);

        assertThatThrownBy(() -> service.toggleReaction(service.prepareRead("owner/repo", 7), "issue_comment", Optional.of(41L), "heart", Optional.of(false))).isSameAs(failure);

        verify(detailStore).invalidateMetadataAndDiscussion(12L);
    }

    @Test
    void updatesTheTitleOnGitHubAndInBothCachedProjections()
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        StoredPrDetail cached = stored();
        PrRawDetail expected = cached.raw().withTitle("Updated title");
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(detailStore.find(12L)).thenReturn(Optional.of(cached));

        service.updateTitle(service.prepareRead("owner/repo", 7), "  Updated title  ");

        var order = inOrder(writes, detailStore, store);
        order.verify(writes).updatePullRequestTitle("pat", ref, "Updated title");
        order.verify(detailStore).saveCached(12L, new StoredPrDetail(expected, cached.reviews(), cached.timeline(), cached.checkRuns(),
                cached.unavailableSections(), cached.viewerCanWrite()));
        order.verify(store).updateTitle(12L, "Updated title");
        verify(recent).pullRequestAction(12L, RecentReason.EDITED, 0);
        verify(detailStore).invalidateMetadataAndDiscussion(12L);
        verify(requests).invalidateRepository(20L, 7);
        verifyNoInteractions(diffStore);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "  "})
    void rejectsEmptyTitlesBeforeWriting(String title)
    {
        assertThatThrownBy(() -> service.updateTitle(service.prepareRead("owner/repo", 7), title)).isInstanceOf(IllegalArgumentException.class);
        verify(store).findIdByRepoAndNumber("owner/repo", 7);
        verifyNoMoreInteractions(store);
        verifyNoInteractions(writes, detailStore, recent);
    }

    @Test
    void preservesTheTitleWhenGitHubRejectsTheEdit()
    {
        ResponseStatusException failure = new ResponseStatusException(HttpStatus.FORBIDDEN);
        doThrow(failure).when(writes).updatePullRequestTitle("pat", PullRequestRef.of("owner", "repo", 7), "Updated title");

        assertThatThrownBy(() -> service.updateTitle(service.prepareRead("owner/repo", 7), "Updated title")).isSameAs(failure);

        verify(store).findIdByRepoAndNumber("owner/repo", 7);
        verifyNoMoreInteractions(store);
        verifyNoInteractions(detailStore, recent);
    }

    @Test
    void updatesDescriptionAndMarksCachedDetailForRefresh()
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));

        service.updateDescription(service.prepareRead("owner/repo", 7), "Updated description");

        verify(writes).updatePullRequestDescription("pat", ref, "Updated description");
        verify(recent).pullRequestAction(12L, RecentReason.EDITED, 0);
        verify(detailStore).invalidateMetadataAndDiscussion(12L);
        verify(diffStore, never()).deleteByPrIds(any());
    }

    @Test
    void rejectsInvalidReactionTargetsAndContentBeforeWriting()
    {
        assertThatThrownBy(() -> service.toggleReaction(service.prepareRead("owner/repo", 7), "pull_request", Optional.empty(), "smile", Optional.empty()))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.toggleReaction(service.prepareRead("owner/repo", 7), "pull_request", Optional.of(41L), "heart", Optional.empty()))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.toggleReaction(service.prepareRead("owner/repo", 7), "issue_comment", Optional.empty(), "heart", Optional.empty()))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.toggleReaction(service.prepareRead("owner/repo", 7), "review_comment", Optional.of(0L), "heart", Optional.empty()))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.toggleReaction(service.prepareRead("owner/repo", 7), "commit", Optional.of(41L), "heart", Optional.empty()))
                .isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(writes);
    }

    @ParameterizedTest
    @CsvSource({"issue_comment, COMMENT, comment:41", "review_comment, COMMENT, review-comment:41", "review, REVIEW_BODY, review:41"})
    void editsACommentOnGitHubBeforePatchingOnlyThatTargetsCachedCopy(String target, RecentTextKind kind, String textKey)
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        // Every cached copy shares id 41, so a patch that ignored the target type would change another body too.
        StoredPrDetail expected = switch (target) {
            case "issue_comment" -> editableDetail("edited", "old reply", "old review");
            case "review_comment" -> editableDetail("old comment", "edited", "old review");
            default -> editableDetail("old comment", "old reply", "edited");
        };
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(detailStore.find(12L)).thenReturn(Optional.of(editableDetail("old comment", "old reply", "old review")));

        PullRequestDetail detail = service.editComment(service.prepareRead("owner/repo", 7), " " + target.toUpperCase(Locale.ROOT) + " ", 41L, "edited");

        var order = inOrder(writes, detailStore);
        switch (target) {
            case "issue_comment" -> order.verify(writes).updateIssueComment("pat", ref, 41L, "edited");
            case "review_comment" -> order.verify(writes).updateReviewComment("pat", ref, 41L, "edited");
            default -> order.verify(writes).updateReviewBody("pat", ref, 41L, "edited");
        }
        order.verify(detailStore).saveCached(12L, expected);
        assertThat(detail).isEqualTo(PullRequestDetailMapper.toPullRequestDetail(12L, "owner/repo", 7, expected, true, Optional.empty()));
        verify(recent).pullRequestAction(12L, RecentReason.EDITED, 0);
        verify(recent).wroteOnPullRequest(12L, kind, textKey, "edited");
        verifyNoMoreInteractions(writes);
        verifyNoInteractions(gitHub, diffStore);
    }

    @Test
    void failedCommentEditLeavesTheCachedDetailAndRecentUntouched()
    {
        ResponseStatusException failure = new ResponseStatusException(HttpStatus.FORBIDDEN, "Must be the comment author");
        doThrow(failure).when(writes).updateReviewComment("pat", PullRequestRef.of("owner", "repo", 7), 41L, "edited");
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(detailStore.find(12L)).thenReturn(Optional.of(stored()));

        assertThatThrownBy(() -> service.editComment(service.prepareRead("owner/repo", 7), "review_comment", 41L, "edited")).isSameAs(failure);

        verify(detailStore, never()).saveCached(anyLong(), any());
        verifyNoInteractions(diffStore, recent);
    }

    @Test
    void keepsAnEditedCommentWhenTheLocalDetailBecomesUnavailableAfterTheWrite()
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        StoredPrDetail cached = editableDetail("old comment", "old reply", "old review");
        AtomicBoolean written = new AtomicBoolean();
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(detailStore.find(12L)).thenAnswer(invocation -> {
            if (written.get()) {
                throw new IllegalStateException("database is locked");
            }
            return Optional.of(cached);
        });
        doAnswer(invocation -> {
            written.set(true);
            return null;
        }).when(writes).updateReviewComment("pat", ref, 41L, "edited");

        PullRequestDetail detail = service.editComment(service.prepareRead("owner/repo", 7), "review_comment", 41L, "edited");

        assertThat(detail).isEqualTo(PullRequestDetailMapper.toPullRequestDetail(12L, "owner/repo", 7, cached, true, Optional.empty()));
        verify(writes).updateReviewComment("pat", ref, 41L, "edited");
        verify(recent).wroteOnPullRequest(12L, RecentTextKind.COMMENT, "review-comment:41", "edited");
        verifyNoInteractions(gitHub);
    }

    @Test
    void readsTheFallbackDetailBeforeEditingSoAFailedReadSendsNothing()
    {
        IllegalStateException failure = new IllegalStateException("database is locked");
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(detailStore.find(12L)).thenThrow(failure);

        assertThatThrownBy(() -> service.editComment(service.prepareRead("owner/repo", 7), "review_comment", 41L, "edited")).isSameAs(failure);

        verifyNoInteractions(writes, recent);
    }

    @Test
    void rejectsInvalidCommentEditsBeforeWriting()
    {
        for (ThrowingCallable edit : ImmutableList.<ThrowingCallable>of(
                () -> service.editComment(service.prepareRead("owner/repo", 7), null, 41L, "edited"),
                () -> service.editComment(service.prepareRead("owner/repo", 7), "review_comment", 41L, " "),
                () -> service.editComment(service.prepareRead("owner/repo", 7), "review_comment", 41L, null))) {
            assertThatThrownBy(edit).isInstanceOf(IllegalArgumentException.class);
        }
        for (ThrowingCallable edit : ImmutableList.<ThrowingCallable>of(
                () -> service.editComment(service.prepareRead("owner/repo", 7), "pull_request", 41L, "edited"),
                () -> service.editComment(service.prepareRead("owner/repo", 7), "issue_comment", 0L, "edited"),
                () -> service.editComment(service.prepareRead("owner/repo", 7), "review", -1L, "edited"))) {
            assertThatThrownBy(edit).isInstanceOfSatisfying(ResponseStatusException.class, failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        }
        verify(store, times(6)).findIdByRepoAndNumber("owner/repo", 7);
        verifyNoMoreInteractions(store);
        verifyNoInteractions(writes, detailStore, recent);
    }

    private static StoredPrDetail editableDetail(String commentBody, String replyBody, String reviewBody)
    {
        PrTimelinePayload thread = PrTimelinePayload.builder()
                .path("a.txt")
                .line(4)
                .side("RIGHT")
                .comments(ImmutableList.of(
                        new PrTimelineComment(40L, "me", null, false, REVIEWED_AT, "root", null, 41L, null, ImmutableList.of()),
                        new PrTimelineComment(41L, "me", null, false, REVIEWED_AT, replyBody, null, 41L, 40L, ImmutableList.of())))
                .build();
        return new StoredPrDetail(
                raw(),
                ImmutableList.of(new PrReviewState(null, "alice", null, false, "APPROVED", null, null, null, null), review(41L, "COMMENTED", reviewBody)),
                ImmutableList.of(
                        new PrTimelineEvent(41L, "commented", "me", REVIEWED_AT, commentBody, Optional.empty()),
                        new PrTimelineEvent(41L, "reviewed", "me", REVIEWED_AT, reviewBody, PrTimelinePayload.builder().state("COMMENTED").build(), Optional.empty()),
                        new PrTimelineEvent(40L, "review_thread", "me", REVIEWED_AT, null, thread, Optional.empty())),
                ImmutableList.of(),
                ImmutableList.of(),
                true);
    }

    @Test
    void closesPullRequestAndInvalidatesDetail()
    {
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        PullRequestRead route = service.prepareRead("owner/repo", 7);

        service.closePullRequest(route);

        verify(writes).closePullRequest("pat", PullRequestRef.of("owner", "repo", 7));
        verify(detailStore).clearRemote(12L);
        verify(applicationContext).publishEvent(new PullRequestEnded(route));
    }

    @Test
    void marksDraftReadyForReviewAndPreservesTheSnapshotForRefresh()
    {
        when(writes.pullRequestNodeId("pat", PullRequestRef.of("owner", "repo", 7))).thenReturn(Optional.of("PR_7"));
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));

        service.markReadyForReview(service.prepareRead("owner/repo", 7));

        verify(writes).pullRequestNodeId("pat", PullRequestRef.of("owner", "repo", 7));
        verify(writes).markReadyForReview("pat", "PR_7");
        verify(requests).invalidateRepository(20L, 7);
        verify(recent).pullRequestAction(12L, RecentReason.EDITED, 0);
        verify(detailStore).invalidateMetadataAndDiscussion(12L);
        verifyNoMoreInteractions(writes, detailStore);
        verifyNoInteractions(diffStore);
    }

    @Test
    void failedReadyForReviewInvalidatesTheSnapshotWithoutRetryingTheWrite()
    {
        when(writes.pullRequestNodeId("pat", PullRequestRef.of("owner", "repo", 7))).thenReturn(Optional.of("PR_7"));
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        ResponseStatusException failure = new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Ready-for-review response is uncertain");
        doThrow(failure).when(writes).markReadyForReview("pat", "PR_7");

        assertThatThrownBy(() -> service.markReadyForReview(service.prepareRead("owner/repo", 7))).isSameAs(failure);

        verify(writes).pullRequestNodeId("pat", PullRequestRef.of("owner", "repo", 7));
        verify(writes).markReadyForReview("pat", "PR_7");
        verify(requests).invalidateRepository(20L, 7);
        verify(detailStore).invalidateMetadataAndDiscussion(12L);
        verifyNoMoreInteractions(writes, detailStore);
        verifyNoInteractions(recent, diffStore);
    }

    @Test
    void rejectsReadyForReviewWhenGitHubReturnsNoNodeId()
    {
        when(writes.pullRequestNodeId("pat", PullRequestRef.of("owner", "repo", 7))).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.markReadyForReview(service.prepareRead("owner/repo", 7)))
                .isInstanceOfSatisfying(ResponseStatusException.class, failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY));

        verify(writes).pullRequestNodeId("pat", PullRequestRef.of("owner", "repo", 7));
        verifyNoMoreInteractions(writes);
        verifyNoInteractions(detailStore, recent);
    }

    @Test
    void deferredReplyUsesTheConfirmedDesktopAccountEvenWhenAnotherAccountReadsTheStoredRequest()
    {
        lenient().when(store.findIdByRepoAndNumber("owner/repo", 7)).thenReturn(Optional.of(12L));
        lenient().when(requests.readingAccounts(ImmutableSet.of(12L))).thenReturn(ImmutableMap.of(12L, ImmutableSet.of(11L)));
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(detailStore.find(12L)).thenReturn(Optional.of(stored()));
        when(writes.replyToReviewComment("pat", PullRequestRef.of("owner", "repo", 7), 99L, "fixed")).thenReturn(reviewComment(100L, 99L));

        HostingAccount viewer = service.desktopViewer();
        assertThat(viewer.id()).isEqualTo(10L);
        service.replyToReviewComment(service.prepareDesktopRead(viewer.id(), "owner/repo", 7), 99L, "fixed");

        verify(writes).replyToReviewComment("pat", PullRequestRef.of("owner", "repo", 7), 99L, "fixed");
        verify(requests, never()).readingAccounts(anySet());
    }

    @Test
    void refusesADeferredReplyAfterTheDesktopAccountChanges()
    {
        assertThatThrownBy(() -> service.prepareDesktopRead(11, "owner/repo", 7))
                .isInstanceOfSatisfying(ResponseStatusException.class, failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verifyNoInteractions(writes, gitHub);
    }

    @Test
    void aReplyWithoutItsStoredThreadReadsThePullRequestAgain()
    {
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(detailStore.find(12L)).thenReturn(Optional.of(stored()));
        when(writes.replyToReviewComment("pat", PullRequestRef.of("owner", "repo", 7), 99L, "fixed")).thenReturn(reviewComment(100L, 99L));

        service.replyToReviewComment("owner/repo", 7, 99L, "fixed");

        verify(writes).replyToReviewComment("pat", PullRequestRef.of("owner", "repo", 7), 99L, "fixed");
        verify(detailStore).clearRemote(12L);
    }

    @Test
    void aReplyJoinsItsStoredThreadFromTheHostsAnswer()
    {
        PrTimelineEvent thread = new PrTimelineEvent(90L, "review_thread", "dana", Instant.now(), null,
                PrTimelinePayload.builder().comments(ImmutableList.of(reviewComment(90L, null))).build(), Optional.empty());
        StoredPrDetail cached = stored();
        cached = new StoredPrDetail(cached.raw(), cached.reviews(), ImmutableList.of(thread), cached.checkRuns(), cached.unavailableSections(), cached.viewerCanWrite());
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(detailStore.find(12L)).thenReturn(Optional.of(cached));
        PrTimelineComment reply = reviewComment(91L, 90L);
        when(writes.replyToReviewComment("pat", PullRequestRef.of("owner", "repo", 7), 90L, "fixed")).thenReturn(reply);

        PullRequestDetail detail = service.replyToReviewComment(service.prepareRead("owner/repo", 7), 90L, "fixed");

        ArgumentCaptor<StoredPrDetail> saved = ArgumentCaptor.forClass(StoredPrDetail.class);
        verify(detailStore).saveCached(eq(12L), saved.capture());
        assertThat(saved.getValue().timeline()).singleElement()
                .satisfies(event -> assertThat(event.payload().comments()).extracting(PrTimelineComment::remoteId).containsExactly(90L, 91L));
        assertThat(detail.recentActivity()).extracting(PullRequestDetail.ActivityItem::remoteId).containsExactly(90L);
        // The host's answer stands in until the next refresh asks the host again; nothing is read again now.
        verify(detailStore, never()).clearRemote(anyLong());
        verifyNoInteractions(diffStore, gitHub);
    }

    private static PrTimelineComment reviewComment(long id, Long inReplyTo)
    {
        return new PrTimelineComment(id, "dana", null, false, Instant.parse("2026-08-21T00:00:00Z"), "Comment " + id, "https://example.com/c/" + id, null, inReplyTo,
                ImmutableList.of());
    }

    @Test
    void changesReviewThreadResolutionAndMarksDetailForRefresh()
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        when(gitHub.findReviewThreadId("pat", ref, 99L)).thenReturn("PRRT_1");
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));

        service.setReviewThreadResolved("owner/repo", 7, 99L, true);

        verify(writes).setReviewThreadResolved("pat", "PRRT_1", true);
        verify(recent).pullRequestAction(12L, RecentReason.EDITED, 0);
        verify(detailStore).invalidateMetadataAndDiscussion(12L);
        verify(diffStore, never()).deleteByPrIds(any());
    }

    @Test
    void submitsReviewVerdictsAndPatchesTheCachedDetail()
    {
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(detailStore.find(12L)).thenReturn(Optional.of(stored()));
        when(writes.submitReview("pat", PullRequestRef.of("owner", "repo", 7), "REQUEST_CHANGES", "Please fix this", ImmutableList.of(), "head"))
                .thenReturn(review(501L, "REQUEST_CHANGES", "Please fix this"));

        PullRequestDetail detail = service.submitReview(service.prepareRead("owner/repo", 7), 12L, "request_changes", "Please fix this", ImmutableList.of(), "head").detail();

        verify(viewStateStore).markReviewed(eq(12L), eq(HandledAction.CHANGES_REQUESTED), eq("head"), any(Instant.class));
        // The submitted review is spliced into the cache, so nothing is thrown away
        // and the caller needs no follow-up fetch.
        verify(gitHub, never()).fetchReviewComments(anyString(), any(), anyLong());
        ArgumentCaptor<StoredPrDetail> saved = ArgumentCaptor.forClass(StoredPrDetail.class);
        verify(detailStore).saveCached(eq(12L), saved.capture());
        assertThat(saved.getValue().reviews()).extracting(PrReviewState::remoteId).contains(501L);
        assertThat(saved.getValue().timeline()).singleElement().satisfies(review -> {
            assertThat(review.remoteId()).isEqualTo(501L);
            assertThat(review.event()).isEqualTo("reviewed");
            assertThat(review.actor()).isEqualTo("me");
            assertThat(review.body()).isEqualTo("Please fix this");
            assertThat(review.payload().state()).isEqualTo("REQUEST_CHANGES");
        });
        assertThat(detail.recentActivity()).singleElement().satisfies(review -> {
            assertThat(review.remoteId()).isEqualTo(501L);
            assertThat(review.eventType()).isEqualTo("reviewed");
            assertThat(review.body()).isEqualTo("Please fix this");
            assertThat(review.payload().state()).isEqualTo("REQUEST_CHANGES");
        });
    }

    @ParameterizedTest
    @CsvSource({"false,true", "true,true", "true,false"})
    void patchesActualSubmissionEventsWithoutInventingAReviewId(boolean approved, boolean commented)
    {
        PullRequestWriter writer = mock(PullRequestWriter.class);
        integrations = integrations(pullRequests(GITHUB, contents, writer, discovery));
        snapshots = new PullRequestSnapshotService(integrations, requests, detailStore, diffStore, new GitCommandRunner());
        service = newService(Clock.systemUTC());
        PrReviewState previous = new PrReviewState(null, "another-reviewer", null, false, "APPROVED", null, null, null, "head");
        PrReviewState approvedReview = new PrReviewState(null, "me", null, false, "APPROVED", null, null, null, "head");
        PrTimelineEvent note = new PrTimelineEvent(51L, "commented", "me", REVIEWED_AT, "Comment", PrTimelinePayload.builder().build(), Optional.empty());
        String body = commented ? "Comment" : "";
        List<PrTimelineEvent> events = commented ? ImmutableList.of(note) : ImmutableList.of();
        StoredPrDetail cached = new StoredPrDetail(raw(), ImmutableList.of(previous), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), true);
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(detailStore.find(12L)).thenReturn(Optional.of(cached));
        when(writer.submitReview(any(), eq(7), any(), eq(body), eq(ImmutableList.of()), eq("head")))
                .thenReturn(new SubmittedReview(approved ? Optional.of(approvedReview) : Optional.empty(), events));

        var posted = service.submitReview(service.prepareRead("owner/repo", 7), 12L, approved ? "APPROVE" : "COMMENT", body, ImmutableList.of(), "head");

        assertThat(posted.reviewId()).isEmpty();
        assertThat(posted.threads()).isEmpty();
        ArgumentCaptor<StoredPrDetail> saved = ArgumentCaptor.forClass(StoredPrDetail.class);
        verify(detailStore).saveCached(eq(12L), saved.capture());
        assertThat(saved.getValue().timeline()).containsExactlyElementsOf(events);
        assertThat(saved.getValue().reviews()).contains(previous);
        assertThat(saved.getValue().reviews()).hasSize(approved ? 2 : 1);
        verify(viewStateStore).markReviewed(eq(12L), eq(approved ? HandledAction.APPROVED : HandledAction.COMMENTED), eq("head"), any(Instant.class));
    }

    @Test
    void approvesTheViewedCommitEvenWhenTheCacheHasANewerHead()
    {
        String viewedCommit = "a".repeat(40);
        String newerCommit = "b".repeat(40);
        PrRawDetail current = new PrRawDetail(null, null, null, null, null, null, REVIEWED_AT, null, "body", ImmutableList.of(), null, ImmutableList.of(), null,
                false, true, "clean", 4, 2, 1, 0, ImmutableList.of(), newerCommit, "feature", "main", "base");
        StoredPrDetail cached = new StoredPrDetail(current, ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), true);
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(detailStore.find(12L)).thenReturn(Optional.of(cached));
        when(writes.submitReview("pat", ref, "APPROVE", "", ImmutableList.of(), viewedCommit))
                .thenReturn(new PrReviewState(501L, "me", null, false, "APPROVED", REVIEWED_AT, "", null, viewedCommit));

        PullRequestService.Posted posted = service.submitReview(service.prepareRead("owner/repo", 7), 12L, "APPROVE", "", ImmutableList.of(), viewedCommit);

        verify(writes).submitReview("pat", ref, "APPROVE", "", ImmutableList.of(), viewedCommit);
        verify(viewStateStore).markReviewed(eq(12L), eq(HandledAction.APPROVED), eq(viewedCommit), any(Instant.class));
        assertThat(posted.detail().headSha()).isEqualTo(newerCommit);
    }

    @Test
    void readsBackTheInlineCommentsAReviewWasSubmittedWith()
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        InlineReviewComment comment = new InlineReviewComment("a.txt", "note", 4, "RIGHT", null, null, "head", OptionalLong.empty());
        PrTimelineEvent thread = new PrTimelineEvent(901L, "review_thread", "me", REVIEWED_AT, null, Optional.empty());
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(detailStore.find(12L)).thenReturn(Optional.of(stored()));
        when(writes.submitReview("pat", ref, "COMMENT", "", ImmutableList.of(comment), "head"))
                .thenReturn(review(502L, "COMMENTED", ""));
        when(gitHub.fetchReviewComments("pat", ref, 502L)).thenReturn(ImmutableList.of(thread));

        service.submitReview(service.prepareRead("owner/repo", 7), 12L, "comment", "", ImmutableList.of(comment), "head");

        ArgumentCaptor<StoredPrDetail> saved = ArgumentCaptor.forClass(StoredPrDetail.class);
        verify(detailStore).saveCached(eq(12L), saved.capture());
        assertThat(saved.getValue().timeline()).extracting(PrTimelineEvent::remoteId).contains(901L);
        assertThat(saved.getValue().reviews()).extracting(PrReviewState::remoteId).contains(502L);
    }

    @Test
    void submitsRepliesToTheirExistingThreadsAndRefreshesTheWholeDiscussion()
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        InlineReviewComment reply = new InlineReviewComment("a.txt", "Reply", 1, "RIGHT", null, null, null, OptionalLong.of(61));
        PrTimelineEvent thread = new PrTimelineEvent(61L, "review_thread", "me", REVIEWED_AT, null, Optional.empty());
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(detailStore.find(12L)).thenReturn(Optional.of(stored()));
        when(gitHub.findReviewThreadIds("pat", ref, ImmutableSet.of(61L))).thenReturn(ImmutableMap.of(61L, "PRRT_61"));
        when(writes.submitReviewWithReplies("pat", ref, "COMMENT", "", ImmutableList.of(reply), ImmutableMap.of(61L, "PRRT_61"), "head"))
                .thenReturn(review(502L, "COMMENTED", ""));
        when(gitHub.fetchPrReviewThreads("pat", ref)).thenReturn(ImmutableList.of(thread));

        service.submitReview(service.prepareRead("owner/repo", 7), 12L, "COMMENT", "", ImmutableList.of(reply), "head");

        verify(gitHub, never()).fetchReviewComments(anyString(), any(), anyLong());
        verify(writes, never()).replyToReviewComment(anyString(), any(), anyLong(), anyString());
        ArgumentCaptor<StoredPrDetail> saved = ArgumentCaptor.forClass(StoredPrDetail.class);
        verify(detailStore).saveCached(eq(12L), saved.capture());
        assertThat(saved.getValue().timeline()).extracting(PrTimelineEvent::remoteId).contains(61L);
    }

    @Test
    void marksACommentReviewAsHandled()
    {
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(detailStore.find(12L)).thenReturn(Optional.of(stored()));
        when(writes.submitReview("pat", PullRequestRef.of("owner", "repo", 7), "COMMENT", "Looks good with one note", ImmutableList.of(), "head"))
                .thenReturn(review(503L, "COMMENTED", "Looks good with one note"));

        service.submitReview(service.prepareRead("owner/repo", 7), 12L, "comment", "Looks good with one note", ImmutableList.of(), "head");

        verify(viewStateStore).markReviewed(eq(12L), eq(HandledAction.COMMENTED), eq("head"), any(Instant.class));
    }

    @Test
    void keepsASubmittedReviewWhenItsCommentsCannotBeReadBack()
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        InlineReviewComment comment = new InlineReviewComment("a.txt", "note", 4, "RIGHT", null, null, "head", OptionalLong.empty());
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(detailStore.find(12L)).thenReturn(Optional.of(stored()));
        when(writes.submitReview("pat", ref, "COMMENT", "", ImmutableList.of(comment), "head")).thenReturn(review(502L, "COMMENTED", ""));
        when(gitHub.fetchReviewComments("pat", ref, 502L)).thenThrow(new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS));

        PullRequestService.Posted posted = service.submitReview(service.prepareRead("owner/repo", 7), 12L, "comment", "", ImmutableList.of(comment), "head");

        assertThat(posted.reviewId()).hasValue(502L);
        assertThat(posted.threads()).isEmpty();
        ArgumentCaptor<StoredPrDetail> saved = ArgumentCaptor.forClass(StoredPrDetail.class);
        verify(detailStore).saveCached(eq(12L), saved.capture());
        assertThat(saved.getValue().reviews()).extracting(PrReviewState::remoteId).contains(502L);
        verify(viewStateStore).markReviewed(eq(12L), eq(HandledAction.COMMENTED), eq("head"), any(Instant.class));
    }

    @Test
    void keepsAPostedCommentWhenTheLocalCopyCannotBeUpdated()
    {
        InlineReviewComment comment = new InlineReviewComment("src/Main.java", "Please simplify this", 18, "RIGHT", null, null, "head", OptionalLong.empty());
        PrTimelineEvent posted = new PrTimelineEvent(99L, "review_thread", "me", Instant.now(), null, Optional.empty());
        when(writes.createReviewComment("pat", PullRequestRef.of("owner", "repo", 7), comment)).thenReturn(posted);
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(detailStore.find(12L)).thenReturn(Optional.of(stored()));
        doThrow(new IllegalStateException("database is locked")).when(detailStore).saveCached(eq(12L), any());

        PullRequestService.Posted result = service.createReviewComment(service.prepareRead("owner/repo", 7), comment);

        assertThat(result.threads()).containsExactly(posted);
        assertThat(result.detail().recentActivity()).isEmpty();
    }

    @Test
    void keepsAPostedReplyWhenTheReloadFails()
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        InlineReviewComment reply = new InlineReviewComment("a.txt", "Reply", 1, "RIGHT", null, null, "head", OptionalLong.of(61));
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        // The reply drops the cached detail, so the reload goes to GitHub.
        when(detailStore.find(12L)).thenReturn(Optional.of(stored()), Optional.empty());
        when(requests.refresh(session, 20, ref.number(), false)).thenThrow(new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS));
        when(writes.replyToReviewComment("pat", ref, 61L, "Reply")).thenReturn(reviewComment(62L, 61L));

        PullRequestService.Posted result = service.createReviewComment(service.prepareRead("owner/repo", 7), reply);

        verify(writes).replyToReviewComment("pat", ref, 61L, "Reply");
        assertThat(result.detail().body()).isEqualTo("body");
        assertThat(result.threads()).isEmpty();
    }

    @Test
    void readsTheFallbackDetailBeforeWritingSoAFailedReadSendsNothing()
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        ResponseStatusException limited = new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        when(requests.refresh(session, 20, ref.number(), false)).thenThrow(limited);

        assertThatThrownBy(() -> service.submitReview(service.prepareRead("owner/repo", 7), 12L, "comment", "Looks good", ImmutableList.of(), "head")).isSameAs(limited);

        verifyNoInteractions(writes);
    }

    private static PrReviewState review(long remoteId, String state, String body)
    {
        return new PrReviewState(remoteId, "me", null, false, state, REVIEWED_AT, body, null, "head");
    }

    @Test
    void rejectsOneReviewCarryingCommentsFromDifferentCommits()
    {
        List<InlineReviewComment> comments = ImmutableList.of(
                new InlineReviewComment("a.txt", "note", 4, "RIGHT", null, null, "older", OptionalLong.empty()),
                new InlineReviewComment("b.txt", "note", 9, "RIGHT", null, null, "head", OptionalLong.empty()));

        assertThatThrownBy(() -> service.submitReview(service.prepareRead("owner/repo", 7), 12L, "COMMENT", "", comments, "head"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("comments written on one commit");
        verify(writes, never()).submitReview(anyString(), any(), anyString(), anyString(), anyList(), anyString());
    }

    @Test
    void rejectsCommentReviewWithoutBody()
    {
        assertThatThrownBy(() -> service.submitReview(service.prepareRead("owner/repo", 7), 12L, "COMMENT", " ", ImmutableList.of(), "head"))
                .isInstanceOf(ResponseStatusException.class);
        verify(writes, never()).submitReview(anyString(), any(), anyString(), anyString(), anyList(), anyString());
    }

    @ParameterizedTest
    @CsvSource({"squash,squash", "default,rebase", "default,squash", "rebase,rebase"})
    void mergesDirectlyWhenNoQueueIsConfigured(String strategy, String method)
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        // A default merge lands by the method the repository allows, rebase first.
        if (strategy.equals("default")) {
            when(writes.mergeMethod("pat", ref)).thenReturn(method);
        }
        when(writes.mergePullRequest(eq("pat"), eq(ref), anyString(), anyString()))
                .thenReturn(new MergeResult("sha", true, "merged"));

        PullRequestRead route = service.prepareRead("owner/repo", 7);
        MergeResult result = service.mergePullRequest(route, 12L, strategy, "displayed-head");

        assertThat(result.merged()).isTrue();
        verify(applicationContext).publishEvent(new PullRequestEnded(route));
        verify(writes).mergePullRequest("pat", ref, method, "displayed-head");
        verify(store).setMonitored(12L, false);
        verify(viewStateStore).markReviewed(eq(12L), eq(HandledAction.MERGED), eq("displayed-head"), any(Instant.class));
        verify(detailStore).invalidateMetadataAndDiscussion(12L);
        verifyNoInteractions(diffStore);
    }

    @Test
    void keepsALandedMergeWhenTheLocalCopyCannotBeUpdated()
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(writes.mergePullRequest(eq("pat"), eq(ref), anyString(), anyString()))
                .thenReturn(new MergeResult("sha", true, "merged"));
        doThrow(new IllegalStateException("database is locked")).when(viewStateStore).markReviewed(anyLong(), any(), any(), any());

        MergeResult result = service.mergePullRequest(service.prepareRead("owner/repo", 7), 12L, "rebase", "displayed-head");

        assertThat(result.merged()).isTrue();
        verify(writes).mergePullRequest(eq("pat"), eq(ref), anyString(), anyString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"rebase", "queue", "when-ready"})
    void rejectsMissingMergeHeadBeforeWriting(String strategy)
    {
        assertThatThrownBy(() -> service.mergePullRequest(service.prepareRead("owner/repo", 7), 12L, strategy, " "))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(writes);
    }

    @ParameterizedTest
    @CsvSource({"squash,false", "squash,true", "rebase,false", "rebase,true", "queue,false", "queue,true", "when-ready,false", "when-ready,true"})
    void rejectsMergeWithoutTheMatchingStoredIdentity(String strategy, boolean collidingRequest)
    {
        if (collidingRequest) {
            PullRequest other = rowWithId(99);
            when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(other));
        }

        assertThatThrownBy(() -> service.mergePullRequest(service.prepareRead("owner/repo", 7), 12L, strategy, "displayed-head"))
                .isInstanceOfSatisfying(ResponseStatusException.class, failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));

        verifyNoInteractions(detailStore, writes, gitHub, actions, viewStateStore, recent, diffStore);
    }

    @Test
    void doesNotMarkReviewedOrEnqueueWhenTheMergeHeadChanged()
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(writes.mergePullRequest(eq("pat"), eq(ref), anyString(), anyString()))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Head changed"));

        assertThatThrownBy(() -> service.mergePullRequest(service.prepareRead("owner/repo", 7), 12L, "rebase", "displayed-head"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Head changed");
        verify(writes).mergePullRequest("pat", ref, "rebase", "displayed-head");
        verifyNoMoreInteractions(writes);
        verifyNoInteractions(viewStateStore, recent);
    }

    @Test
    void enqueuesWhenGitHubRequiresMergeQueue()
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(writes.mergePullRequest(eq("pat"), eq(ref), anyString(), anyString()))
                .thenThrow(new ResponseStatusException(HttpStatus.METHOD_NOT_ALLOWED, "Merge queue is required"));
        when(writes.pullRequestNodeId("pat", ref)).thenReturn(Optional.of("PR_1"));
        when(writes.enqueuePullRequest("pat", "PR_1", "displayed-head")).thenReturn(MergeResult.enqueued("queued"));

        MergeResult result = service.mergePullRequest(service.prepareRead("owner/repo", 7), 12L, "squash", "displayed-head");

        assertThat(result.queued()).isTrue();
        // It ends once the queue merges it, which a refresh sees.
        verifyNoInteractions(applicationContext);
        verify(store, never()).setMonitored(anyLong(), anyBoolean());
        verify(viewStateStore, never()).markReviewed(anyLong(), any(HandledAction.class), any(), any(Instant.class));
        verify(detailStore).invalidateMetadataAndDiscussion(12L);
        verifyNoMoreInteractions(detailStore);
        verifyNoInteractions(diffStore, gitHub, actions);
    }

    @Test
    void enqueuesDirectlyForQueueAction()
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(writes.pullRequestNodeId("pat", ref)).thenReturn(Optional.of("PR_1"));
        when(writes.enqueuePullRequest("pat", "PR_1", "displayed-head")).thenReturn(MergeResult.enqueued("queued"));

        MergeResult result = service.mergePullRequest(service.prepareRead("owner/repo", 7), 12L, "queue", "displayed-head");

        assertThat(result.queued()).isTrue();
        verify(writes, never()).mergePullRequest(anyString(), any(), anyString(), anyString());
        verify(viewStateStore, never()).markReviewed(anyLong(), any(HandledAction.class), any(), any(Instant.class));
        verify(detailStore).invalidateMetadataAndDiscussion(12L);
        verifyNoMoreInteractions(detailStore);
        verifyNoInteractions(diffStore, gitHub, actions);
    }

    @Test
    void rejectsAnUnknownMergeStrategyInsteadOfRebasing()
    {
        assertThatThrownBy(() -> service.mergePullRequest(service.prepareRead("owner/repo", 7), 12L, "fast-forward", "displayed-head"))
                .isInstanceOfSatisfying(ResponseStatusException.class, failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST))
                .hasMessageContaining("unsupported merge strategy");

        verifyNoInteractions(writes);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void schedulesManualMergeWithoutRequiringChecksToFinish(boolean queued)
    {
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        MergeResult accepted = queued ? MergeResult.enqueued("queued") : MergeResult.autoMergeEnabled("Waiting for required checks");
        when(writes.mergeWhenReady("pat", ref, "displayed-head")).thenReturn(accepted);

        MergeResult result = service.mergePullRequest(service.prepareRead("owner/repo", 7), 12L, "when-ready", "displayed-head");

        assertThat(result).isEqualTo(accepted);
        verify(writes).mergeWhenReady("pat", ref, "displayed-head");
        verify(writes, never()).mergePullRequest(anyString(), any(), anyString(), anyString());
        verify(writes, never()).enqueuePullRequest(anyString(), anyString(), anyString());
        verify(detailStore).invalidateMetadataAndDiscussion(12L);
        verifyNoMoreInteractions(detailStore);
        verifyNoInteractions(diffStore, gitHub, actions, viewStateStore, recent);
    }

    @ParameterizedTest
    @CsvSource({"409,Head changed", "502,Response lost"})
    void refreshesManualMergeStatusAfterARejectedOrUncertainRequest(int status, String reason)
    {
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(writes.mergeWhenReady("pat", PullRequestRef.of("owner", "repo", 7), "displayed-head"))
                .thenThrow(new ResponseStatusException(HttpStatus.valueOf(status), reason));

        assertThatThrownBy(() -> service.mergePullRequest(service.prepareRead("owner/repo", 7), 12L, "when-ready", "displayed-head"))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining(reason);

        verify(writes, never()).mergePullRequest(anyString(), any(), anyString(), anyString());
        verify(writes, never()).enqueuePullRequest(anyString(), anyString(), anyString());
        verify(detailStore).invalidateMetadataAndDiscussion(12L);
        verifyNoInteractions(diffStore, viewStateStore, recent);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void stopsScheduledMergeWithoutMergingOrDiscardingCachedDiffs(boolean autoMerge)
    {
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(writes.pullRequestNodeId("pat", PullRequestRef.of("owner", "repo", 7))).thenReturn(Optional.of("PR_1"));

        service.removeFromMergeQueue(service.prepareRead("owner/repo", 7), autoMerge);

        if (autoMerge) {
            verify(writes).disablePullRequestAutoMerge("pat", "PR_1");
            verify(writes, never()).dequeuePullRequest(anyString(), anyString());
        }
        else {
            verify(writes).dequeuePullRequest("pat", "PR_1");
            verify(writes, never()).disablePullRequestAutoMerge(anyString(), anyString());
        }
        verify(writes, never()).mergePullRequest(anyString(), any(), anyString(), anyString());
        verify(detailStore).invalidateMetadataAndDiscussion(12L);
        verifyNoMoreInteractions(detailStore);
        verifyNoInteractions(diffStore, viewStateStore);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void invalidatesQueueStatusAfterAnUncertainRemoval(boolean autoMerge)
    {
        when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(storedPullRequest()));
        when(writes.pullRequestNodeId("pat", PullRequestRef.of("owner", "repo", 7))).thenReturn(Optional.of("PR_1"));
        if (autoMerge) {
            doThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Response lost")).when(writes).disablePullRequestAutoMerge("pat", "PR_1");
        }
        else {
            doThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Response lost")).when(writes).dequeuePullRequest("pat", "PR_1");
        }

        assertThatThrownBy(() -> service.removeFromMergeQueue(service.prepareRead("owner/repo", 7), autoMerge))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Response lost");

        verify(detailStore).invalidateMetadataAndDiscussion(12L);
        verifyNoInteractions(diffStore, viewStateStore);
    }

    @Test
    void readsDiffFilesFromLocalStore()
    {
        List<DiffFile> files = ImmutableList.of(new DiffFile("a.txt", "modified", 1, 0, "+line"));
        hostedRows.put(hostedKey(20, 7), storedPullRequest());
        when(diffStore.find(12L, null, null))
                .thenReturn(Optional.of(new StoredPrDiff(files, ImmutableList.of())));

        assertThat(service.getPullRequestDiffFiles(service.prepareRead("owner/repo", 7), null, null)).isEqualTo(files);

        verify(gitHub, never()).fetchPrDiffFiles(anyString(), any(), anyList(), any());
    }

    @Test
    void doesNotTreatEveryRepositoryPullRequestAsAReviewRequest()
    {
        assertThat(pullRequest().withViewerOrigin("me").origin())
                .isEqualTo(PullRequest.Origin.OTHER);
    }

    @ParameterizedTest
    @CsvSource({"APPROVED,false", "COMMENTED,true", "CHANGES_REQUESTED,true"})
    void preservesApprovalWhenTheHeadChanges(HandledAction action, boolean needsReview)
    {
        PrViewState reviewed = new PrViewState(12L, REVIEWED_AT, REVIEWED_AT, action, "previous-head");

        assertThat(PullRequestAttention.needsReviewAgain(storedPullRequest(), stored(), "me", reviewed)).isEqualTo(needsReview);
    }

    @ParameterizedTest
    @CsvSource({"APPROVED,false", "COMMENTED,true", "CHANGES_REQUESTED,true"})
    void preservesApprovalWhenTheAuthorReplies(HandledAction action, boolean needsReview)
    {
        PrViewState reviewed = new PrViewState(12L, REVIEWED_AT, REVIEWED_AT, action, "head");
        PrTimelinePayload thread = PrTimelinePayload.builder()
                .comments(ImmutableList.of(
                        new PrTimelineComment(40L, "me", null, false, REVIEWED_AT, "Question", null, 41L, null, ImmutableList.of()),
                        new PrTimelineComment(41L, "alice", null, false, REVIEWED_AT.plusSeconds(60), "Answer", null, 41L, 40L, ImmutableList.of())))
                .build();
        StoredPrDetail detail = new StoredPrDetail(raw(), ImmutableList.of(),
                ImmutableList.of(new PrTimelineEvent(40L, "review_thread", "me", REVIEWED_AT, null, thread, Optional.empty())),
                ImmutableList.of(), ImmutableList.of(), true);

        assertThat(PullRequestAttention.needsReviewAgain(storedPullRequest(), detail, "me", reviewed)).isEqualTo(needsReview);
    }

    @ParameterizedTest
    @CsvSource({"ME,true", "another-reviewer,false", ",true"})
    void reopensApprovalOnlyWhenTheViewerIsRequestedAgainOrDismissed(String requestedReviewer, boolean needsReview)
    {
        Instant changedAt = REVIEWED_AT.plusSeconds(60);
        PrViewState reviewed = new PrViewState(12L, REVIEWED_AT, REVIEWED_AT, HandledAction.APPROVED, "head");
        PrRawDetail raw = new PrRawDetail(null, null, "open", "alice", null, null, changedAt, null, "body", ImmutableList.of(), null, ImmutableList.of(), null,
                false, true, "clean", 4, 2, 1, 1, ImmutableList.of("me"), "head", "feature", "main", "base");
        StoredPrDetail detail = new StoredPrDetail(raw,
                requestedReviewer != null ? ImmutableList.of() : ImmutableList.of(new PrReviewState(1L, "me", null, false, "DISMISSED", changedAt, null, null, "head")),
                requestedReviewer == null ? ImmutableList.of() : ImmutableList.of(new PrTimelineEvent(1L, "review_requested", "alice", changedAt, null,
                        PrTimelinePayload.builder().requestedReviewer(requestedReviewer).build(), Optional.empty())),
                ImmutableList.of(), ImmutableList.of(), true);

        assertThat(PullRequestAttention.needsReviewAgain(storedPullRequest(), detail, "me", reviewed)).isEqualTo(needsReview);
    }

    @ParameterizedTest
    @ValueSource(ints = {10, 30})
    void warmsOnlyTheConfiguredNewestDetailsPerRepository(int limit)
    {
        service = spy(service);
        List<PullRequest> rows = IntStream.rangeClosed(1, 70).mapToObj(number -> {
            FetchedPullRequest row = pullRequestNumber(number);
            return storedPullRequest(new FetchedPullRequest(row.remoteId(), number <= 35 ? "owner/repo" : "owner/second", row.number(), row.title(), row.author(), row.htmlUrl(),
                    row.createdAt(), row.updatedAt(), row.origin(), row.labels(), row.labelColors(), row.draft(), row.state(), row.closedAt(), row.mergedAt(),
                    row.requestedReviewers(), row.mergeable(), row.mergeableState(), row.headRef()));
        }).toList();
        when(store.findAttentionCandidates()).thenReturn(rows);
        when(detailStore.findFreshness(anySet()))
                .thenReturn(ImmutableMap.of(12L, new PrDetailFreshness(Optional.of(Instant.EPOCH), Optional.empty(), Optional.empty(), Optional.empty())));
        doReturn(null).when(service).refreshPullRequestDetailFromRemote(anyString(), anyInt(), eq(Duration.ofMinutes(10)));

        service.warmRecentDetails(limit);

        ArgumentCaptor<Integer> first = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<Integer> second = ArgumentCaptor.forClass(Integer.class);
        verify(service, times(limit)).refreshPullRequestDetailFromRemote(eq("owner/repo"), first.capture(), eq(Duration.ofMinutes(10)));
        verify(service, times(limit)).refreshPullRequestDetailFromRemote(eq("owner/second"), second.capture(), eq(Duration.ofMinutes(10)));
        assertThat(first.getAllValues()).containsExactlyElementsOf(IntStream.iterate(35, value -> value - 1).limit(limit).boxed().toList());
        assertThat(second.getAllValues()).containsExactlyElementsOf(IntStream.iterate(70, value -> value - 1).limit(limit).boxed().toList());
        verifyNoInteractions(gitHub, actions);
    }

    @Test
    void warmsAtMostTenNeverFetchedDetailsPerPass()
    {
        service = spy(service);
        List<PullRequest> rows = IntStream.rangeClosed(1, 30).mapToObj(number -> storedPullRequest(pullRequestNumber(number))).toList();
        when(store.findAttentionCandidates()).thenReturn(rows);
        doReturn(null).when(service).refreshPullRequestDetailFromRemote(anyString(), anyInt(), eq(Duration.ofMinutes(10)));

        service.warmRecentDetails(30);

        verify(service, times(10)).refreshPullRequestDetailFromRemote(anyString(), anyInt(), eq(Duration.ofMinutes(10)));
    }

    @Test
    void discussionSourceChangeRefreshesCommentsEvenWhenPrMetadataReturnsNotModified()
    {
        cacheDetail(stored(), new PrDetailFreshness(Optional.of(Instant.EPOCH), Optional.of(Instant.now()), Optional.of(Instant.now()), Optional.of(pullRequest().updatedAt())));
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        Instant sourceAt = pullRequest().updatedAt().plusSeconds(30);
        when(store.findDiscussionActivityAt(12L)).thenReturn(Optional.of(sourceAt));
        when(requests.refresh(session, 20, ref.number(), false)).thenReturn(snapshot(pullRequest()));
        PrTimelineEvent comment = new PrTimelineEvent(3L, "commented", "alice", sourceAt, "New reply", Optional.empty());
        when(gitHub.fetchPrIssueComments("pat", ref)).thenReturn(ImmutableList.of(comment));

        PullRequestService.DetailRefresh result = service.refreshPullRequestDetailFromRemote(service.prepareRead("owner/repo", 7));

        assertThat(result.full()).isTrue();
        verify(detailStore).saveDiscussion(eq(12L), any(), eq(sourceAt));
        verify(gitHub).fetchPrIssueComments("pat", ref);
        verify(gitHub, never()).fetchPrDiffFiles(anyString(), any(), anyList(), any());
        verifyNoInteractions(actions);
    }

    @Test
    void freshUnchangedWarmDetailsMakeNoRemoteRequests()
    {
        cacheDetail(stored(), freshTimes());

        service.refreshPullRequestDetailFromRemote("owner/repo", 7, Duration.ofMinutes(10));

        verifyNoInteractions(gitHub, actions, accounts);
        verify(detailStore, never()).saveDiscussion(anyLong(), any(), any());
        verify(diffStore, never()).saveDefault(anyLong(), any(), any());
    }

    @ParameterizedTest
    @CsvSource({"OTHER, open", "AUTHORED, closed"})
    void warmingLeavesAQuietUntimedPullRequestUntilActivity(PullRequest.Origin origin, String state)
    {
        Instant stale = Instant.now().minus(Duration.ofMinutes(31));
        PullRequest row = storedPullRequest(pullRequest(state, pullRequest().updatedAt(), null).withOrigin(origin));
        cacheDetail(row, stored(), new PrDetailFreshness(Optional.of(stale), Optional.of(stale), Optional.of(stale), Optional.of(row.updatedAt())));

        service.refreshPullRequestDetailFromRemote("owner/repo", 7, Duration.ofMinutes(10));

        verifyNoInteractions(gitHub, actions, accounts);
    }

    @ParameterizedTest
    @CsvSource({"60, 2, 0", "600, 11, 0", "60, 31, 1", "600, 31, 1", "60, -1, 1"})
    void quietDiscussionsUseTheirOwnReconciliationInterval(long freshnessSeconds, long discussionAgeMinutes, int expectedFetches)
    {
        Instant now = Instant.now();
        Optional<Instant> discussionAt = discussionAgeMinutes < 0 ? Optional.empty() : Optional.of(now.minus(Duration.ofMinutes(discussionAgeMinutes)));
        cacheDetail(stored(), new PrDetailFreshness(Optional.of(now), discussionAt, Optional.of(now), Optional.of(pullRequest().updatedAt())));

        service.refreshPullRequestDetailFromRemote("owner/repo", 7, Duration.ofSeconds(freshnessSeconds));

        verify(gitHub, times(expectedFetches)).fetchPrIssueComments("pat", PullRequestRef.of("owner", "repo", 7));
        verify(detailStore, times(expectedFetches)).saveDiscussion(eq(12L), any(), eq(pullRequest().updatedAt()));
        verify(requests, never()).refresh(any(), anyLong(), anyInt(), anyBoolean());
        verifyNoInteractions(actions);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void quietWarmReconcileAsksWithEtagsBeforeRereadingTheDiscussion(boolean unchanged)
    {
        Instant now = Instant.now();
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        cacheDetail(stored(), new PrDetailFreshness(Optional.of(now), Optional.of(now.minus(Duration.ofMinutes(31))), Optional.of(now), Optional.of(pullRequest().updatedAt())));
        Map<String, String> etags = ImmutableMap.of("timeline", "\"t1\"");
        when(detailStore.findDiscussionEtags(12L)).thenReturn(etags);
        when(gitHub.probeDiscussion("pat", ref, etags)).thenReturn(new DiscussionProbe(
                unchanged ? ImmutableSet.of() : ImmutableSet.of(StoredPrDetail.COMMENTS, StoredPrDetail.REVIEW_THREADS), ImmutableMap.of("timeline", "\"t2\"")));

        service.refreshPullRequestDetailFromRemote("owner/repo", 7, Duration.ofSeconds(60));
        service.refreshPullRequestDetailFromRemote("owner/repo", 7, Duration.ofSeconds(60));

        // Either way the discussion counts as validated, so the second pass asks nothing.
        verify(gitHub).probeDiscussion("pat", ref, etags);
        verify(detailStore).saveDiscussion(eq(12L), any(), eq(pullRequest().updatedAt()));
        verify(gitHub, times(unchanged ? 0 : 1)).fetchPrIssueComments("pat", ref);
        verify(gitHub, times(unchanged ? 0 : 1)).fetchPrReviewThreads("pat", ref);
        verify(detailStore, times(unchanged ? 0 : 1)).updateDiscussionEtags(12L, ImmutableMap.of("timeline", "\"t2\""));
    }

    @Test
    void activityWithoutAPushReadsOnlyTheSectionsThatMovedAndKeepsTheirEtags()
    {
        Instant now = Instant.now();
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        // The discussion was read a minute ago; a comment arrived since.
        cacheDetail(stored(), new PrDetailFreshness(Optional.of(now), Optional.of(now.minus(Duration.ofMinutes(1))), Optional.of(now), Optional.of(pullRequest().updatedAt())));
        when(store.findDiscussionActivityAt(12L)).thenReturn(Optional.of(pullRequest().updatedAt().plusSeconds(30)));
        Map<String, String> etags = ImmutableMap.of("comments", "\"c1\"");
        when(detailStore.findDiscussionEtags(12L)).thenReturn(etags);
        when(gitHub.probeDiscussion("pat", ref, etags)).thenReturn(new DiscussionProbe(ImmutableSet.of(StoredPrDetail.COMMENTS), ImmutableMap.of("comments", "\"c2\"")));

        service.refreshPullRequestDetailFromRemote("owner/repo", 7, Duration.ofSeconds(60));

        verify(gitHub).fetchPrIssueComments("pat", ref);
        verify(gitHub, never()).fetchPrReviews("pat", ref);
        verify(gitHub, never()).fetchPrReviewThreads("pat", ref);
        verify(gitHub, never()).fetchPrCommits("pat", ref);
        verify(detailStore).saveDiscussion(eq(12L), any(), eq(pullRequest().updatedAt().plusSeconds(30)));
        verify(detailStore).updateDiscussionEtags(12L, ImmutableMap.of("comments", "\"c2\""));
    }

    @ParameterizedTest
    @CsvSource({"open, quiet, 1, 1", "merged, quiet, 0, 0", "closed, quiet, 0, 0", "merged, monitored, 1, 1", "merged, pending, 0, 1", "merged, activity, 1, 0"})
    void warmingLeavesSettledPullRequestsUntilActivityOrOpening(String state, String variant, int warmDiscussions, int warmChecks)
    {
        Instant now = Instant.now();
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        PullRequest row = storedPullRequest(state, pullRequest().updatedAt(), null);
        List<PrCheckRunState> checks = variant.equals("pending")
                ? ImmutableList.of(new PrCheckRunState(1L, "build", "in_progress", null, null, "check_run", null, null))
                : stored().checkRuns();
        // Fresh metadata, with a discussion and checks that are past the warm pass's windows.
        PrDetailFreshness times = new PrDetailFreshness(
                Optional.of(now), Optional.of(now.minus(Duration.ofMinutes(31))), Optional.of(now.minus(Duration.ofMinutes(11))), Optional.of(row.updatedAt()));
        cacheDetail(variant.equals("monitored") ? monitored(row) : row, new StoredPrDetail(raw(), stored().reviews(), ImmutableList.of(), checks, ImmutableList.of(), true), times);
        when(store.findAttentionCandidates()).thenReturn(ImmutableList.of(row));
        if (variant.equals("activity")) {
            when(store.findDiscussionActivityAt(12L)).thenReturn(Optional.of(row.updatedAt().plusSeconds(30)));
        }
        when(actions.refreshPrCheckRuns(eq("pat"), eq("owner"), eq("repo"), eq("head"), anyList(), any(), any()))
                .thenReturn(new PrCheckRunsFetch(checks, Optional.of("checks"), Optional.of("statuses")));

        service.warmRecentDetails(30);

        verify(gitHub, times(warmDiscussions)).fetchPrIssueComments("pat", ref);
        verify(actions, times(warmChecks)).refreshPrCheckRuns(eq("pat"), eq("owner"), eq("repo"), eq("head"), anyList(), any(), any());

        // Opening reconciles whatever the warm pass left, and only that.
        service.refreshOpenedPullRequestDetailFromRemote(service.prepareRead("owner/repo", 7));

        verify(gitHub).fetchPrIssueComments("pat", ref);
        verify(actions).refreshPrCheckRuns(eq("pat"), eq("owner"), eq("repo"), eq("head"), anyList(), any(), any());
        verify(requests, never()).refresh(any(), anyLong(), anyInt(), anyBoolean());
    }

    @Test
    void asksForChecksWhileTheDiscussionIsReadAndSavesThemAfterIt()
    {
        cacheDetail(stored(), new PrDetailFreshness(Optional.of(Instant.now()), Optional.of(Instant.EPOCH), Optional.of(Instant.EPOCH), Optional.empty()));
        CountDownLatch checksAsked = new CountDownLatch(1);
        AtomicBoolean meanwhile = new AtomicBoolean();
        when(actions.refreshPrCheckRuns(eq("pat"), eq("owner"), eq("repo"), eq("head"), anyList(), any(), any())).thenAnswer(invocation -> {
            checksAsked.countDown();
            return new PrCheckRunsFetch(stored().checkRuns(), Optional.of("checks"), Optional.of("statuses"));
        });
        when(gitHub.fetchPrIssueComments("pat", PullRequestRef.of("owner", "repo", 7))).thenAnswer(invocation -> {
            meanwhile.set(checksAsked.await(5, TimeUnit.SECONDS));
            return ImmutableList.of();
        });

        service.refreshOpenedPullRequestDetailFromRemote(service.prepareRead("owner/repo", 7));

        assertThat(meanwhile).isTrue();
        // Each saves its own part of the stored detail, so the later one must start from what the earlier one saved.
        InOrder saves = inOrder(detailStore);
        saves.verify(detailStore).saveDiscussion(eq(12L), any(), any());
        saves.verify(detailStore).saveStatus(eq(12L), any());
    }

    @Test
    void aStoredReadThroughAWorkspaceNeverContactsTheProvider()
    {
        when(workspaceHosting.storedRead("workspace")).thenReturn(new WorkspaceHostingRead(session, hostingRepository("owner/repo"), "me"));

        assertThat(service.prepareStoredRead(PullRequestRoute.of("workspace", null), "Owner/Repo", 7))
                .isEqualTo(new PullRequestRead(session, hostingRepository("owner/repo"), 7, "me"));
        verify(workspaceHosting, never()).captureRead(any());
    }

    @Test
    void aStoredReadOfARenamedRepositoryIsVerified()
    {
        when(workspaceHosting.storedRead("workspace")).thenReturn(new WorkspaceHostingRead(session, hostingRepository("owner/old-name"), "me"));
        when(workspaceHosting.captureRead("workspace")).thenReturn(new WorkspaceHostingRead(session, hostingRepository("owner/repo"), "me"));

        assertThat(service.prepareStoredRead(PullRequestRoute.of("workspace", null), "owner/repo", 7).ref()).isEqualTo(PullRequestRef.of("owner", "repo", 7));
    }

    @Test
    void checksOnlyRefreshLeavesDiscussionAndDiffUntouched()
    {
        cacheDetail(stored(), new PrDetailFreshness(Optional.of(Instant.now()), Optional.of(Instant.EPOCH), Optional.of(Instant.EPOCH), Optional.empty()));
        when(actions.refreshPrCheckRuns(eq("pat"), eq("owner"), eq("repo"), eq("head"), anyList(), any(), any()))
                .thenReturn(new PrCheckRunsFetch(stored().checkRuns(), Optional.of("checks"), Optional.of("statuses")));

        PullRequestService.DetailRefresh result = service.refreshPullRequestChecksFromRemote(service.prepareRead("owner/repo", 7));

        assertThat(result.full()).isFalse();
        verify(actions).refreshPrCheckRuns(eq("pat"), eq("owner"), eq("repo"), eq("head"), anyList(), any(), any());
        verifyNoInteractions(gitHub, diffStore);
        verify(detailStore, never()).saveDiscussion(anyLong(), any(), any());
    }

    @ParameterizedTest
    @CsvSource({"blocked, clean, 1", "behind, behind, 0"})
    void aChecksReadAsksWhetherTheHostStillBlocksTheMerge(String stored, String shown, int asked)
    {
        Instant earlier = Instant.now().minusSeconds(45);
        cacheDetail(new StoredPrDetail(rawAt(pullRequest().updatedAt(), true, stored), stored().reviews(), stored().timeline(), stored().checkRuns(), ImmutableList.of(), true),
                new PrDetailFreshness(Optional.of(earlier), Optional.of(Instant.now()), Optional.of(earlier), Optional.of(pullRequest().updatedAt())));
        lenient().when(requests.refresh(session, 20, 7, false)).thenReturn(snapshot(pullRequest(), rawAt(pullRequest().updatedAt(), true, "clean")));
        when(actions.refreshPrCheckRuns(eq("pat"), eq("owner"), eq("repo"), eq("head"), anyList(), any(), any()))
                .thenReturn(new PrCheckRunsFetch(stored().checkRuns(), Optional.of("checks"), Optional.of("statuses")));

        PullRequestService.DetailRefresh result = service.refreshPullRequestChecksFromRemote(service.prepareRead("owner/repo", 7));

        assertThat(result.detail().mergeableState()).isEqualTo(shown);
        verify(requests, times(asked)).refresh(session, 20, 7, false);
        verifyNoInteractions(gitHub, diffStore);
    }

    @ParameterizedTest
    @EnumSource(value = HttpStatus.class, names = {"UNAUTHORIZED", "FORBIDDEN", "NOT_FOUND"})
    void rejectedChecksCannotReturnCachedDetail(HttpStatus status)
    {
        cacheDetail(stored(), new PrDetailFreshness(Optional.of(Instant.now()), Optional.of(Instant.now()), Optional.of(Instant.EPOCH), Optional.empty()));
        ResponseStatusException failure = new ResponseStatusException(status, "Access rejected");
        when(actions.refreshPrCheckRuns(eq("pat"), eq("owner"), eq("repo"), eq("head"), anyList(), any(), any())).thenThrow(failure);

        assertThatThrownBy(() -> service.refreshPullRequestChecksFromRemote(service.prepareRead("owner/repo", 7))).isSameAs(failure);

        verify(detailStore).clearRemote(12L);
        verify(diffStore).deleteByPrIds(ImmutableSet.of(12L));
        verify(detailStore, never()).saveStatus(anyLong(), any());
    }

    @ParameterizedTest
    @ValueSource(ints = {30, 120})
    void openingRefreshesQuietDiscussionWithOneMinuteDeduplication(int discussionAgeSeconds)
    {
        Instant now = Instant.now();
        cacheDetail(stored(), new PrDetailFreshness(Optional.of(now), Optional.of(now.minusSeconds(discussionAgeSeconds)),
                Optional.of(now), Optional.of(pullRequest().updatedAt())));

        assertThat(service.refreshOpenedPullRequestDetailFromRemote(service.prepareRead("owner/repo", 7)).full()).isEqualTo(discussionAgeSeconds > 60);
        assertThat(service.refreshOpenedPullRequestDetailFromRemote(service.prepareRead("owner/repo", 7)).full()).isFalse();

        verify(gitHub, times(discussionAgeSeconds > 60 ? 1 : 0)).fetchPrIssueComments("pat", PullRequestRef.of("owner", "repo", 7));
        // Thread resolutions change no REST response, so opening never trusts ETags.
        verify(gitHub, never()).probeDiscussion(anyString(), any(), any());
        verify(requests, never()).refresh(any(), anyLong(), anyInt(), anyBoolean());
        verifyNoInteractions(actions);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void overlappingDetailRefreshesShareChecksAndHonorOpeningFreshness(boolean opened)
            throws Exception
    {
        cacheDetail(stored(), new PrDetailFreshness(Optional.of(Instant.now()), Optional.of(Instant.now().minusSeconds(120)),
                Optional.of(Instant.EPOCH), Optional.of(pullRequest().updatedAt())));
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        when(actions.refreshPrCheckRuns(eq("pat"), eq("owner"), eq("repo"), eq("head"), anyList(), any(), any())).thenAnswer(invocation -> {
            entered.countDown();
            assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
            return new PrCheckRunsFetch(stored().checkRuns(), Optional.empty(), Optional.empty());
        });
        Runnable refresh = () -> {
            try {
                service.refreshPullRequestDetailFromRemote(service.prepareRead("owner/repo", 7));
            }
            catch (Throwable error) {
                failure.compareAndSet(null, error);
            }
        };
        Thread first = Thread.ofVirtual().start(refresh);
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
        Thread second = Thread.ofVirtual().start(() -> {
            try {
                if (opened) {
                    service.refreshOpenedPullRequestDetailFromRemote(service.prepareRead("owner/repo", 7));
                }
                else {
                    service.refreshPullRequestDetailFromRemote(service.prepareRead("Owner/Repo", 7));
                }
            }
            catch (Throwable error) {
                failure.compareAndSet(null, error);
            }
        });
        try {
            Instant deadline = Instant.now().plusSeconds(5);
            while (second.getState() != Thread.State.WAITING && Instant.now().isBefore(deadline)) {
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
            }
            assertThat(second.getState()).isEqualTo(Thread.State.WAITING);
            verify(actions).refreshPrCheckRuns(eq("pat"), eq("owner"), eq("repo"), eq("head"), anyList(), any(), any());
        }
        finally {
            release.countDown();
            first.join(5000);
            second.join(5000);
        }
        assertThat(failure.get()).isNull();
        assertThat(first.isAlive()).isFalse();
        assertThat(second.isAlive()).isFalse();
        verify(actions).refreshPrCheckRuns(eq("pat"), eq("owner"), eq("repo"), eq("head"), anyList(), any(), any());
        verify(gitHub, times(opened ? 1 : 0)).fetchPrIssueComments("pat", PullRequestRef.of("owner", "repo", 7));
    }

    @Test
    void checksThatDisagreeWithTheCardAskForItsSummaryInsteadOfSettingItsCi()
    {
        cacheDetail(stored(), new PrDetailFreshness(Optional.of(Instant.now()), Optional.of(Instant.now().minusSeconds(120)),
                Optional.of(Instant.EPOCH), Optional.of(pullRequest().updatedAt())));
        PrCheckRunState failed = new PrCheckRunState(2L, "build", "completed", "failure", null, "check_run", null, null);
        when(actions.refreshPrCheckRuns(eq("pat"), eq("owner"), eq("repo"), eq("head"), anyList(), any(), any()))
                .thenReturn(new PrCheckRunsFetch(ImmutableList.of(failed), Optional.empty(), Optional.empty()));

        service.refreshPullRequestDetailFromRemote(service.prepareRead("owner/repo", 7));
        // The runs now count a failure the card does not show; reading them again cannot settle that, so they are not read again.
        service.refreshPullRequestDetailFromRemote(service.prepareRead("owner/repo", 7));

        verify(actions).refreshPrCheckRuns(eq("pat"), eq("owner"), eq("repo"), eq("head"), anyList(), any(), any());
        verify(store, times(2)).updateEnrichment(eq(12L), any(), eq(Optional.empty()), anyInt(), anyInt(), anyInt(), any(), any(), any(), any(), anyList(), any(),
                any(), any(), any());
        // The card is on no attention list, yet the next tick reads GitHub's combined status for it.
        PullRequestRef ref = PullRequestRef.of("owner", "repo", 7);
        when(gitHub.searchPullRequests(eq("pat"), anyString(), eq(Optional.empty()), eq(100))).thenReturn(new DiscoveryPage(ImmutableList.of(), Optional.empty()));
        when(store.findAttentionCandidates()).thenReturn(ImmutableList.of());
        when(summaries.fetchSummaries("pat", ImmutableList.of(ref), "me"))
                .thenReturn(ImmutableList.of(summary(pullRequest(), PullRequestDetail.CiStatus.FAILING, "v2")));
        service.syncAttentionSummaries();
        verify(summaries).fetchSummaries("pat", ImmutableList.of(ref), "me");
    }

    @Test
    void readsOnePullRequestsStoredReadWithoutReachingTheProvider()
    {
        EventRead read = new EventRead("pr:owner/repo#7", REVIEWED_AT, REVIEWED_AT, false, "alice pushed a fix.", "Only informs you.", ImmutableList.of(), 1,
                Optional.of("Retries storage writes so a brief outage no longer fails the upload."));
        when(reads.find(ImmutableList.of("pr:owner/repo#7"))).thenReturn(ImmutableMap.of("pr:owner/repo#7", read));
        when(reads.find(ImmutableList.of("pr:owner/repo#8"))).thenReturn(ImmutableMap.of());

        // The event reader saves reads under the lower-case repository.
        assertThat(service.findRead("Owner/Repo", 7)).contains(read);
        assertThat(service.findRead("owner/repo", 8)).isEmpty();

        verifyNoInteractions(gitHub, summaries, connections, requests, store, detailStore);
    }

    private void cacheDetail(StoredPrDetail initial, PrDetailFreshness initialTimes)
    {
        cacheDetail(storedPullRequest(), initial, initialTimes);
    }

    private void cacheDetail(PullRequest row, StoredPrDetail initial, PrDetailFreshness initialTimes)
    {
        AtomicReference<StoredPrDetail> cached = new AtomicReference<>(initial);
        AtomicReference<PrDetailFreshness> times = new AtomicReference<>(initialTimes);
        PullRequest withCi = new PullRequest(row.id(), row.repo(), row.number(), row.title(), row.author(), row.htmlUrl(), row.createdAt(), row.updatedAt(), row.origin(),
                row.labels(), row.labelColors(), row.draft(), row.viewedAt(), row.reviewedAt(), row.handledAction(), row.requestedReviewers(),
                initial == null ? PullRequestDetail.CiStatus.NONE : PullRequestDetailMapper.aggregateCiStatus(initial.checkRuns()),
                row.additions(), row.deletions(), row.commentCount(),
                row.state(), row.closedAt(), row.mergedAt(), row.mergeable(), row.mergeableState(), row.headPushedAt(), row.headRef(), row.monitoredAt(), row.activityAt(),
                row.reviewRequestedAt(), row.reviewDecision());
        lenient().when(store.findIdByRepoAndNumber("owner/repo", 7)).thenReturn(Optional.of(12L));
        lenient().when(store.findByHostingRepository(20, 7)).thenReturn(Optional.of(withCi));
        lenient().when(store.findById(12L)).thenReturn(Optional.of(withCi));
        lenient().when(requests.cached(session, 20, 7))
                .thenAnswer(invocation -> Optional.ofNullable(cached.get()).map(value -> snapshot(pullRequest(), value.raw())));
        lenient().when(detailStore.find(12L)).thenAnswer(invocation -> Optional.ofNullable(cached.get()));
        lenient().when(detailStore.findFreshness(12L)).thenAnswer(invocation -> times.get());
        lenient().doAnswer(invocation -> {
            cached.set(invocation.getArgument(1));
            PrDetailFreshness old = times.get();
            times.set(new PrDetailFreshness(Optional.of(Instant.now()), old.discussionAt(), old.checksAt(), old.discussionSourceUpdatedAt()));
            return null;
        }).when(detailStore).saveMetadata(eq(12L), any());
        lenient().doAnswer(invocation -> {
            StoredPrDetail value = invocation.getArgument(1);
            cached.set(value);
            if (value.reviewsComplete() && value.timelineComplete()) {
                PrDetailFreshness old = times.get();
                times.set(new PrDetailFreshness(old.metadataAt(), Optional.of(Instant.now()), old.checksAt(), Optional.ofNullable(invocation.getArgument(2))));
            }
            return null;
        }).when(detailStore).saveDiscussion(eq(12L), any(), any());
        lenient().doAnswer(invocation -> {
            cached.set(invocation.getArgument(1));
            PrDetailFreshness old = times.get();
            times.set(new PrDetailFreshness(old.metadataAt(), old.discussionAt(), Optional.of(Instant.now()), old.discussionSourceUpdatedAt()));
            return null;
        }).when(detailStore).saveStatus(eq(12L), any());
        lenient().when(diffStore.find(12L, null, null)).thenReturn(Optional.of(new StoredPrDiff(ImmutableList.of(), ImmutableList.of(), ImmutableMap.of(),
                Optional.of("base"), Optional.of("head"), Optional.of(Instant.now()))));
        lenient().when(diffStore.defaultDiffValidated(12L, "base", "head")).thenReturn(true);
    }

    private static PrDetailFreshness freshTimes()
    {
        return new PrDetailFreshness(Optional.of(Instant.now()), Optional.of(Instant.now()), Optional.of(Instant.now()), Optional.of(pullRequest().updatedAt()));
    }

    private PullRequestRead read(PullRequestRef ref)
    {
        return new PullRequestRead(session, hostingRepository(ref.repoFullName()), ref.number(), "me");
    }

    private static String hostedKey(long repositoryId, int number)
    {
        return repositoryId + "#" + number;
    }

    private static HostingRepository hostingRepository(String path)
    {
        URI url = URI.create("https://github.com/" + path);
        return new HostingRepository(20, 1, "200", path, url, url, Optional.empty(), Optional.of("main"));
    }

    private static HostingPullRequestSnapshot snapshot(FetchedPullRequest summary)
    {
        return snapshot(summary, raw());
    }

    private static HostingPullRequestSnapshot snapshot(FetchedPullRequest summary, PrRawDetail detail)
    {
        return new HostingPullRequestSnapshot(new HostingPullRequest(112, 20, summary.number()), 10, "desktop-scope",
                summary, detail, Optional.of("etag-1"), Instant.now());
    }

    private static StoredPrDetail stored()
    {
        return new StoredPrDetail(
                raw(), ImmutableList.of(new PrReviewState(null, "alice", null, false, "APPROVED", null, null, null, null)), ImmutableList.of(),
                ImmutableList.of(new PrCheckRunState(1L, "build", "completed", "success", null, "check_run", null, null)),
                ImmutableList.of(),
                true);
    }

    private static RepositoryMetadataSnapshot pickerSnapshot()
    {
        return new RepositoryMetadataSnapshot(
                1,
                RepoRef.of("owner", "repo"),
                null,
                0,
                ImmutableMap.of(),
                ImmutableList.of(),
                ImmutableList.of(new RepositoryPickerUser(2, "alice", Optional.of("avatar-key"), false), new RepositoryPickerUser(3, "robot[bot]", Optional.empty(), true)),
                ImmutableList.of(),
                ImmutableList.of(),
                Optional.empty(),
                Optional.empty(),
                Optional.of(Instant.parse("2026-08-21T00:00:00Z")),
                Optional.empty());
    }

    private static PrRawDetail raw()
    {
        return rawAt(pullRequest().updatedAt());
    }

    /** A detail that asks a team, which names none of the members it asks. */
    private static PrRawDetail rawAskingTeam()
    {
        return new PrRawDetail(null, null, null, null, null, null, pullRequest().updatedAt(), null, "body", ImmutableList.of(), null, ImmutableList.of(), null,
                false, true, "clean", 4, 2, 1, 1, ImmutableList.of("owner/reviewers"), "head", "feature", "main", "base");
    }

    private static StoredPrDetail withThread(PrTimelinePayload payload, PrTimelineEvent thread)
    {
        PrTimelineEvent changed = new PrTimelineEvent(thread.remoteId(), thread.event(), thread.actor(), thread.timestamp(), thread.body(), payload, thread.localEventKey());
        return new StoredPrDetail(rawAt(REVIEWED_AT), ImmutableList.of(), ImmutableList.of(changed), ImmutableList.of(), ImmutableList.of(), false);
    }

    private static PrRawDetail rawAt(Instant updatedAt)
    {
        return rawAt(updatedAt, true, "clean");
    }

    private static PrRawDetail rawAt(Instant updatedAt, boolean mergeable, String mergeableState)
    {
        return new PrRawDetail(null, null, null, null, null, null, updatedAt, null, "body", ImmutableList.of(), null, ImmutableList.of(), null,
                false, mergeable, mergeableState, 4, 2, 1, 0, ImmutableList.of(), "head", "feature", "main", "base");
    }

    private static StoredPrDetail detailWithMergeability(String state, Boolean mergeable, String mergeableState)
    {
        PrRawDetail raw = new PrRawDetail("title", "url", state, "author", null, REVIEWED_AT, REVIEWED_AT, null, "body", ImmutableList.of(), ImmutableMap.of(),
                ImmutableList.of(), null, false, mergeable, mergeableState, 0, 0, 0, 0, ImmutableList.of(), "head", "feature", "main");
        return new StoredPrDetail(raw, ImmutableList.of(), ImmutableList.of(),
                ImmutableList.of(new PrCheckRunState(1L, "ci", "completed", "success", null, "check_run", null, null)), ImmutableList.of(), false);
    }

    private static PullRequest rowWithId(long id)
    {
        PullRequest row = mock(PullRequest.class, withSettings().mockMaker(MockMakers.INLINE));
        when(row.id()).thenReturn(id);
        return row;
    }

    private static Workspace workspace(String id)
    {
        Workspace workspace = mock(Workspace.class, withSettings().mockMaker(MockMakers.INLINE));
        when(workspace.id()).thenReturn(id);
        return workspace;
    }

    private static Workspace branchWorkspace()
    {
        RepoRef repository = RepoRef.of("owner", "repo");
        return new Workspace("workspace", "Repository", 1, repository, Optional.empty(), Optional.empty(), 1, repository, Workspace.Topology.DIRECT,
                "main", "https://github.com/owner/repo.git", Optional.empty(), Optional.empty(), "/tmp/repo", Optional.empty(), Optional.empty(),
                0, REVIEWED_AT, REVIEWED_AT, HostingServer.GITHUB_COM);
    }

    /** A target read with the token these tests sign in with. */
    private static HostingTarget pat()
    {
        return argThat(target -> target != null && target.access().token().equals("pat"));
    }

    private WorkspaceHostingRead workspaceRoute()
    {
        WorkspaceHostingRead route = workspaceRoute("workspace-scope", "pat", "me");
        when(workspaceHosting.captureRead("workspace")).thenReturn(route);
        return route;
    }

    private WorkspaceHostingRead workspaceRoute(String scope, String token, String login)
    {
        HostingInstance instance = new HostingInstance(1, GITHUB, URI.create("https://github.com"), URI.create("https://api.github.com"));
        HostingReadSession session = new HostingReadSession(1, scope, new HostingAccess(instance, token));
        URI url = URI.create("https://github.com/owner/repo");
        HostingRepository repository = new HostingRepository(1, instance.id(), "123", "owner/repo", url, url, Optional.empty(), Optional.of("main"));
        // The workspace's account finds the workspace repository it retained.
        lenient().when(connections.findRepository(session, "owner/repo")).thenReturn(Optional.of(repository));
        return new WorkspaceHostingRead(session, repository, login);
    }

    private PullRequestService newService(Clock clock)
    {
        return new PullRequestService(gitHub, integrations, repositories, store, snapshots, detailStore, viewStateStore, recent, credentialService, connections, requests,
                workspaceHosting, metadata, workspaces, applicationContext, syncSettings, issues, writeVersion, reads, repositoryIssues, clock);
    }

    private PullRequestService serviceAt(AtomicReference<Instant> now)
    {
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenAnswer(ignored -> now.get());
        return newService(clock);
    }

    private static PullRequest storedPullRequest()
    {
        return storedPullRequest(pullRequest());
    }

    private static PullRequest attentionPullRequest(long id, Instant reviewedAt, Instant reviewRequestedAt, Instant headPushedAt, PullRequestDetail.CiStatus ciStatus)
    {
        return attentionPullRequest(id, reviewedAt, reviewRequestedAt, headPushedAt, ciStatus, null);
    }

    private static PullRequest attentionPullRequest(
            long id, Instant reviewedAt, Instant reviewRequestedAt, Instant headPushedAt, PullRequestDetail.CiStatus ciStatus, Instant activityAt)
    {
        return new PullRequest(
                id, "owner/repo", (int) id, "Title", "alice", "https://github.com/owner/repo/pull/" + id,
                REVIEWED_AT, REVIEWED_AT, PullRequest.Origin.REVIEW_REQUESTED, ImmutableList.of(),
                ImmutableMap.of(), false, null, reviewedAt, null, ImmutableList.of(),
                ciStatus, 0, 0, 0, "open", null, null,
                null, null, headPushedAt, "feature", null, activityAt, reviewRequestedAt, null, Optional.of("main"), Optional.of(3));
    }

    private static PullRequest storedPullRequest(String state, Instant updatedAt, Instant closedAt)
    {
        return storedPullRequest(pullRequest(state, updatedAt, closedAt));
    }

    private static HostingConnection connection(HostingAccount account, HostingInstance instance, boolean connected)
    {
        return new HostingConnection(account, instance, connected, Optional.empty(), capabilities(instance.provider()));
    }

    private static PullRequest storedPullRequest(FetchedPullRequest fetched)
    {
        return new PullRequest(
                12L, fetched.repo(), fetched.number(), fetched.title(), fetched.author(), fetched.htmlUrl(),
                fetched.createdAt(), fetched.updatedAt(), fetched.origin(), fetched.labels(),
                fetched.labelColors(), fetched.draft(), null, null, null, fetched.requestedReviewers(),
                null, 0, 0, 0, fetched.state(), fetched.closedAt(), fetched.mergedAt(),
                fetched.mergeable(), fetched.mergeableState(), null, fetched.headRef(), null, null, null, null, fetched.baseRef(), fetched.changedFiles());
    }

    private static PullRequestCardSummary summary(FetchedPullRequest fetched, PullRequestDetail.CiStatus ciStatus, String version)
    {
        return new PullRequestCardSummary(fetched, ciStatus, 4, 2, 1, "head", Optional.of(REVIEWED_AT), Optional.of("APPROVED"),
                Optional.empty(), Optional.empty(), version, fetched.updatedAt(), Optional.empty());
    }

    private static FetchedPullRequest pullRequestNumber(int number)
    {
        return pullRequestNumber(number, REVIEWED_AT.plusSeconds(number));
    }

    private static FetchedPullRequest pullRequestNumber(int number, Instant updatedAt)
    {
        FetchedPullRequest original = pullRequest();
        return new FetchedPullRequest((long) number, original.repo(), number, original.title(), original.author(), original.htmlUrl(), original.createdAt(),
                updatedAt, original.origin(), original.labels(), original.labelColors(), original.draft(), original.state(),
                original.closedAt(), original.mergedAt(), original.requestedReviewers(), original.mergeable(), original.mergeableState(), original.headRef());
    }

    private static PullRequest monitoredPullRequest(int number)
    {
        return monitored(storedPullRequest(pullRequestNumber(number)));
    }

    private static PullRequest checksRunning(PullRequest row)
    {
        return new PullRequest(row.id(), row.repo(), row.number(), row.title(), row.author(), row.htmlUrl(), row.createdAt(), row.updatedAt(), row.origin(),
                row.labels(), row.labelColors(), row.draft(), row.viewedAt(), row.reviewedAt(), row.handledAction(), row.requestedReviewers(),
                PullRequestDetail.CiStatus.PENDING, row.additions(), row.deletions(), row.commentCount(), row.state(), row.closedAt(), row.mergedAt(), row.mergeable(),
                row.mergeableState(), row.headPushedAt(), row.headRef(), row.monitoredAt(), row.activityAt(), row.reviewRequestedAt(), row.reviewDecision());
    }

    private static PullRequest monitored(PullRequest row)
    {
        return new PullRequest(row.id(), row.repo(), row.number(), row.title(), row.author(), row.htmlUrl(), row.createdAt(), row.updatedAt(), row.origin(),
                row.labels(), row.labelColors(), row.draft(), row.viewedAt(), row.reviewedAt(), row.handledAction(), row.requestedReviewers(), row.ciStatus(),
                row.additions(), row.deletions(), row.commentCount(), row.state(), row.closedAt(), row.mergedAt(), row.mergeable(), row.mergeableState(),
                row.headPushedAt(), row.headRef(), REVIEWED_AT, row.activityAt(), row.reviewRequestedAt(), row.reviewDecision());
    }

    private static FetchedPullRequest pullRequest()
    {
        return pullRequest("open", Instant.parse("2026-08-21T00:00:00Z"), null);
    }

    private static FetchedPullRequest askingTeam(FetchedPullRequest pullRequest)
    {
        return new FetchedPullRequest(pullRequest.remoteId(), pullRequest.repo(), pullRequest.number(), pullRequest.title(), pullRequest.author(), pullRequest.htmlUrl(),
                pullRequest.createdAt(), pullRequest.updatedAt(), pullRequest.origin(), pullRequest.labels(), pullRequest.labelColors(), pullRequest.draft(),
                pullRequest.state(), pullRequest.closedAt(), pullRequest.mergedAt(), ImmutableList.of("owner/reviewers"), pullRequest.mergeable(),
                pullRequest.mergeableState(), pullRequest.headRef());
    }

    private static FetchedPullRequest pullRequest(String state, Instant updatedAt, Instant closedAt)
    {
        return pullRequest(12, state, updatedAt, closedAt);
    }

    private static FetchedPullRequest pullRequest(long remoteId, String state, Instant updatedAt, Instant closedAt)
    {
        return pullRequest(remoteId, state, updatedAt, closedAt, null, null);
    }

    private static FetchedPullRequest pullRequest(String state, Instant updatedAt, Instant closedAt, Boolean mergeable, String mergeableState)
    {
        return pullRequest(12, state, updatedAt, closedAt, mergeable, mergeableState);
    }

    private static FetchedPullRequest pullRequest(long remoteId, String state, Instant updatedAt, Instant closedAt, Boolean mergeable, String mergeableState)
    {
        return new FetchedPullRequest(
                remoteId,
                "owner/repo",
                7,
                "Title",
                "alice",
                "https://github.com/owner/repo/pull/7",
                Instant.parse("2026-08-20T00:00:00Z"),
                updatedAt,
                PullRequest.Origin.AUTHORED,
                ImmutableList.of(),
                ImmutableMap.of(),
                false,
                state,
                closedAt,
                null,
                ImmutableList.of(),
                mergeable,
                mergeableState,
                "feature",
                Optional.of("main"),
                Optional.of(3));
    }
}
