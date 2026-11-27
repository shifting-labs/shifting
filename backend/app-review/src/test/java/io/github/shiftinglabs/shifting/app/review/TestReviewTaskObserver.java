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
package io.github.shiftinglabs.shifting.app.review;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.ActivityState;
import io.github.shiftinglabs.shifting.agent.core.AgentEventService;
import io.github.shiftinglabs.shifting.agent.core.AgentEventSource;
import io.github.shiftinglabs.shifting.agent.core.AgentHistoryPage;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestDetailRefreshed;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRefreshService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestsRefreshed;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Instant;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Flow;

import static io.github.shiftinglabs.shifting.app.review.ReviewTestData.openReview;
import static io.github.shiftinglabs.shifting.app.review.ReviewTestData.pullRequestReview;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestReviewTaskObserver
{
    @Test
    void savedDiscoveryFromEitherProviderNudgesTheChecker()
    {
        assertThat(ReviewTaskObserver.recordsDiscovery(tool("mcp__shifting__review_record_discovery", ActivityState.COMPLETED))).isTrue();
        assertThat(ReviewTaskObserver.recordsDiscovery(tool("review_record_discovery", ActivityState.COMPLETED))).isTrue();
        assertThat(ReviewTaskObserver.recordsDiscovery(tool("review_record_discovery", ActivityState.STARTED))).isFalse();
        // The hook runs before the call has saved anything.
        assertThat(ReviewTaskObserver.recordsDiscovery(tool("hook/PreToolUse:mcp__shifting__review_record_discovery", ActivityState.COMPLETED))).isFalse();
        assertThat(ReviewTaskObserver.recordsDiscovery(tool("review_save_investigation", ActivityState.COMPLETED))).isFalse();
    }

    private static AgentEventEnvelope tool(String name, ActivityState state)
    {
        return new AgentEventEnvelope(AgentEventEnvelope.CURRENT_SCHEMA_VERSION, EventId.random(), 1, TaskId.random(), Optional.empty(), AgentEventSource.root(),
                Instant.EPOCH, new AgentEventPayload.ToolActivity(name, state, "", Optional.empty(), Optional.empty()));
    }

    @Test
    void removingTheFinalQueuedQuestionReconcilesAnIdleReview()
    {
        AgentEventService events = mock(AgentEventService.class);
        AgentReviewService service = mock(AgentReviewService.class);
        ObjectProvider<AgentReviewService> services = mock(ObjectProvider.class);
        when(services.getObject()).thenReturn(service);
        TaskId taskId = TaskId.random();
        AgentReview review = pullRequestReview("review-queue", "workspace-1", "acme/widgets", 1, taskId.toString(), Instant.EPOCH);
        when(events.readHistory(eq(taskId), any(), any())).thenReturn(new AgentHistoryPage(ImmutableList.of(), OptionalLong.empty(), OptionalLong.empty(), 0));
        when(events.subscribe(taskId, 0)).thenReturn(subscriber -> {
            subscriber.onSubscribe(mock(Flow.Subscription.class));
            subscriber.onNext(new AgentEventEnvelope(AgentEventEnvelope.CURRENT_SCHEMA_VERSION, EventId.random(), 1, taskId, Optional.empty(),
                    AgentEventSource.root(), Instant.EPOCH, new AgentEventPayload.Lifecycle(AgentEventPayload.LifecyclePhase.QUEUE_CHANGED, "Removed queued question")));
        });
        ReviewTaskObserver observer = new ReviewTaskObserver(events, mock(AgentReviewStore.class), services, mock(ObjectProvider.class), mock(ObjectProvider.class));
        try {
            observer.watch(review);
            verify(service, timeout(1000)).reconcile(review.id());
        }
        finally {
            observer.close();
        }
    }

    @Test
    void aListRefreshWarmsEachRemoteReviewsPullRequestInsteadOfRefetchingIt()
    {
        AgentReviewStore store = mock(AgentReviewStore.class);
        PullRequestRefreshService refresh = mock(PullRequestRefreshService.class);
        ObjectProvider<PullRequestRefreshService> refreshes = mock(ObjectProvider.class);
        when(refreshes.getObject()).thenReturn(refresh);
        when(store.listOpenReviews()).thenReturn(ImmutableList.of(review("remote", 1, Optional.empty()), review("local", 2, Optional.of("source-task"))));
        ReviewTaskObserver observer = new ReviewTaskObserver(mock(AgentEventService.class), store, mock(ObjectProvider.class), refreshes, mock(ObjectProvider.class));
        try {
            observer.onPullRequestsRefreshed(new PullRequestsRefreshed());
            verify(refresh, timeout(1000)).warmDetail("workspace-1", "acme/widgets", 1);
            // A skipped review is never queued, so this cannot race.
            verify(refresh, never()).warmDetail("workspace-1", "acme/widgets", 2);
            verify(refresh, never()).refreshDetail(anyString(), anyInt());
        }
        finally {
            observer.close();
        }
    }

    @Test
    void repeatedListRefreshesKeepOnlyOnePendingWarmPass()
            throws InterruptedException
    {
        AgentReviewStore store = mock(AgentReviewStore.class);
        PullRequestRefreshService refresh = mock(PullRequestRefreshService.class);
        ObjectProvider<PullRequestRefreshService> refreshes = mock(ObjectProvider.class);
        when(refreshes.getObject()).thenReturn(refresh);
        when(store.listOpenReviews()).thenReturn(ImmutableList.of(review("remote", 1, Optional.empty())));
        AgentReviewService service = mock(AgentReviewService.class);
        ObjectProvider<AgentReviewService> services = mock(ObjectProvider.class);
        when(services.getObject()).thenReturn(service);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch released = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(3);
        doAnswer(invocation -> {
            started.countDown();
            released.await();
            finished.countDown();
            return null;
        }).when(refresh).warmDetail("workspace-1", "acme/widgets", 1);
        ReviewTaskObserver observer = new ReviewTaskObserver(mock(AgentEventService.class), store, services, refreshes, mock(ObjectProvider.class));
        try {
            observer.onPullRequestsRefreshed(new PullRequestsRefreshed());
            assertThat(started.await(1, SECONDS)).isTrue();
            observer.onPullRequestsRefreshed(new PullRequestsRefreshed());
            observer.onPullRequestsRefreshed(new PullRequestsRefreshed());
            observer.onDetailRefreshed(new PullRequestDetailRefreshed(101, "acme/widgets", 1, Optional.of("head")));
            released.countDown();
            // The head notification follows every queued warm pass, so its completion proves the refresh queue was drained.
            verify(service, timeout(1000)).observeHead(101, "head");
            verify(refresh, times(2)).warmDetail("workspace-1", "acme/widgets", 1);

            observer.onPullRequestsRefreshed(new PullRequestsRefreshed());
            verify(refresh, timeout(1000).times(3)).warmDetail("workspace-1", "acme/widgets", 1);
        }
        finally {
            released.countDown();
            finished.await(1, SECONDS);
            observer.close();
        }
    }

    @Test
    void matchingPullRequestNamesInDifferentWorkspacesAreRefreshedSeparately()
            throws InterruptedException
    {
        AgentReviewStore store = mock(AgentReviewStore.class);
        PullRequestRefreshService refresh = mock(PullRequestRefreshService.class);
        ObjectProvider<PullRequestRefreshService> refreshes = mock(ObjectProvider.class);
        when(refreshes.getObject()).thenReturn(refresh);
        when(store.listOpenReviews()).thenReturn(ImmutableList.of(review("blocker", 99, Optional.empty())));
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch released = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        doAnswer(invocation -> {
            started.countDown();
            released.await();
            finished.countDown();
            return null;
        }).when(refresh).warmDetail("workspace-1", "acme/widgets", 99);
        ReviewTaskObserver observer = new ReviewTaskObserver(mock(AgentEventService.class), store, mock(ObjectProvider.class), refreshes, mock(ObjectProvider.class));
        try {
            observer.onPullRequestsRefreshed(new PullRequestsRefreshed());
            assertThat(started.await(1, SECONDS)).isTrue();
            when(store.listOpenReviews()).thenReturn(ImmutableList.of(
                    pullRequestReview("first", "public-workspace", "acme/widgets", 1, TaskId.random().toString(), Instant.EPOCH),
                    pullRequestReview("second", "private-workspace", "acme/widgets", 1, TaskId.random().toString(), Instant.EPOCH)));

            observer.onPullRequestsRefreshed(new PullRequestsRefreshed());
            released.countDown();

            verify(refresh, timeout(1000)).warmDetail("public-workspace", "acme/widgets", 1);
            verify(refresh, timeout(1000)).warmDetail("private-workspace", "acme/widgets", 1);
        }
        finally {
            released.countDown();
            finished.await(1, SECONDS);
            observer.close();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void slowRemoteUpdatesDoNotDelayReviewProgress(boolean listRefresh)
            throws InterruptedException
    {
        AgentReviewStore store = mock(AgentReviewStore.class);
        PullRequestRefreshService refresh = mock(PullRequestRefreshService.class);
        ObjectProvider<PullRequestRefreshService> refreshes = mock(ObjectProvider.class);
        when(refreshes.getObject()).thenReturn(refresh);
        when(store.listOpenReviews()).thenReturn(ImmutableList.of(review("remote", 1, Optional.empty())));
        AgentReviewService service = mock(AgentReviewService.class);
        ObjectProvider<AgentReviewService> services = mock(ObjectProvider.class);
        when(services.getObject()).thenReturn(service);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch released = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        Answer<Void> waitForRelease = invocation -> {
            started.countDown();
            released.await();
            finished.countDown();
            return null;
        };
        doAnswer(waitForRelease).when(refresh).warmDetail("workspace-1", "acme/widgets", 1);
        doAnswer(waitForRelease).when(service).observeHead(101, "head");
        ReviewTaskObserver observer = new ReviewTaskObserver(mock(AgentEventService.class), store, services, refreshes, mock(ObjectProvider.class));
        try {
            if (listRefresh) {
                observer.onPullRequestsRefreshed(new PullRequestsRefreshed());
            }
            else {
                observer.onDetailRefreshed(new PullRequestDetailRefreshed(101, "acme/widgets", 1, Optional.of("head")));
            }
            assertThat(started.await(1, SECONDS)).isTrue();

            observer.reconcileLater("other-review");

            verify(service, timeout(1000)).reconcile("other-review");
        }
        finally {
            released.countDown();
            finished.await(1, SECONDS);
            observer.close();
        }
    }

    @Test
    void automaticClosureWaitsForEarlierCommandRecords()
            throws InterruptedException
    {
        AgentEventService events = mock(AgentEventService.class);
        AgentReview review = review("remote", 1, Optional.empty());
        TaskId taskId = TaskId.valueOf(review.taskId());
        AgentEventSource source = new AgentEventSource(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.of("maven-command"), Optional.empty());
        AgentEventEnvelope command = new AgentEventEnvelope(AgentEventEnvelope.CURRENT_SCHEMA_VERSION, EventId.random(), 1, taskId, Optional.empty(),
                source, Instant.EPOCH, new AgentEventPayload.CommandActivity(ActivityState.COMPLETED, ImmutableList.of("mvn test"),
                        Optional.empty(), Optional.of(0), false, Optional.empty(), Optional.empty(), ImmutableList.of(), false, Optional.empty()));
        when(events.readHistory(eq(taskId), any(), any())).thenReturn(new AgentHistoryPage(ImmutableList.of(), OptionalLong.empty(), OptionalLong.empty(), 0));
        when(events.subscribe(taskId, 0)).thenReturn(subscriber -> {
            subscriber.onSubscribe(mock(Flow.Subscription.class));
            subscriber.onNext(command);
        });
        AgentReviewStore store = mock(AgentReviewStore.class);
        when(store.listOpenReviews()).thenReturn(ImmutableList.of(review));
        AgentReviewService service = mock(AgentReviewService.class);
        ObjectProvider<AgentReviewService> services = mock(ObjectProvider.class);
        when(services.getObject()).thenReturn(service);
        when(service.endIfPullRequestEnded(101)).thenReturn(true);
        LocalRunService localRuns = mock(LocalRunService.class);
        ObjectProvider<LocalRunService> runServices = mock(ObjectProvider.class);
        when(runServices.getObject()).thenReturn(localRuns);
        CountDownLatch recording = new CountDownLatch(1);
        CountDownLatch released = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        doAnswer(invocation -> {
            recording.countDown();
            released.await();
            finished.countDown();
            return null;
        }).when(localRuns).recordAgentCommand(review.id(), command);
        PullRequestRefreshService refresh = mock(PullRequestRefreshService.class);
        ObjectProvider<PullRequestRefreshService> refreshes = mock(ObjectProvider.class);
        when(refreshes.getObject()).thenReturn(refresh);
        CountDownLatch refreshed = new CountDownLatch(1);
        doAnswer(invocation -> {
            refreshed.countDown();
            return null;
        }).when(refresh).warmDetail("workspace-1", "acme/widgets", 1);
        ReviewTaskObserver observer = new ReviewTaskObserver(events, store, services, refreshes, runServices);
        try {
            observer.watch(review);
            assertThat(recording.await(1, SECONDS)).isTrue();
            observer.onDetailRefreshed(new PullRequestDetailRefreshed(101, "acme/widgets", 1, Optional.of("head")));
            observer.onPullRequestsRefreshed(new PullRequestsRefreshed());
            // The refresh executor has run work submitted after the closure notification, but closure still waits for the command record.
            assertThat(refreshed.await(1, SECONDS)).isTrue();
            verify(service, never()).endIfPullRequestEnded(101);

            released.countDown();

            verify(service, timeout(1000)).endIfPullRequestEnded(101);
            verify(service, never()).observeHead(eq(101L), any());
        }
        finally {
            released.countDown();
            finished.await(1, SECONDS);
            observer.close();
        }
    }

    @Test
    void refreshedPullRequestsWithMatchingNamesUseTheirOwnIdentities()
    {
        AgentReviewService service = mock(AgentReviewService.class);
        ObjectProvider<AgentReviewService> services = mock(ObjectProvider.class);
        when(services.getObject()).thenReturn(service);
        when(service.endIfPullRequestEnded(101)).thenReturn(true);
        ReviewTaskObserver observer = new ReviewTaskObserver(
                mock(AgentEventService.class),
                mock(AgentReviewStore.class),
                services,
                mock(ObjectProvider.class),
                mock(ObjectProvider.class));
        try {
            observer.onDetailRefreshed(new PullRequestDetailRefreshed(101, "acme/widgets", 1, Optional.of("ended-head")));
            observer.onDetailRefreshed(new PullRequestDetailRefreshed(202, "acme/widgets", 1, Optional.of("open-head")));
            // One refresh is handled at a time, so once the open one follows its head the ended one is done.
            verify(service, timeout(1000)).observeHead(202, "open-head");
            verify(service).endIfPullRequestEnded(101);
            verify(service, never()).observeHead(eq(101L), any());
        }
        finally {
            observer.close();
        }
    }

    private static AgentReview review(String id, int number, Optional<String> sourceTaskId)
    {
        return openReview(id, "workspace-1", "acme/widgets", OptionalInt.of(number), TaskId.random().toString(), sourceTaskId, Instant.EPOCH);
    }
}
