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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.RefInfo;
import io.github.shiftinglabs.shifting.core.domain.AgendaCalendar;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** One Friday's snapshot, shaped like the design's sample day. */
public final class AgendaFixtures
{
    public static final Instant SINCE = Instant.parse("2026-10-15T01:02:00Z");
    public static final Instant NOW = Instant.parse("2026-10-16T01:02:00Z");

    private AgendaFixtures() {}

    public static ObjectMapper mapper()
    {
        // As Spring Boot configures the backend's mapper: ISO dates, Optional unwrapped.
        return new ObjectMapper().registerModule(new Jdk8Module()).registerModule(new JavaTimeModule()).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    /** An open pull request of leo-brandt's, opened six days before {@link #NOW}, which the user never reviewed. */
    static PullRequest pullRequest(long id, String repo, int number)
    {
        return new PullRequest(id, repo, number, "PR " + number, "leo-brandt", "https://github.com/" + repo + "/pull/" + number, NOW.minus(Duration.ofDays(6)), NOW,
                PullRequest.Origin.OTHER, ImmutableList.of(), ImmutableMap.of(), false, null, null, null, ImmutableList.of(), PullRequestDetail.CiStatus.PASSING, 10, 2, 0,
                "open", null, null, true, "clean", NOW, "branch", null, NOW, null, null);
    }

    public static AgendaSnapshot friday(int changes)
    {
        Map<String, RefInfo> refs = new LinkedHashMap<>();
        ImmutableList.Builder<AgendaSnapshot.Change> changeEntries = ImmutableList.builder();
        for (int index = 0; index < changes; index++) {
            String ref = "pr:owner/repository#" + (31000 + index);
            refs.put(ref, pull(31000 + index));
            changeEntries.add(new AgendaSnapshot.Change(ref, "Change " + index, ImmutableList.of("1 new reply"), Optional.empty(), NOW.minusSeconds(index)));
        }
        refs.put("pr:owner/repository#31402", pull(31402));
        refs.put("pr:owner/repository#31377", pull(31377));
        refs.put("pr:owner/gateway#612", new RefInfo(Optional.of(NOW), Optional.empty(), AgendaTarget.pull(1, "owner/gateway", 612, Optional.empty())));
        refs.put("task:t1", new RefInfo(Optional.of(NOW.minusSeconds(3600)), Optional.of("ws1"), AgendaTarget.of(AgendaTarget.Kind.TASK, "ws1", "t1")));
        refs.put("work:w19", new RefInfo(Optional.of(NOW), Optional.of("ws1"), AgendaTarget.of(AgendaTarget.Kind.WORK, "ws1", "w19")));
        refs.put("work:w22", new RefInfo(Optional.of(NOW.minusSeconds(32400)), Optional.of("ws1"), AgendaTarget.of(AgendaTarget.Kind.WORK, "ws1", "w22"),
                Optional.of("Warehouse write path · 3/6")));
        refs.put("epic:E1", new RefInfo(Optional.of(NOW), Optional.of("ws1"), AgendaTarget.issue("owner/repository", 30001, "ws1")));
        refs.put("pr:owner/repository#31390", pull(31390));
        refs.put("pr:unserved/repo#1", pull(1));
        List<AgendaSnapshot.Mine> mine = ImmutableList.of(new AgendaSnapshot.Mine("pr:owner/gateway#612", "Route by client tags", false,
                new AgendaSnapshot.Review(Optional.of("approved"), ImmutableList.of("finn-ep"), ImmutableList.of(), false), Optional.of("passing"), ImmutableList.of(),
                Optional.of(true), false, false, Optional.of(NOW.minusSeconds(172800)), Optional.empty(), 120, Optional.empty()));
        List<AgendaSnapshot.Task> tasks = ImmutableList.of(new AgendaSnapshot.Task("task:t1", "development", "Retry Warehouse commit on conflict", "waiting_on_you",
                Optional.of("question"), Optional.of("Exponential backoff or a fixed delay?"), Optional.empty(), Optional.of(NOW.minusSeconds(3600)),
                Optional.of("pr:owner/repository#31402"), Optional.of("work:w19"), Optional.of(new AgendaSnapshot.Findings(3, 2, Optional.of("high")))));
        List<AgendaSnapshot.Ask> asks = ImmutableList.of(new AgendaSnapshot.Ask("pr:owner/repository#31377", "review_requested", "Add Warehouse metadata cache",
                Optional.of("marlo-t"), true, Optional.of(NOW.minusSeconds(259200)), Optional.of(134), Optional.of("passing"), Optional.empty(), Optional.empty()));
        List<AgendaSnapshot.EpicEntry> epics = ImmutableList.of(new AgendaSnapshot.EpicEntry("epic:E1", "Warehouse write path", 3, 6, 1, 2, 0,
                ImmutableList.of(), ImmutableList.of(new AgendaSnapshot.Ready("work:w22", "Expose snapshot id in metadata", "NORMAL", 2))));
        List<AgendaSnapshot.HistoryDay> history = ImmutableList.of(new AgendaSnapshot.HistoryDay("2026-10-15",
                ImmutableList.of(new AgendaSnapshot.HistoryItem("pr:owner/repository#31377", "review", "open"))));
        List<AgendaSnapshot.Other> others = ImmutableList.of(new AgendaSnapshot.Other("pr:owner/repository#31500", AgendaTarget.pull(7, "owner/repository", 31500,
                Optional.of("ws1")), "Cache tag lookups per connection", Optional.of("sam"), Optional.of(40), Optional.of(NOW), ImmutableList.of()));
        AgendaSnapshot.Overview overview = new AgendaSnapshot.Overview("2026-10-16", "FRIDAY", SINCE,
                new AgendaSnapshot.Counts(changes, mine.size(), tasks.size(), asks.size(), epics.size()), ImmutableList.of(),
                Optional.of(AgendaSnapshot.Calendar.of(AgendaCalendar.of("off"))));
        return new AgendaSnapshot(overview, changeEntries.build(), mine, tasks, asks, epics, history, others, refs);
    }

    private static RefInfo pull(int number)
    {
        return new RefInfo(Optional.of(NOW), Optional.of("ws1"), AgendaTarget.pull(1, "owner/repository", number, Optional.of("ws1")));
    }
}
