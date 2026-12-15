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
import io.github.shiftinglabs.shifting.app.repository.github.GitHubAutoMergeUnavailable;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingIntegrations;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingReadSession;
import io.github.shiftinglabs.shifting.core.ci.CiDeliveryChecks;
import io.github.shiftinglabs.shifting.core.domain.FetchedPullRequest;
import io.github.shiftinglabs.shifting.core.domain.MergeResult;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail.CiStatus;
import io.github.shiftinglabs.shifting.core.domain.PullRequestIdentity;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestCardSummary;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestCi;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestContentReader;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestDiscovery;
import io.github.shiftinglabs.shifting.core.hosting.WriteAuthorization;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.app.service.hosting.HostingIntegrationFixtures.bothProviders;
import static io.github.shiftinglabs.shifting.app.service.pr.ManualMergeQueue.State.SENDING;
import static io.github.shiftinglabs.shifting.app.service.pr.ManualMergeQueue.State.STOPPED;
import static io.github.shiftinglabs.shifting.app.service.pr.ManualMergeQueue.State.WAITING;
import static io.github.shiftinglabs.shifting.core.domain.PullRequestIdentity.State.OPEN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TestManualMergeQueue
{
    private static final PullRequestRoute ROUTE = PullRequestRoute.of("workspace", null);
    private static final PullRequestRead READ = PullRequestReadFixture.route("owner/repo", 7);
    private static final PullRequestIdentity HEAD = identity("head", "main", OPEN, false);
    private static final CiDeliveryChecks RUNNING = new CiDeliveryChecks(HEAD, ImmutableList.of("Tests"), ImmutableList.of());
    private static final CiDeliveryChecks GREEN = new CiDeliveryChecks(HEAD, ImmutableList.of(), ImmutableList.of());
    private static final CiDeliveryChecks FAILED = new CiDeliveryChecks(HEAD, ImmutableList.of("Tests"), ImmutableList.of("Build"));

    private final PullRequestService pulls = mock(PullRequestService.class);
    private final HostingIntegrations integrations = bothProviders();
    private final PullRequestCi ci = integrations.of(READ.target()).ci();
    private final PullRequestDiscovery discovery = integrations.of(READ.target()).discovery();
    private final PullRequestContentReader contents = integrations.of(READ.target()).contents();
    private final ManualMergeQueue merges = new ManualMergeQueue(pulls, integrations);
    private CiStatus rollup = CiStatus.PASSING;
    private Optional<String> reviewDecision = Optional.empty();

    @BeforeEach
    void setup()
    {
        when(pulls.prepareRead(ROUTE, "owner/repo", 7)).thenReturn(READ);
        when(pulls.findStoredId(READ)).thenReturn(Optional.of(12L));
        FetchedPullRequest pull = new FetchedPullRequest(42L, "owner/repo", 7, "Title", "alice", HEAD.url(), Instant.EPOCH, Instant.EPOCH, PullRequest.Origin.OTHER,
                ImmutableList.of(), ImmutableMap.of(), false, "open", null, null, ImmutableList.of(), true, "clean", "branch");
        when(discovery.summaries(READ.session().access(), ImmutableList.of(READ.ref()), ImmutableSet.of(READ.ref()), READ.login()))
                .thenAnswer(_ -> ImmutableList.of(new PullRequestCardSummary(pull, rollup, 0, 0, 0, "head", Optional.empty(), reviewDecision,
                        Optional.empty(), Optional.empty(), "version", Instant.EPOCH, Optional.empty())));
    }

    @Test
    void leavesAcceptedAutoMergeToGitHub()
    {
        MergeResult enabled = MergeResult.autoMergeEnabled("Accepted");
        when(pulls.mergePullRequest(READ, 12, "when-ready", "head")).thenReturn(enabled);

        assertThat(click()).contains(enabled);
        assertThat(merges.status(12)).isEmpty();
        merges.poll();
        verifyNoInteractions(ci);
    }

    @ParameterizedTest
    @ValueSource(ints = {403, 409, 422, 502})
    void neverSchedulesAnUnrecognizedRejectionOrAnUnconfirmedWrite(int code)
    {
        ResponseStatusException failure = new ResponseStatusException(HttpStatus.valueOf(code));
        when(pulls.mergePullRequest(READ, 12, "when-ready", "head")).thenThrow(failure);

        assertThatThrownBy(this::click).isSameAs(failure);
        assertThat(merges.status(12)).isEmpty();
        merges.poll();
        verifyNoInteractions(ci);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void waitsForChecksThenEnqueuesOrRechecksBeforeRebase(boolean queue)
    {
        schedule();
        rollup = CiStatus.PENDING;
        when(contents.identity(READ.target(), 7)).thenReturn(HEAD);
        when(ci.deliveryChecks(READ.target(), 7)).thenReturn(GREEN);
        when(pulls.hasMergeQueue(READ, "main")).thenReturn(queue);
        String strategy = queue ? "queue" : "rebase";
        when(pulls.mergePullRequest(eq(READ), eq(12L), eq(strategy), eq("head"), any())).thenAnswer(call -> {
            call.<WriteAuthorization>getArgument(4).beforeWrite();
            assertThat(status().state()).isEqualTo(SENDING);
            assertThatThrownBy(() -> merges.cancel(12, "head")).isInstanceOf(ResponseStatusException.class);
            return queue ? MergeResult.enqueued("Queued") : new MergeResult("merged", true, "Merged");
        });

        merges.poll();
        assertThat(status().state()).isEqualTo(WAITING);
        verify(pulls, never()).hasMergeQueue(READ, "main");
        verifyNoDeferredMerge();
        rollup = CiStatus.PASSING;
        merges.poll();
        merges.poll();

        assertThat(merges.status(12)).isEmpty();
        verify(ci, times(queue ? 0 : 1)).deliveryChecks(READ.target(), 7);
        verify(contents, times(queue ? 1 : 0)).identity(READ.target(), 7);
        verify(pulls).mergePullRequest(eq(READ), eq(12L), eq(strategy), eq("head"), any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void failingChecksEndTheRequestEvenIfARerunPasses(boolean failedOnSecondRead)
    {
        schedule();
        rollup = failedOnSecondRead ? CiStatus.PASSING : CiStatus.FAILING;
        when(ci.deliveryChecks(READ.target(), 7)).thenReturn(FAILED, GREEN);

        merges.poll();
        rollup = CiStatus.PASSING;
        merges.poll();
        merges.poll();

        assertThat(status().state()).isEqualTo(STOPPED);
        assertThat(status().message()).contains("checks failed");
        verify(ci, times(failedOnSecondRead ? 1 : 0)).deliveryChecks(READ.target(), 7);
        verifyNoDeferredMerge();
    }

    @Test
    void waitsAgainWhenNewChecksStartBeforeTheDirectMerge()
    {
        schedule();
        when(ci.deliveryChecks(READ.target(), 7)).thenReturn(RUNNING);

        merges.poll();

        assertThat(status().state()).isEqualTo(WAITING);
        verifyNoDeferredMerge();
    }

    @ParameterizedTest
    @CsvSource({"new-head,main,OPEN,false", "head,other,OPEN,false", "head,main,OPEN,true", "head,main,CLOSED,false", "head,main,MERGED,false"})
    void stopsOnAChangedTargetOrState(String head, String base, PullRequestIdentity.State state, boolean draft)
    {
        schedule();
        CiDeliveryChecks changed = new CiDeliveryChecks(identity(head, base, state, draft), ImmutableList.of(), ImmutableList.of());
        when(ci.deliveryChecks(READ.target(), 7)).thenReturn(changed);

        merges.poll();

        assertThat(status().state()).isEqualTo(STOPPED);
        verifyNoDeferredMerge();
    }

    @Test
    void rechecksTheTargetBranchBeforeEnqueueing()
    {
        schedule();
        when(pulls.hasMergeQueue(READ, "main")).thenReturn(true);
        when(contents.identity(READ.target(), 7)).thenReturn(identity("head", "other", OPEN, false));

        merges.poll();

        assertThat(status().state()).isEqualTo(STOPPED);
        verifyNoDeferredMerge();
    }

    @ParameterizedTest
    @EnumSource(value = CiStatus.class, names = {"PASSING", "FAILING"}, mode = EnumSource.Mode.EXCLUDE)
    void neverTreatsUnreportedOrPendingChecksAsGreen(CiStatus status)
    {
        schedule();
        rollup = status;
        merges.poll();

        assertThat(status().state()).isEqualTo(WAITING);
        verify(pulls, never()).hasMergeQueue(any(PullRequestRead.class), anyString());
        verifyNoDeferredMerge();
    }

    @Test
    void waitsForAFreshSummaryWhenTheReadWasDropped()
    {
        schedule();
        when(discovery.summaries(READ.session().access(), ImmutableList.of(READ.ref()), ImmutableSet.of(READ.ref()), READ.login())).thenReturn(ImmutableList.of());

        merges.poll();

        assertThat(status().state()).isEqualTo(WAITING);
        verifyNoInteractions(ci, contents);
        verifyNoDeferredMerge();
    }

    @Test
    void stopsWhenAReviewerRequestsChangesWhileWaiting()
    {
        schedule();
        reviewDecision = Optional.of("CHANGES_REQUESTED");

        merges.poll();

        assertThat(status().state()).isEqualTo(STOPPED);
        verifyNoDeferredMerge();
    }

    @Test
    void refusesToFollowAnotherAccount()
    {
        schedule();
        HostingReadSession other = new HostingReadSession(5, "selected", READ.session().access());
        when(pulls.prepareRead(ROUTE, "owner/repo", 7)).thenReturn(new PullRequestRead(other, READ.repository(), 7, "bob"));

        merges.poll();

        assertThat(status().state()).isEqualTo(STOPPED);
        verifyNoInteractions(ci);
        verifyNoDeferredMerge();
    }

    @Test
    void duplicateClickAndStaleCancellationCannotReplaceThePendingRequest()
    {
        schedule();
        assertThatThrownBy(this::click).isInstanceOf(ResponseStatusException.class);
        verify(pulls).mergePullRequest(READ, 12, "when-ready", "head");
        assertThatThrownBy(() -> merges.cancel(12, "other")).isInstanceOf(ResponseStatusException.class);

        merges.cancel(12, "head");
        merges.poll();

        assertThat(merges.status(12)).isEmpty();
        verifyNoInteractions(ci);
        verify(pulls, never()).removeFromMergeQueue(any(), eq(true));
        verifyNoDeferredMerge();
    }

    @Test
    void removingAnExternalQueueEntryAlsoCancelsTheLocalWait()
    {
        schedule();
        merges.removeFromMergeQueue(ROUTE, "owner/repo", 7, false);
        merges.poll();

        verify(pulls).removeFromMergeQueue(READ, false);
        assertThat(merges.status(12)).isEmpty();
        verifyNoInteractions(ci);
        verifyNoDeferredMerge();
    }

    @Test
    void cancellationWhileTheWriteWaitsForCapacitySurvivesANewClickOnTheSameCommit()
    {
        schedule();
        when(ci.deliveryChecks(READ.target(), 7)).thenReturn(GREEN);
        when(pulls.mergePullRequest(eq(READ), eq(12L), eq("rebase"), eq("head"), any())).thenAnswer(call -> {
            merges.cancel(12, "head");
            assertThat(click()).isEmpty();
            call.<WriteAuthorization>getArgument(4).beforeWrite();
            throw new AssertionError("The cancelled write was authorized");
        });

        merges.poll();

        assertThat(status().state()).isEqualTo(WAITING);
        verify(pulls, times(2)).mergePullRequest(READ, 12, "when-ready", "head");
    }

    @Test
    void retriesAnOfflineReadButNeverRepeatsAnUnconfirmedWrite()
    {
        schedule();
        when(ci.deliveryChecks(READ.target(), 7)).thenThrow(new ResourceAccessException("offline")).thenReturn(GREEN);
        when(pulls.mergePullRequest(eq(READ), eq(12L), eq("rebase"), eq("head"), any())).thenAnswer(call -> {
            call.<WriteAuthorization>getArgument(4).beforeWrite();
            throw new ResourceAccessException("response lost");
        });

        merges.poll();
        assertThat(status().state()).isEqualTo(WAITING);
        merges.poll();
        merges.poll();

        assertThat(status().state()).isEqualTo(STOPPED);
        assertThat(status().message()).contains("Check GitHub");
        verify(pulls).mergePullRequest(eq(READ), eq(12L), eq("rebase"), eq("head"), any());
    }

    private void schedule()
    {
        when(pulls.mergePullRequest(READ, 12, "when-ready", "head")).thenThrow(new GitHubAutoMergeUnavailable("main"));
        assertThat(click()).isEmpty();
        assertThat(status().headSha()).isEqualTo("head");
        assertThat(status().state()).isEqualTo(WAITING);
    }

    private Optional<MergeResult> click()
    {
        return merges.merge(ROUTE, "owner/repo", 7, 12, "when-ready", "head");
    }

    private ManualMergeQueue.Status status()
    {
        return merges.status(12).orElseThrow();
    }

    private void verifyNoDeferredMerge()
    {
        verify(pulls, never()).mergePullRequest(any(), anyLong(), anyString(), anyString(), any());
    }

    private static PullRequestIdentity identity(String head, String base, PullRequestIdentity.State state, boolean draft)
    {
        RepoRef repo = RepoRef.of("owner", "repo");
        return new PullRequestIdentity(READ.ref(), "https://github.com/owner/repo/pull/7", repo, "branch", head, repo, base, "base", state, draft, "alice");
    }
}
