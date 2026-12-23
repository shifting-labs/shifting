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
package io.github.shiftinglabs.shifting.app.agenda;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentAutomation;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.app.activity.AreaProfile;
import io.github.shiftinglabs.shifting.app.activity.AreaProfiles;
import io.github.shiftinglabs.shifting.app.activity.Finishes;
import io.github.shiftinglabs.shifting.app.activity.Growth;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.Ask;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.Mine;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.Other;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.RefInfo;
import io.github.shiftinglabs.shifting.app.agent.IssueDevelopmentService;
import io.github.shiftinglabs.shifting.app.assistant.AssistantPermissions;
import io.github.shiftinglabs.shifting.app.assistant.AssistantSettings;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.app.story.StoryLinks;
import io.github.shiftinglabs.shifting.core.domain.Activity;
import io.github.shiftinglabs.shifting.core.domain.AgendaCalendar;
import io.github.shiftinglabs.shifting.core.domain.AgendaDay;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.EventRead;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingRepository;
import io.github.shiftinglabs.shifting.core.store.ActivityStore;
import io.github.shiftinglabs.shifting.core.store.AgendaStore;
import io.github.shiftinglabs.shifting.core.store.EpicStore;
import io.github.shiftinglabs.shifting.core.store.EventReadStore;
import io.github.shiftinglabs.shifting.core.store.HostingIdentityStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.RecentStore;
import io.github.shiftinglabs.shifting.core.store.RepositoryIssueStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockMakers;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.core.hosting.HostingServer.GITHUB_COM;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestAgendaService
{
    private static final ZoneId ZONE = ZoneId.systemDefault();
    private static final Instant MORNING = LocalDateTime.parse("2026-11-13T09:00").atZone(ZONE).toInstant();
    private static final String STORAGE = "owner/repo:plugin/storage";
    private static final String ISSUE = "issue:ws1:owner/repo#77";

    private final MemoryStore store = new MemoryStore();
    private final AgendaReader reader = mock(AgendaReader.class);
    private final AreaProfiles areas = mock(AreaProfiles.class);
    private final ItemTaskStarter starts = mock(ItemTaskStarter.class);
    private final ActivityStore activities = mock(ActivityStore.class);
    private final AtomicReference<Instant> now = new AtomicReference<>(MORNING);
    private final InMemoryAppSettingsStore settings = new InMemoryAppSettingsStore();
    private final EventReadStore reads = mock(EventReadStore.class);
    private final PickLive live = mock(PickLive.class);
    private final AgendaCalendarReader calendars = mock(AgendaCalendarReader.class);
    private final Map<String, PullRequest> pulls = new HashMap<>();
    /** Issues and tickets assigned to the user, which only the queue reads. */
    private final List<Ask> assigned = new ArrayList<>();
    private final PullRequestStore cachedPulls = mock(PullRequestStore.class);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final HostingIdentityStore identities = mock(HostingIdentityStore.class);
    private AgendaService agenda;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp()
    {
        Clock clock = new Clock()
        {
            @Override
            public ZoneId getZone()
            {
                return ZONE;
            }

            @Override
            public Clock withZone(ZoneId zone)
            {
                return this;
            }

            @Override
            public Instant instant()
            {
                return now.get();
            }
        };
        when(calendars.cached(any())).thenReturn(Optional.of(AgendaCalendar.of("off")));
        when(reader.read(any(), any(), any(), any())).thenAnswer(call -> snapshot());
        when(reader.waiting()).thenAnswer(call -> {
            AgendaSnapshot snapshot = snapshot();
            Map<String, RefInfo> refs = new LinkedHashMap<>(snapshot.refs());
            refs.put(ISSUE, new RefInfo(Optional.of(MORNING.minus(Duration.ofDays(1))), Optional.of("ws1"), AgendaTarget.issue("owner/repo", 77, "ws1")));
            return new AgendaReader.Waiting(ImmutableList.<Ask>builder().addAll(snapshot.asks()).addAll(assigned).build(), snapshot.mine(), refs, pulls);
        });
        when(areas.current()).thenReturn(new AreaProfile(Optional.empty(), ImmutableList.of(new AreaProfile.Area("owner/repo", Optional.of("plugin/storage"),
                Optional.of("Storage plugins"), 0.6, AreaProfile.Trend.STEADY, ImmutableMap.of(), ImmutableList.of())), ImmutableMap.of()));
        when(areas.areaOf(anyString(), anyLong(), anyString(), any())).thenAnswer(call -> call.getArgument(0).equals("owner/repo") ? STORAGE : call.getArgument(0));
        Growth growth = mock(Growth.class);
        when(growth.areas()).thenReturn(ImmutableList.of());
        // Marks decide; no stored fact closes anything here.
        PickSettingsService picks = new PickSettingsService(settings, AgendaFixtures.mapper(), clock);
        AgendaDone done = new AgendaDone(cachedPulls, mock(WorkItemStore.class), mock(EpicStore.class), mock(RecentStore.class),
                mock(ObjectProvider.class), workspaces, identities, mock(RepositoryIssueStore.class), mock(IssueDevelopmentService.class), mock(AgentTaskStore.class),
                picks, reads, mock(OwnWords.class), clock);
        agenda = new AgendaService(store, reader, calendars, done, new AgendaSettings(settings, AgendaFixtures.mapper()), picks, mock(AimParts.class),
                mock(AimProgress.class), areas, growth,
                mock(Finishes.class), starts, mock(Lessons.class), activities, mock(StoryLinks.class), reads, live,
                new AssistantSettings(settings, AgendaFixtures.mapper()), clock);
    }

    @Test
    void opensTheDayWithoutWaitingOnTheCalendarAndTakesItFromTheBackgroundRead()
    {
        LocalDate today = LocalDate.ofInstant(MORNING, ZONE);
        when(calendars.cached(any())).thenReturn(Optional.empty());
        agenda.today(Optional.empty());
        verify(calendars, never()).read(any(), any());
        verify(calendars, never()).today(any(), any());
        assertThat(store.find(today).orElseThrow().calendar()).map(AgendaCalendar::state).contains("unavailable");

        when(calendars.read(any(), any())).thenReturn(AgendaCalendar.of("off"));
        agenda.readCalendar();
        assertThat(store.find(today).orElseThrow().calendar()).map(AgendaCalendar::state).contains("off");
    }

    @Test
    void makesTheListOnFirstLookAndFillsAgainOnlyWhenDue()
    {
        AgendaView first = agenda.today(Optional.empty());

        // riley's re-review and the user's approved change wait in the queue; the list keeps the work the user chooses, two in plugin/storage.
        assertThat(first.items()).extracting(AgendaView.Item::ref, AgendaView.Item::reason, AgendaView.Item::action, AgendaView.Item::status).containsExactly(
                tuple("pr:owner/repo#101", "focus", "review", "open"),
                tuple("pr:owner/repo#103", "focus", "review", "open"));
        assertThat(first.items().getFirst().area()).contains(STORAGE);
        assertThat(first.items().getFirst().size()).contains("M");

        agenda.today(Optional.empty());
        now.set(MORNING.plus(Duration.ofMinutes(9)));
        agenda.today(Optional.empty());
        verify(reader, times(1)).read(any(), any(), any(), any());

        now.set(MORNING.plus(Duration.ofMinutes(10)));
        assertThat(agenda.today(Optional.empty()).items()).isEqualTo(first.items());
        verify(reader, times(2)).read(any(), any(), any(), any());
    }

    @Test
    void aFinishedPickGetsOneUpNextUnderIt()
    {
        agenda.today(Optional.empty());

        List<AgendaView.Item> items = agenda.mark("pr:owner/repo#101", Optional.of(AgendaDay.Mark.DONE)).items();

        // #104 was the third open pick in plugin/storage; the finish freed its place, right under the pick that finished.
        assertThat(items).extracting(AgendaView.Item::ref, AgendaView.Item::status).containsExactly(
                tuple("pr:owner/repo#101", "done"),
                tuple("pr:owner/repo#104", "open"),
                tuple("pr:owner/repo#103", "open"));
        assertThat(items.get(1).upNextOf()).contains("pr:owner/repo#101");
        // The finish also tells the picks it was worth showing, once.
        agenda.today(Optional.empty());
        verify(activities, times(1)).saveAll(ImmutableList.of(new Activity("PICK_FINISHED:owner/repo#101@2026-11-13", MORNING, Activity.Verb.PICK_FINISHED,
                Optional.of("owner/repo"), "owner/repo#101", "Parallelize manifest reads")));
    }

    @Test
    void withTodaysPicksOffTodayKeepsOnlyWhatWaitsOnTheUser()
    {
        new AssistantSettings(settings, AgendaFixtures.mapper()).save(new AssistantPermissions(false, false, false, true, true, false, true, true));

        AgendaView view = agenda.today(Optional.empty());
        assertThat(view.items()).isEmpty();
        assertThat(view.stepUp()).isEmpty();
        assertThat(view.waiting()).extracting(waiting -> waiting.item().ref()).containsExactly("pr:owner/repo#34", "pr:owner/gateway#612");
    }

    @Test
    void theQueueHoldsPeopleFirstThenTheUsersOwnPullRequestsWithoutSlots()
    {
        AgendaView view = agenda.today(Optional.empty());

        assertThat(view.waiting()).extracting(AgendaView.Waiting::group, waiting -> waiting.item().ref(), waiting -> waiting.item().action(),
                waiting -> waiting.item().why(), waiting -> waiting.item().status(), AgendaView.Waiting::fixable, AgendaView.Waiting::chore).containsExactly(
                tuple("people", "pr:owner/repo#34", "re_review", "riley pushed 3 commits since your review", "open", false, false),
                // Merging brings the user no gain: a chore.
                tuple("work", "pr:owner/gateway#612", "merge", "Approved, and checks pass", "open", false, true));
        // Only the user's own pull request is theirs to fix.
        assertThat(agenda.yours("pr:owner/gateway#612")).map(found -> found.item().action()).contains(AgendaItem.Action.MERGE);
        assertThat(agenda.yours("pr:owner/repo#34")).isEmpty();
        // The re-review waits from when it became the user's.
        assertThat(view.waiting().getFirst().item().at()).contains(MORNING.minus(Duration.ofDays(2)));
        // A workspace's own picks answer no one, so its view has no queue.
        assertThat(agenda.today(Optional.of("ws1")).waiting()).isEmpty();
    }

    @Test
    void aPullRequestNobodyTouchedForTwoMonthsLeavesTheQueue()
    {
        // riley's re-review last moved two days before the morning, the user's approved change one day before.
        now.set(MORNING.plus(Picks.IDLE).minus(Duration.ofDays(1)));
        assertThat(agenda.today(Optional.empty()).waiting()).extracting(waiting -> waiting.item().ref()).containsExactly("pr:owner/gateway#612");

        now.set(MORNING.plus(Picks.IDLE));
        assertThat(agenda.today(Optional.empty()).waiting()).isEmpty();
    }

    @Test
    void anIssueAssignedToTheUserWaitsInDecideUntilLaterDismissOrTwoQuietMonths()
    {
        assigned.add(new Ask(ISSUE, "assigned_issue", "Cache tag lookups per connection", Optional.of("sam"), false, Optional.of(MORNING.minus(Duration.ofDays(1))),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()));

        AgendaView view = agenda.today(Optional.empty());

        assertThat(view.waiting()).extracting(AgendaView.Waiting::group, waiting -> waiting.item().ref(), waiting -> waiting.item().action(), waiting -> waiting.item().why())
                .containsExactly(
                        tuple("people", "pr:owner/repo#34", "re_review", "riley pushed 3 commits since your review"),
                        tuple("people", ISSUE, "start", "Assigned to you"),
                        tuple("work", "pr:owner/gateway#612", "merge", "Approved, and checks pass"));
        // Later holds it until a time; only a pull request waits for a push or its checks.
        assertThat(agenda.hold(ISSUE, "tomorrow", Optional.empty(), Optional.empty()).waiting()).extracting(waiting -> waiting.item().ref()).doesNotContain(ISSUE);
        assertThatThrownBy(() -> agenda.hold(ISSUE, "push", Optional.empty(), Optional.empty())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> agenda.hold(ISSUE, "checks", Optional.empty(), Optional.empty())).isInstanceOf(IllegalArgumentException.class);
        now.set(LocalDate.ofInstant(MORNING, ZONE).plusDays(1).atStartOfDay(ZONE).toInstant());
        assertThat(agenda.today(Optional.empty()).waiting()).extracting(waiting -> waiting.item().ref()).contains(ISSUE);

        // Dismiss keeps it out until it changes again.
        assertThat(agenda.gotIt(ISSUE).waiting()).extracting(waiting -> waiting.item().ref()).doesNotContain(ISSUE);
        agenda.undoGotIt(ISSUE);
        // Nobody touched it for two months: it leaves.
        Instant quiet = MORNING.minus(Duration.ofDays(1)).plus(Picks.IDLE);
        now.set(quiet.minus(Duration.ofHours(1)));
        assertThat(agenda.today(Optional.empty()).waiting()).extracting(waiting -> waiting.item().ref()).contains(ISSUE);
        now.set(quiet.plusSeconds(1));
        assertThat(agenda.today(Optional.empty()).waiting()).extracting(waiting -> waiting.item().ref()).doesNotContain(ISSUE);
    }

    @Test
    void notInterestedKeepsAPullRequestOutOfTheQueue()
    {
        agenda.today(Optional.empty());

        AgendaView view = agenda.mark("pr:owner/repo#34", Optional.of(AgendaDay.Mark.LESS));

        assertThat(view.waiting()).extracting(waiting -> waiting.item().ref()).containsExactly("pr:owner/gateway#612");
        // It stays out on later looks, past the days a Got it or a hold would last.
        now.set(MORNING.plus(Duration.ofDays(45)));
        assertThat(agenda.today(Optional.empty()).waiting()).extracting(waiting -> waiting.item().ref()).doesNotContain("pr:owner/repo#34");
        assertThatThrownBy(() -> agenda.mark("pr:owner/repo#999", Optional.of(AgendaDay.Mark.LESS))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aQueueItemWhoseNewestActivityAsksNothingLeavesTheQueue()
    {
        assigned.add(new Ask(ISSUE, "assigned_issue", "Cache tag lookups per connection", Optional.of("sam"), false, Optional.of(MORNING.minus(Duration.ofDays(1))),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()));
        stored(new EventRead(ISSUE, MORNING.minusSeconds(60), MORNING, false, "sam thanked you.", "Only thanks; nothing is asked of you.", ImmutableList.of(), 1,
                Optional.empty()));

        AgendaView view = agenda.today(Optional.empty());

        assertThat(view.waiting()).extracting(waiting -> waiting.item().ref()).containsExactly("pr:owner/repo#34", "pr:owner/gateway#612");
        assertThat(view.reads()).isEmpty();
    }

    @Test
    void aPullRequestToReviewStaysInTheQueueWhenItsNewestActivityAsksNothing()
    {
        stored(new EventRead("pr:owner/repo#34", MORNING.minusSeconds(60), MORNING, false, "Rebased, same change", "Nobody asks you to look again.", ImmutableList.of(), 1,
                Optional.empty()));

        assertThat(agenda.today(Optional.empty()).waiting().getFirst().item()).satisfies(item -> {
            assertThat(item.ref()).isEqualTo("pr:owner/repo#34");
            assertThat(item.status()).isEqualTo("fyi");
            assertThat(item.doneText()).contains("Rebased, same change");
        });
    }

    @Test
    void aHeldQueueItemComesBackWhenItsTimeArrivesWithItsFirstWait()
    {
        agenda.today(Optional.empty());

        AgendaView held = agenda.hold("pr:owner/repo#34", "tomorrow", Optional.empty(), Optional.empty());

        assertThat(held.waiting()).extracting(waiting -> waiting.item().ref()).containsExactly("pr:owner/gateway#612");
        Instant tomorrow = LocalDate.ofInstant(MORNING, ZONE).plusDays(1).atStartOfDay(ZONE).toInstant();
        assertThat(held.nextHoldAt()).contains(tomorrow);
        now.set(tomorrow);
        assertThat(agenda.today(Optional.empty()).waiting()).filteredOn(waiting -> waiting.item().ref().equals("pr:owner/repo#34")).singleElement()
                .satisfies(waiting -> assertThat(waiting.item().at()).contains(MORNING.minus(Duration.ofDays(2))));

        assertThatThrownBy(() -> agenda.hold("work:w22", "tomorrow", Optional.empty(), Optional.empty())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> agenda.hold("pr:owner/repo#34", "time", Optional.of(MORNING), Optional.empty())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> agenda.hold("pr:owner/repo#34", "later", Optional.empty(), Optional.empty())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void timedNoticeHoldsKeepExistingPullRequestHoldsAndEndAtTheirOwnTime()
    {
        Instant pullReturns = MORNING.plusSeconds(1800);
        settings.put("picks.settings", """
                {"pinned": ["owner/repo:plugin/storage"], "muted": [], "personalized": true, "less": [],
                 "held": [{"ref": "pr:owner/repo#34", "kind": "TIME", "until": "%s", "at": "%s"}]}
                """.formatted(pullReturns, MORNING));

        Instant tomorrow = LocalDate.ofInstant(MORNING, ZONE).plusDays(1).atStartOfDay(ZONE).toInstant();
        agenda.hold("notice:failure:review1", "tomorrow", Optional.empty(), Optional.empty());

        AgendaView holding = agenda.today(Optional.empty());
        assertThat(holding.heldNotices()).containsExactly("failure:review1");
        assertThat(holding.waiting()).extracting(waiting -> waiting.item().ref()).containsExactly("pr:owner/gateway#612");
        assertThat(holding.nextHoldAt()).contains(pullReturns);
        assertThat(holding.waitingOnHoldEvent()).isFalse();
        AgendaView workspace = agenda.today(Optional.of("ws1"));
        assertThat(workspace.heldNotices()).isEmpty();
        assertThat(workspace.nextHoldAt()).isEmpty();
        assertThat(workspace.waitingOnHoldEvent()).isFalse();

        now.set(pullReturns);
        assertThat(agenda.today(Optional.empty()).nextHoldAt()).contains(tomorrow);
        now.set(tomorrow);
        AgendaView returned = agenda.today(Optional.empty());
        assertThat(returned.heldNotices()).isEmpty();
        assertThat(returned.nextHoldAt()).isEmpty();
    }

    @Test
    void aNoticeHeldForTheNextPushUsesTheStoredWorkspacePullRequest()
    {
        RepoRef repo = RepoRef.of("owner", "repo");
        Workspace workspace = new Workspace("ws1", "Repository", 1, repo, Optional.empty(), Optional.empty(), 1, repo, Workspace.Topology.DIRECT, "main",
                "https://github.com/owner/repo.git", Optional.empty(), Optional.empty(), "/tmp/repo", Optional.empty(), Optional.empty(), 0, MORNING, MORNING, GITHUB_COM);
        when(workspaces.findById("ws1")).thenReturn(Optional.of(workspace));
        when(workspaces.findHostingRepositoryId("ws1")).thenReturn(Optional.of(100L));
        when(cachedPulls.findByHostingRepository(100, 34)).thenReturn(Optional.of(row(MORNING, PullRequestDetail.CiStatus.FAILING)));

        String ref = "notice:failure:review1";
        Optional<String> pullRef = Optional.of("pr:ws1:owner/repo#34");
        AgendaView holding = agenda.hold(ref, "push", Optional.empty(), pullRef);
        assertThat(holding.heldNotices()).containsExactly("failure:review1");
        assertThat(holding.nextHoldAt()).isEmpty();
        assertThat(holding.waitingOnHoldEvent()).isTrue();
        assertThat(holding.waiting()).extracting(waiting -> waiting.item().ref()).contains("pr:owner/repo#34");
        // Setting one request aside is about the whole pull request.
        assertThat(agenda.setAsidePulls()).containsExactly(new AgendaService.AsidePull(Optional.of("ws1"), "owner/repo", 34, MORNING));
        assertThatThrownBy(() -> agenda.hold(ref, "push", Optional.empty(), Optional.empty())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> agenda.hold(ref, "checks", Optional.empty(), Optional.empty())).isInstanceOf(IllegalArgumentException.class);

        now.set(MORNING.plusSeconds(120));
        when(cachedPulls.findByHostingRepository(100, 34)).thenReturn(Optional.of(row(MORNING.plusSeconds(60), PullRequestDetail.CiStatus.FAILING)));
        AgendaView returned = agenda.today(Optional.empty());
        assertThat(returned.heldNotices()).isEmpty();
        assertThat(returned.waitingOnHoldEvent()).isFalse();
        assertThat(agenda.setAsidePulls()).isEmpty();

        // A cross-repository notice uses a unique cached path on the same server as its workspace.
        HostingRepository related = new HostingRepository(101, 1, "2", "owner/related", URI.create("https://github.com/owner/related"),
                URI.create("https://github.com/owner/related.git"), Optional.empty(), Optional.of("main"));
        when(identities.findRepositories(workspace.server(), "owner/related")).thenReturn(ImmutableList.of(related));
        when(cachedPulls.findByHostingRepository(101, 34)).thenReturn(Optional.of(row(MORNING, PullRequestDetail.CiStatus.FAILING)));
        assertThat(agenda.hold(ref, "push", Optional.empty(), Optional.of("pr:ws1:owner/related#34")).heldNotices()).containsExactly("failure:review1");
        when(cachedPulls.findByHostingRepository(101, 34)).thenReturn(Optional.of(row(MORNING.plusSeconds(180), PullRequestDetail.CiStatus.FAILING)));
        assertThat(agenda.today(Optional.empty()).heldNotices()).isEmpty();
    }

    @Test
    void aQueuedPullRequestHeldForItsChecksWaitsOnlyUntilTheyPass()
    {
        String ref = "pr:owner/repo#34";
        pulls.put(ref, row(MORNING, PullRequestDetail.CiStatus.FAILING));
        AgendaView holding = agenda.hold(ref, "checks", Optional.empty(), Optional.empty());
        assertThat(holding.waiting()).extracting(waiting -> waiting.item().ref()).doesNotContain(ref);
        assertThat(holding.waitingOnHoldEvent()).isTrue();

        pulls.put(ref, row(MORNING, PullRequestDetail.CiStatus.PASSING));
        assertThat(agenda.today(Optional.empty()).waitingOnHoldEvent()).isFalse();
    }

    @Test
    void aHoldEndsAtItsTimeOnTheNextPushOrWhenTheChecksPass()
    {
        String ref = "pr:owner/repo#34";
        PickSettings.Hold time = new PickSettings.Hold(ref, PickSettings.Hold.Kind.TIME, Optional.of(MORNING.plusSeconds(60)), MORNING, Optional.empty());
        assertThat(AgendaService.held(time, Optional.empty(), MORNING)).isTrue();
        assertThat(AgendaService.held(time, Optional.empty(), MORNING.plusSeconds(60))).isFalse();

        PickSettings.Hold push = new PickSettings.Hold(ref, PickSettings.Hold.Kind.PUSH, Optional.empty(), MORNING, Optional.empty());
        assertThat(AgendaService.held(push, Optional.of(row(MORNING.minusSeconds(60), PullRequestDetail.CiStatus.FAILING)), MORNING)).isTrue();
        assertThat(AgendaService.held(push, Optional.of(row(MORNING.plusSeconds(60), PullRequestDetail.CiStatus.FAILING)), MORNING)).isFalse();

        PickSettings.Hold checks = new PickSettings.Hold(ref, PickSettings.Hold.Kind.CHECKS, Optional.empty(), MORNING, Optional.empty());
        assertThat(AgendaService.held(checks, Optional.of(row(MORNING, PullRequestDetail.CiStatus.PENDING)), MORNING)).isTrue();
        assertThat(AgendaService.held(checks, Optional.of(row(MORNING, PullRequestDetail.CiStatus.PASSING)), MORNING)).isFalse();
    }

    /** riley's pull request #34 as stored, with when its head was last pushed and what its checks show. */
    private static PullRequest row(Instant pushed, PullRequestDetail.CiStatus checks)
    {
        return new PullRequest(34, "owner/repo", 34, "Evict stale snapshot entries", "riley", "https://github.com/owner/repo/pull/34", MORNING, MORNING,
                PullRequest.Origin.REVIEW_REQUESTED, ImmutableList.of(), ImmutableMap.of(), false, null, null, null, ImmutableList.of(), checks, 150, 50, 2, "open", null,
                null, true, "clean", pushed, "evict", null, pushed, null, null);
    }

    @Test
    void theUsersOwnPullRequestShowsWhatItsUnansweredActivitySays()
    {
        stored(new EventRead("pr:owner/gateway#612", MORNING.minusSeconds(60), MORNING, true, "sam asks to keep the old route as a fallback.",
                "It asks you for a change on your pull request.", ImmutableList.of(), 1, Optional.empty()));

        assertThat(agenda.today(Optional.empty()).reads()).containsOnlyKeys("pr:owner/gateway#612");
    }

    @Test
    void aQueueItemShowsWhatRunsOnItAndAButtonThatCanOnlyOpenSaysOpen()
    {
        when(live.of(any())).thenReturn(ImmutableMap.of("pr:owner/gateway#612", new PickLive.Live(Optional.of("Its checks are running."),
                Optional.of("CI Autofix is paused. Ask someone with write access to rerun the failed job."), true)));

        assertThat(agenda.today(Optional.empty()).waiting()).map(AgendaView.Waiting::item).filteredOn(item -> item.ref().equals("pr:owner/gateway#612")).singleElement()
                .satisfies(item -> {
                    assertThat(item.running()).contains("Its checks are running.");
                    assertThat(item.note()).contains("CI Autofix is paused. Ask someone with write access to rerun the failed job.");
                    assertThat(item.action()).isEqualTo("open");
                });
    }

    @Test
    void gotItClearsAPickWithoutAFinishUntilSomethingNewerIsRead()
    {
        stored(new EventRead("pr:owner/repo#34", MORNING.minusSeconds(60), MORNING, true, "riley pushed 3 commits that address your comments.",
                "It waits on your re-review.", ImmutableList.of(new EventRead.Action(EventRead.Action.Kind.REVIEW, Optional.empty())), 1, Optional.empty()));
        assertThat(agenda.today(Optional.empty()).reads()).containsOnlyKeys("pr:owner/repo#34");
        Instant later = MORNING.plusSeconds(60);
        now.set(later);

        AgendaView view = agenda.gotIt("pr:owner/repo#34");

        // Cleared, the re-review leaves the queue until something newer happens on it.
        assertThat(view.waiting()).extracting(waiting -> waiting.item().ref()).containsExactly("pr:owner/gateway#612");
        assertThat(view.reads()).isEmpty();
        verify(activities).saveAll(ImmutableList.of(new Activity("READ:owner/repo#34@2026-11-13", later, Activity.Verb.READ, Optional.of("owner/repo"),
                "owner/repo#34", "Evict stale snapshot entries")));
        assertThatThrownBy(() -> agenda.gotIt("pr:owner/repo#999")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void whatIsAskedAgainAfterGotItShowsWithoutWhatWasReadBefore()
    {
        String ref = "pr:owner/repo#34";
        stored(new EventRead(ref, MORNING.minusSeconds(60), MORNING, true, "riley pushed 3 commits that address your comments.", "It waits on your re-review.",
                ImmutableList.of(), 1, Optional.empty()));
        agenda.today(Optional.empty());
        assertThat(agenda.gotIt(ref).waiting()).extracting(waiting -> waiting.item().ref()).doesNotContain(ref);

        AgendaReader.Waiting before = reader.waiting();
        Ask again = new Ask(ref, "review_requested", "Evict stale snapshot entries", Optional.of("riley"), false, Optional.of(MORNING.plusSeconds(60)), Optional.of(60),
                Optional.empty(), Optional.empty(), Optional.empty());
        when(reader.waiting()).thenReturn(new AgendaReader.Waiting(ImmutableList.of(again), before.mine(), before.refs(), pulls));
        AgendaView view = agenda.today(Optional.empty());

        assertThat(view.waiting()).extracting(waiting -> waiting.item().ref()).contains(ref);
        assertThat(view.reads()).isEmpty();
    }

    /** The store answers only for the refs asked about, as the real one does. */
    private void stored(EventRead read)
    {
        when(reads.find(any())).thenAnswer(call -> call.<Collection<String>>getArgument(0).contains(read.subject()) ? ImmutableMap.of(read.subject(), read)
                : ImmutableMap.of());
    }

    @Test
    void openingAPickIsAWeakSignOfInterest()
    {
        agenda.today(Optional.empty());

        agenda.opened("pr:owner/repo#101");

        verify(activities).saveAll(ImmutableList.of(new Activity("PICK_OPENED:owner/repo#101@2026-11-13", MORNING, Activity.Verb.PICK_OPENED, Optional.of("owner/repo"),
                "owner/repo#101", "Parallelize manifest reads")));
        // An item of the queue opens the same way.
        agenda.opened("pr:owner/repo#34");
        verify(activities).saveAll(ImmutableList.of(new Activity("PICK_OPENED:owner/repo#34@2026-11-13", MORNING, Activity.Verb.PICK_OPENED, Optional.of("owner/repo"),
                "owner/repo#34", "Evict stale snapshot entries")));
        assertThatThrownBy(() -> agenda.opened("pr:owner/repo#999")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void setsPicksAsideAndKeepsLessLikeThisForTheSheet()
    {
        agenda.today(Optional.empty());

        agenda.mark("pr:owner/repo#103", Optional.of(AgendaDay.Mark.TOMORROW));
        AgendaView view = agenda.mark("pr:owner/repo#101", Optional.of(AgendaDay.Mark.LESS));

        assertThat(view.items()).extracting(AgendaView.Item::ref, AgendaView.Item::status, AgendaView.Item::byYou).contains(
                tuple("pr:owner/repo#103", "tomorrow", true),
                tuple("pr:owner/repo#101", "less", true));
        assertThat(agenda.picksView().less()).singleElement().satisfies(less -> {
            assertThat(less.ref()).isEqualTo("pr:owner/repo#101");
            assertThat(less.area()).contains(STORAGE);
        });
        assertThat(agenda.picksView().areas()).extracting(AgendaService.AreaChoice::key, AgendaService.AreaChoice::name)
                .containsExactly(tuple(STORAGE, Optional.of("Storage plugins")));

        assertThat(agenda.undoLess("pr:owner/repo#101").less()).isEmpty();
        assertThat(agenda.today(Optional.empty()).items()).filteredOn(item -> item.ref().equals("pr:owner/repo#101")).singleElement()
                .satisfies(item -> assertThat(item.status()).isEqualTo("open"));
        assertThatThrownBy(() -> agenda.mark("pr:owner/repo#999", Optional.of(AgendaDay.Mark.DONE))).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("That item is not on today's list");
    }

    @Test
    void aPickIsAlreadySetAsideOnlyByThatVeryMark()
    {
        agenda.today(Optional.empty());
        // Open in the list or the queue, or never there.
        assertSetAside("pr:owner/repo#103", Optional.empty());
        assertSetAside("pr:owner/repo#34", Optional.empty());
        assertSetAside("pr:owner/repo#999", Optional.empty());

        agenda.mark("pr:owner/repo#103", Optional.of(AgendaDay.Mark.TOMORROW));
        agenda.mark("pr:owner/repo#101", Optional.of(AgendaDay.Mark.LESS));
        agenda.mark("pr:owner/repo#34", Optional.of(AgendaDay.Mark.TOMORROW));
        agenda.mark("pr:owner/gateway#612", Optional.of(AgendaDay.Mark.LESS));
        AgendaDay day = store.find(LocalDate.ofInstant(MORNING, ZONE)).orElseThrow();
        Optional<String> learned = settings.get("picks.settings");
        assertSetAside("pr:owner/repo#103", Optional.of(AgendaDay.Mark.TOMORROW));
        assertSetAside("pr:owner/repo#101", Optional.of(AgendaDay.Mark.LESS));
        assertSetAside("pr:owner/repo#34", Optional.of(AgendaDay.Mark.TOMORROW));
        assertSetAside("pr:owner/gateway#612", Optional.of(AgendaDay.Mark.LESS));
        // Asking changes nothing and learns nothing.
        assertThat(store.find(day.day())).contains(day);
        assertThat(settings.get("picks.settings")).isEqualTo(learned);

        agenda.mark("pr:owner/repo#103", Optional.of(AgendaDay.Mark.DONE));
        assertSetAside("pr:owner/repo#103", Optional.empty());
        // Held for something other than tomorrow.
        agenda.hold("pr:owner/repo#34", "push", Optional.empty(), Optional.empty());
        assertSetAside("pr:owner/repo#34", Optional.empty());
        agenda.hold("pr:owner/repo#34", "time", Optional.of(MORNING.plusSeconds(3600)), Optional.empty());
        assertSetAside("pr:owner/repo#34", Optional.empty());
    }

    @Test
    void aPickThatNeedsTheUserAgainIsFinishedOrFromAnotherDayIsNotSetAside()
    {
        agenda.today(Optional.empty());
        agenda.mark("pr:owner/repo#103", Optional.of(AgendaDay.Mark.TOMORROW));
        agenda.mark("pr:owner/repo#101", Optional.of(AgendaDay.Mark.LESS));
        agenda.mark("pr:owner/repo#34", Optional.of(AgendaDay.Mark.TOMORROW));

        // sam asks for the review of a pick kept for tomorrow: it waits in the queue, for a reason the mark knew nothing about.
        AgendaSnapshot before = snapshot();
        Map<String, RefInfo> refs = new HashMap<>(before.refs());
        refs.put("pr:owner/repo#103", new RefInfo(Optional.of(MORNING), Optional.of("ws1"), AgendaTarget.pull(103, "owner/repo", 103, Optional.of("ws1"))));
        Ask asked = new Ask("pr:owner/repo#103", "review_requested", "Bound the catalog cache by bytes", Optional.of("sam"), false, Optional.of(MORNING), Optional.of(60),
                Optional.empty(), Optional.empty(), Optional.empty());
        when(reader.waiting()).thenReturn(new AgendaReader.Waiting(ImmutableList.<Ask>builder().addAll(before.asks()).add(asked).build(), before.mine(), refs, pulls));
        assertSetAside("pr:owner/repo#103", Optional.empty());

        // Merged, one while marked and one while held: they are finished, not kept for tomorrow.
        assertSetAside("pr:owner/repo#101", Optional.of(AgendaDay.Mark.LESS));
        assertSetAside("pr:owner/repo#34", Optional.of(AgendaDay.Mark.TOMORROW));
        merged(101);
        merged(34);
        assertSetAside("pr:owner/repo#101", Optional.empty());
        assertSetAside("pr:owner/repo#34", Optional.empty());

        // The next day makes a new list, where yesterday's marks and holds have ended.
        when(cachedPulls.findById(anyLong())).thenReturn(Optional.empty());
        now.set(LocalDate.ofInstant(MORNING, ZONE).plusDays(1).atTime(9, 0).atZone(ZONE).toInstant());
        assertSetAside("pr:owner/repo#101", Optional.empty());
        agenda.today(Optional.empty());
        assertSetAside("pr:owner/repo#101", Optional.empty());
        assertSetAside("pr:owner/repo#34", Optional.empty());
    }

    /** The only mark, if any, that counts as already there. */
    private void assertSetAside(String ref, Optional<AgendaDay.Mark> mark)
    {
        for (AgendaDay.Mark each : AgendaDay.Mark.values()) {
            assertThat(agenda.setAside(ref, each)).as("%s %s", ref, each).isEqualTo(mark.equals(Optional.of(each)));
        }
    }

    private void merged(long number)
    {
        when(cachedPulls.findIdByRepoAndNumber("owner/repo", (int) number)).thenReturn(Optional.of(number));
        when(cachedPulls.findById(number)).thenReturn(Optional.of(new PullRequest(number, "owner/repo", (int) number, "Merged", "riley",
                "https://github.com/owner/repo/pull/" + number, MORNING, MORNING, PullRequest.Origin.OTHER, ImmutableList.of(), ImmutableMap.of(), false, null, null, null,
                ImmutableList.of(), PullRequestDetail.CiStatus.PASSING, 150, 50, 2, "merged", null, MORNING.plusSeconds(60), true, "clean", MORNING, "evict", null, MORNING,
                null, null)));
    }

    @Test
    void aWorkspaceHomeSeesOnlyItsOwnPicks()
    {
        assertThat(agenda.today(Optional.of("ws1")).items()).extracting(AgendaView.Item::ref).containsExactly("pr:owner/repo#101", "pr:owner/repo#103");
        assertThat(agenda.today(Optional.of("ws2")).items()).isEmpty();
    }

    @Test
    void aStartPickStartsItsItemOnceADay()
    {
        agenda.today(Optional.empty());
        assertThat(store.find(LocalDate.ofInstant(MORNING, ZONE)).orElseThrow().items()).extracting(item -> item.ref()).doesNotContain("work:w22");
        ItemTaskStarter.Start start = new ItemTaskStarter.Start("ws1", "Develop this work item", Optional.empty(), Optional.empty(), Optional.of("w22"));
        ItemTaskStarter.Started started = new ItemTaskStarter.Started(mock(AgentTask.class, withSettings().mockMaker(MockMakers.INLINE)), true, "Claude Sonnet",
                DevelopmentAutomation.DEFAULT);
        when(starts.item("work:w22")).thenReturn(start);
        when(starts.start(eq(start), eq(Optional.empty()), any(), anyString())).thenReturn(Optional.of(started));
        assertThatThrownBy(() -> agenda.start("work:w22")).isInstanceOf(IllegalArgumentException.class).hasMessage("That item is not on today's list or in the queue");
        assertThatThrownBy(() -> agenda.start("pr:owner/repo#101")).isInstanceOf(IllegalArgumentException.class).hasMessage("That pick does not start work");

        store.save(store.find(LocalDate.ofInstant(MORNING, ZONE)).orElseThrow().filled(MORNING, ImmutableSet.of(),
                ImmutableList.of(new AgendaItem("work:w22", AgendaItem.Reason.UNFINISHED, AgendaItem.Action.START, "Expose snapshot id", "Next in Snapshot metadata",
                        Optional.empty(), Optional.of("ws1"),
                        AgendaTarget.of(AgendaTarget.Kind.WORK, "ws1", "w22"), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                        Optional.empty(), Optional.empty())), Optional.empty()));
        agenda.start("work:w22");
        agenda.start("work:w22");

        // A pick starts one task a day: a click repeated after an unknown outcome names the same task.
        ArgumentCaptor<TaskId> ids = ArgumentCaptor.forClass(TaskId.class);
        ArgumentCaptor<String> keys = ArgumentCaptor.forClass(String.class);
        verify(starts, times(2)).start(eq(start), eq(Optional.empty()), ids.capture(), keys.capture());
        assertThat(ids.getAllValues()).containsOnly(ids.getValue());
        assertThat(keys.getAllValues()).containsOnly("agenda:" + ids.getValue().value());
        when(starts.start(eq(start), eq(Optional.empty()), any(), anyString())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> agenda.start("work:w22")).isInstanceOf(ResponseStatusException.class).hasMessageContaining("isn't ready");
    }

    @Test
    void anIssueAssignedToTheUserStartsFromTheQueue()
    {
        assigned.add(new Ask(ISSUE, "assigned_issue", "Cache tag lookups per connection", Optional.of("sam"), false, Optional.of(MORNING.minus(Duration.ofDays(1))),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()));
        assertThat(agenda.today(Optional.empty()).items()).extracting(AgendaView.Item::ref).doesNotContain(ISSUE);
        ItemTaskStarter.Start start = new ItemTaskStarter.Start("ws1", "Develop this issue", Optional.empty(), Optional.empty(), Optional.empty());
        when(starts.item(ISSUE)).thenReturn(start);
        when(starts.start(eq(start), eq(Optional.empty()), any(), anyString())).thenReturn(Optional.of(new ItemTaskStarter.Started(
                mock(AgentTask.class, withSettings().mockMaker(MockMakers.INLINE)), true, "Claude Sonnet", DevelopmentAutomation.DEFAULT)));

        agenda.start(ISSUE);
        ItemTaskStarter.Choice choice = mock(ItemTaskStarter.Choice.class, withSettings().mockMaker(MockMakers.INLINE));
        agenda.start(ISSUE, Optional.of(choice), false, Optional.of("Keep the old cache keys working"));

        ArgumentCaptor<TaskId> id = ArgumentCaptor.forClass(TaskId.class);
        verify(starts).start(eq(start), eq(Optional.empty()), id.capture(), anyString());
        verify(starts).startConfigured(ISSUE, choice, id.getValue(), "agenda:" + id.getValue().value(), Optional.of("Keep the old cache keys working"));
    }

    @Test
    void updatesOfferSettingsOnlyForIssuesAndTickets()
    {
        agenda.today(Optional.empty());
        ItemTaskStarter.Choice choice = mock(ItemTaskStarter.Choice.class, withSettings().mockMaker(MockMakers.INLINE));
        assertThatThrownBy(() -> agenda.start("work:w22", Optional.of(choice), true, Optional.empty())).hasMessageContaining("Only an issue or ticket");
        assertThatThrownBy(() -> agenda.start("jira:cloud:1", Optional.of(choice), false, Optional.empty())).hasMessageContaining("not on today's list");
        agenda.start("jira:cloud:1", Optional.of(choice), true, Optional.empty());
        verify(starts).startConfigured(eq("jira:cloud:1"), eq(choice), any(), anyString(), eq(Optional.empty()));
    }

    /** riley's re-review, the user's approved change in another repository, and three pull requests in plugin/storage nobody asked about. */
    private static AgendaSnapshot snapshot()
    {
        Instant now = MORNING;
        Map<String, RefInfo> refs = new LinkedHashMap<>();
        refs.put("pr:owner/repo#34", new RefInfo(Optional.of(now.minus(Duration.ofDays(2))), Optional.of("ws1"), AgendaTarget.pull(34, "owner/repo", 34, Optional.of("ws1"))));
        refs.put("pr:owner/gateway#612", new RefInfo(Optional.of(now.minus(Duration.ofDays(1))), Optional.of("ws2"),
                AgendaTarget.pull(612, "owner/gateway", 612, Optional.of("ws2"))));
        List<Ask> asks = ImmutableList.of(new Ask("pr:owner/repo#34", "re_review", "Evict stale snapshot entries", Optional.of("riley"), false,
                Optional.of(now.minus(Duration.ofDays(2))), Optional.of(200), Optional.empty(), Optional.of(3), Optional.empty()));
        List<Mine> mine = ImmutableList.of(new Mine("pr:owner/gateway#612", "Route reads by client tags", false,
                new AgendaSnapshot.Review(Optional.of("approved"), ImmutableList.of("sam"), ImmutableList.of(), false), Optional.of("passing"), ImmutableList.of(),
                Optional.of(true), false, false, Optional.empty(), Optional.empty(), 30, Optional.empty()));
        List<Other> others = ImmutableList.of(
                new Other("pr:owner/repo#101", AgendaTarget.pull(101, "owner/repo", 101, Optional.of("ws1")), "Parallelize manifest reads", Optional.of("riley"), Optional.of(120),
                        Optional.of(now.minus(Duration.ofDays(5))), ImmutableList.of()),
                new Other("pr:owner/repo#103", AgendaTarget.pull(103, "owner/repo", 103, Optional.of("ws1")), "Bound the catalog cache by bytes", Optional.of("sam"),
                        Optional.of(60), Optional.of(now.minus(Duration.ofDays(5))), ImmutableList.of()),
                new Other("pr:owner/repo#104", AgendaTarget.pull(104, "owner/repo", 104, Optional.of("ws1")), "Reuse readers across splits", Optional.of("alex"),
                        Optional.of(80), Optional.of(now.minus(Duration.ofDays(5))), ImmutableList.of()));
        AgendaSnapshot.Overview overview = new AgendaSnapshot.Overview("2026-11-13", "FRIDAY", now.minus(Duration.ofDays(3)), new AgendaSnapshot.Counts(0, 1, 0, 1, 0),
                ImmutableList.of(), Optional.empty());
        return new AgendaSnapshot(overview, ImmutableList.of(), mine, ImmutableList.of(), asks, ImmutableList.of(), ImmutableList.of(), others, refs);
    }

    private static final class MemoryStore
            implements AgendaStore
    {
        private final Map<LocalDate, AgendaDay> days = new HashMap<>();

        @Override
        public synchronized Optional<AgendaDay> find(LocalDate day)
        {
            return Optional.ofNullable(days.get(day));
        }

        @Override
        public synchronized List<AgendaDay> recent(int limit)
        {
            return days.values().stream().sorted(Comparator.comparing(AgendaDay::day).reversed()).limit(limit).collect(toImmutableList());
        }

        @Override
        public synchronized void save(AgendaDay day)
        {
            days.put(day.day(), day);
        }

        @Override
        public synchronized void deleteBefore(LocalDate day)
        {
            days.keySet().removeIf(value -> value.isBefore(day));
        }
    }
}
