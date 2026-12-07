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
package io.github.shiftinglabs.shifting.app.notices;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.core.domain.AssistantReport;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestHomeNotices
{
    private static final Instant NOW = Instant.parse("2026-11-10T15:00:00Z");

    @Test
    void aClearedQuietNoticeComesBackOnceItInterrupts()
    {
        AppNoticeService notices = mock(AppNoticeService.class);
        InMemoryAppSettingsStore settings = new InMemoryAppSettingsStore();
        HomeNotices home = new HomeNotices(notices, settings, Clock.fixed(NOW, ZoneOffset.UTC));
        AppNotice quiet = notice("question:1", AppNotice.Kind.QUESTION, "task-1", NOW.minusSeconds(60), AssistantReport.Delivery.PASSIVE);
        when(notices.alerts()).thenReturn(ImmutableList.of(quiet));

        home.clear(quiet.id(), Optional.empty());
        assertThat(home.listed()).isEmpty();
        assertThat(home.clearedAt(ImmutableList.of(quiet))).isEqualTo(ImmutableMap.of("question:1", NOW));
        AppNotice interrupting = quiet.delivered(AssistantReport.Delivery.INTERRUPT, "It asks you.");
        when(notices.alerts()).thenReturn(ImmutableList.of(interrupting));
        assertThat(home.listed()).extracting(AppNotice::id).containsExactly("question:1");
        assertThat(home.clearedAt(ImmutableList.of(interrupting))).isEmpty();

        // A mark outlives its week only while its notice is listed.
        settings.put(HomeNotices.CLEARED + "finished:gone", Long.toString(NOW.minus(Duration.ofDays(9)).toEpochMilli()));
        settings.put(HomeNotices.CLEARED + "question:1", Long.toString(NOW.minus(Duration.ofDays(9)).toEpochMilli()));
        home.clear("needs:owner/repo#41", Optional.empty());
        assertThat(home.cleared()).containsExactlyInAnyOrder("passive:question:1", "question:1", "needs:owner/repo#41");
    }

    @Test
    void cardsA058PhoneClearedStayClearedUntilTheirWeekEnds()
    {
        AppNoticeService notices = mock(AppNoticeService.class);
        InMemoryAppSettingsStore settings = new InMemoryAppSettingsStore();
        HomeNotices home = new HomeNotices(notices, settings, Clock.fixed(NOW, ZoneOffset.UTC));
        when(notices.alerts()).thenReturn(ImmutableList.of());
        // What 0.5.8 saved: the time the phone cleared the card, then the lines it remembered about it.
        settings.put("companion.home.hidden:result:task-1", NOW.minus(Duration.ofDays(2)).toEpochMilli() + "\nSummary");
        settings.put("companion.home.hidden:notice:question:2", Long.toString(NOW.minus(Duration.ofDays(9)).toEpochMilli()));

        home.keepEarlierPhoneClears();

        assertThat(home.cleared()).containsExactlyInAnyOrder("result:task-1", "notice:question:2");
        assertThat(settings.keys("companion.home.hidden:")).isEmpty();
        home.clear("needs:owner/repo#41", Optional.empty());
        assertThat(home.cleared()).containsExactlyInAnyOrder("result:task-1", "needs:owner/repo#41");
    }

    @Test
    void aTaskKeepsWhatWaitsOnTheUserUntilSomethingNewerDoesNot()
    {
        AppNotice approval = notice("approval:1", AppNotice.Kind.APPROVAL, "task-1", NOW.minusSeconds(300), AssistantReport.Delivery.INTERRUPT);
        AppNotice question = notice("question:1", AppNotice.Kind.QUESTION, "task-1", NOW.minusSeconds(200), AssistantReport.Delivery.INTERRUPT);
        AppNotice finished = notice("finished:1", AppNotice.Kind.TURN_FINISHED, "task-1", NOW.minusSeconds(100), AssistantReport.Delivery.ANNOUNCE);

        assertThat(HomeNotices.listed(ImmutableList.of(approval, question), ImmutableSet.of(), NOW)).containsExactly(approval, question);
        assertThat(HomeNotices.listed(ImmutableList.of(approval, question, finished), ImmutableSet.of(), NOW)).containsExactly(finished);
    }

    @Test
    void theNewestFiftyQuietNoticesStayBesideEverythingThatWaits()
    {
        List<AppNotice> quiet = IntStream.range(0, 55)
                .mapToObj(index -> notice("finished:" + index, AppNotice.Kind.TURN_FINISHED, "task-" + index, NOW.minusSeconds(index), AssistantReport.Delivery.ANNOUNCE))
                .collect(toImmutableList());
        AppNotice failure = notice("failure:1", AppNotice.Kind.FAILURE, "task-failed", NOW.minus(Duration.ofDays(3)), AssistantReport.Delivery.INTERRUPT);

        List<AppNotice> listed = HomeNotices.listed(ImmutableList.<AppNotice>builder().addAll(quiet).add(failure).build(), ImmutableSet.of(), NOW);
        assertThat(listed).hasSize(51).contains(failure).doesNotContain(quiet.get(50));
    }

    private static AppNotice notice(String id, AppNotice.Kind kind, String task, Instant at, AssistantReport.Delivery delivery)
    {
        return new AppNotice(id, kind, task, "workspace", Optional.empty(), Optional.empty(), "Reader", Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                "Delivered the reader", "owner/repo", "codex", Optional.empty(), at, Optional.empty()).delivered(delivery, "Test delivery.");
    }
}
