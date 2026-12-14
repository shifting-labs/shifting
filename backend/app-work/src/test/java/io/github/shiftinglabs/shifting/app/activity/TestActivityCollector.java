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
package io.github.shiftinglabs.shifting.app.activity;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentAttention;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentAttentionStore;
import io.github.shiftinglabs.shifting.app.config.WriteVersion;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.done.DoneService;
import io.github.shiftinglabs.shifting.core.domain.Activity;
import io.github.shiftinglabs.shifting.core.domain.CommitDay;
import io.github.shiftinglabs.shifting.core.domain.DoneActivity;
import io.github.shiftinglabs.shifting.core.domain.DoneItem;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.RecentItemType;
import io.github.shiftinglabs.shifting.core.domain.RecentReason;
import io.github.shiftinglabs.shifting.core.domain.RecentTouch;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.memory.Memory;
import io.github.shiftinglabs.shifting.core.memory.MemorySource;
import io.github.shiftinglabs.shifting.core.memory.MemoryStore;
import io.github.shiftinglabs.shifting.core.store.ActivityStore;
import io.github.shiftinglabs.shifting.core.store.CommitDayStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.RecentStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestActivityCollector
{
    private static final Instant NOW = Instant.parse("2026-11-17T09:00:00Z");

    @Test
    void keepsWhatTheUserDidForNinetyDaysCountingEachActionOnceAndAskingTheHostOnceADay()
    {
        LocalDate today = LocalDate.ofInstant(NOW, ZoneId.systemDefault());
        RecentStore recent = mock(RecentStore.class);
        when(recent.findTouches(any(), any())).thenReturn(ImmutableList.of(
                touch("pr:41", RecentItemType.PULL_REQUEST, today, RecentReason.APPROVED, 12, "owner/repo", "Fix the flaky test"),
                touch("task:7f3c", RecentItemType.TASK, today, RecentReason.PROMPTED, null, null, "Add a cache")));
        MemoryStore memories = mock(MemoryStore.class);
        when(memories.list("ws-1")).thenReturn(ImmutableList.of(memory("m1", true), memory("m2", false)));
        WorkspaceStore workspaces = mock(WorkspaceStore.class);
        when(workspaces.findAll()).thenReturn(ImmutableList.of(workspace("ws-1", "owner", "repo")));
        DoneService done = mock(DoneService.class);
        when(done.done(any(), any())).thenReturn(new DoneActivity(ImmutableList.of(
                DoneItem.github(DoneItem.Kind.APPROVED, "Fix the flaky test", "owner/repo", 12, NOW),
                DoneItem.github(DoneItem.Kind.MERGED, "Expose snapshot id in table metadata", "owner/repo", 9, NOW),
                DoneItem.local(DoneItem.Kind.TASK_DONE, "Add a cache", "ws-1", "7f3c", NOW)), ImmutableList.of(new CommitDay(today, "owner/repo", 6)), true));
        List<PullRequest> dashboard = ImmutableList.of(
                pullRequest(PullRequest.Origin.AUTHORED, 31, NOW.minus(Duration.ofDays(1))),
                pullRequest(PullRequest.Origin.REVIEW_REQUESTED, 32, NOW.minus(Duration.ofDays(1))),
                pullRequest(PullRequest.Origin.AUTHORED, 33, NOW.minus(ActivityCollector.KEPT).minusSeconds(1)));
        // Someone asked the user to review #32 yesterday; the login matches whatever its case.
        when(dashboard.get(1).requestedReviewers()).thenReturn(ImmutableList.of("You"));
        when(dashboard.get(1).reviewRequestedAt()).thenReturn(NOW.minus(Duration.ofDays(1)));
        PullRequestStore pullRequests = mock(PullRequestStore.class);
        when(pullRequests.findDashboardVisible()).thenReturn(dashboard);
        CredentialService credentials = mock(CredentialService.class);
        when(credentials.cachedLogin()).thenReturn(Optional.of("you"));
        // The user allowed what one of their agents asked; a rule's allow never reaches the collector.
        TaskId task = new TaskId(UUID.fromString("7f3c0000-0000-4000-8000-000000000001"));
        AgentAttentionStore agents = mock(AgentAttentionStore.class);
        when(agents.answered(any(), any())).thenReturn(ImmutableList.of(new AgentAttention("a1", AgentAttention.Kind.DECISION, "ws-1", task, Optional.empty(),
                "Add a cache", NOW.minusSeconds(60), Optional.empty(), Optional.of(NOW), Optional.of(AgentEventPayload.ApprovalOutcome.ALLOWED))));
        MemoryActivities activities = new MemoryActivities();
        // An earlier pass saw #12 only read today; the approval since replaces that row, so the day's one action on it counts once.
        activities.saveAll(ImmutableList.of(new Activity("READ:pr:9@2026-08-01", NOW.minus(ActivityCollector.KEPT).minusSeconds(1), Activity.Verb.READ, Optional.empty(),
                "pr:9", "Old"), new Activity("READ:owner/repo#12@" + today, NOW.minusSeconds(600), Activity.Verb.READ, Optional.of("owner/repo"), "owner/repo#12",
                "Fix the flaky test")));
        CommitDayStore commits = mock(CommitDayStore.class);
        ActivityCollector collector = new ActivityCollector(recent, memories, pullRequests, workspaces, done, agents, credentials, activities, commits, new WriteVersion(),
                Clock.fixed(NOW, ZoneOffset.UTC));

        collector.collect();
        collector.collect();

        Optional<String> repository = Optional.of("owner/repo");
        assertThat(activities.since(Instant.EPOCH)).containsExactlyInAnyOrder(
                new Activity("APPROVED:owner/repo#12@" + today, NOW, Activity.Verb.APPROVED, repository, "owner/repo#12", "Fix the flaky test"),
                new Activity("PROMPTED:task:7f3c@" + today, NOW, Activity.Verb.PROMPTED, Optional.empty(), "task:7f3c", "Add a cache"),
                new Activity("SHIPPED:owner/repo#9@" + today, NOW, Activity.Verb.SHIPPED, repository, "owner/repo#9", "Expose snapshot id in table metadata"),
                new Activity("TASK_DONE:task:7f3c@" + today, NOW, Activity.Verb.TASK_DONE, repository, "task:7f3c", "Add a cache"),
                new Activity("ANSWERED:task:" + task + "@" + today, NOW, Activity.Verb.ANSWERED, repository, "task:" + task, "Add a cache"),
                new Activity("LESSON_KEPT:memory:m1@" + today, NOW, Activity.Verb.LESSON_KEPT, repository, "memory:m1", "Read snapshot ids from committed metadata"),
                // Only the user's own pull requests count as opened, and only inside the window.
                new Activity("OPENED:owner/repo#31@" + LocalDate.ofInstant(NOW.minus(Duration.ofDays(1)), ZoneId.systemDefault()), NOW.minus(Duration.ofDays(1)),
                        Activity.Verb.OPENED, repository, "owner/repo#31", "Change 31"),
                new Activity("ASKED:owner/repo#32@" + LocalDate.ofInstant(NOW.minus(Duration.ofDays(1)), ZoneId.systemDefault()), NOW.minus(Duration.ofDays(1)),
                        Activity.Verb.ASKED, repository, "owner/repo#32", "Change 32"));
        verify(recent, times(1)).findTouches(LocalDate.ofInstant(NOW.minus(ActivityCollector.KEPT), ZoneId.systemDefault()), today);
        verify(agents, times(1)).answered(ImmutableSet.of("ws-1"), NOW.minus(ActivityCollector.KEPT));
        // Ninety days take three reads of at most 31 days, and the next pass the same day asks nothing.
        verify(done, times(3)).done(any(), any());
        // Each read's commit counts are kept apart from the ledger, for as long as the ledger keeps its rows.
        verify(commits, times(3)).saveAll(ImmutableList.of(new CommitDay(today, "owner/repo", 6)));
        verify(commits, times(2)).deleteBefore(LocalDate.ofInstant(NOW.minus(ActivityCollector.KEPT), ZoneId.systemDefault()));
    }

    private static PullRequest pullRequest(PullRequest.Origin origin, int number, Instant createdAt)
    {
        PullRequest pr = mock(PullRequest.class, withSettings().mockMaker(MockMakers.INLINE));
        when(pr.origin()).thenReturn(origin);
        when(pr.repo()).thenReturn("owner/repo");
        when(pr.number()).thenReturn(number);
        when(pr.title()).thenReturn("Change " + number);
        when(pr.createdAt()).thenReturn(createdAt);
        return pr;
    }

    private static RecentTouch touch(String itemKey, RecentItemType type, LocalDate day, RecentReason reason, Integer number, String repo, String title)
    {
        return new RecentTouch(itemKey + "@" + day, type, itemKey, day, NOW, NOW, reason, 1, number, title, repo, null, null, false, null, null);
    }

    private static Memory memory(String id, boolean user)
    {
        Memory.Origin origin = user ? Memory.Origin.USER_EDIT : new Memory.Origin(false, "Saved by a task", Optional.of("task-1"));
        return new Memory(id, "ws-1", Memory.Kind.RULE, "Read snapshot ids from committed metadata", "Use the committed metadata, not the staged copy.",
                ImmutableList.of(), ImmutableList.of(MemorySource.page("https://example.com/notes", "committed metadata", NOW, Optional.empty())), origin, 1,
                Optional.empty(), 0, 0, ImmutableList.of(), NOW, NOW);
    }

    private static Workspace workspace(String id, String owner, String repo)
    {
        return new Workspace(id, owner + "/" + repo, 1L, RepoRef.of(owner, repo), Optional.empty(), Optional.empty(), 1L, RepoRef.of(owner, repo),
                Workspace.Topology.DIRECT, "main", "https://github.com/" + owner + "/" + repo + ".git", Optional.empty(), Optional.empty(), "/tmp/" + id,
                Optional.empty(), Optional.empty(), 0, NOW, NOW, HostingServer.GITHUB_COM);
    }

    private static final class MemoryActivities
            implements ActivityStore
    {
        private final Map<String, Activity> saved = new LinkedHashMap<>();

        @Override
        public void saveAll(List<Activity> activities)
        {
            activities.forEach(activity -> saved.put(activity.key(), activity));
        }

        @Override
        public List<Activity> since(Instant from)
        {
            return saved.values().stream().filter(activity -> !activity.at().isBefore(from)).sorted(Comparator.comparing(Activity::at)).collect(toImmutableList());
        }

        @Override
        public void deleteBefore(Instant cutoff)
        {
            saved.values().removeIf(activity -> activity.at().isBefore(cutoff));
        }

        @Override
        public void delete(Collection<String> keys)
        {
            keys.forEach(saved::remove);
        }
    }
}
