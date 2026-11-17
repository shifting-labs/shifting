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
package com.bytequay.app.activity;

import com.bytequay.app.config.WriteVersion;
import com.bytequay.core.domain.Activity;
import com.bytequay.core.domain.RecentItemType;
import com.bytequay.core.domain.RecentReason;
import com.bytequay.core.domain.RecentTouch;
import com.bytequay.core.store.ActivityStore;
import com.bytequay.core.store.RecentStore;
import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestActivityCollector
{
    private static final Instant NOW = Instant.parse("2026-11-17T09:00:00Z");

    @Test
    void keepsTheUsersInAppActionsForNinetyDaysAndRereadsOnlyAfterAChange()
    {
        RecentStore recent = mock(RecentStore.class);
        LocalDate today = LocalDate.ofInstant(NOW, ZoneId.systemDefault());
        RecentTouch approved = touch("pr:41", RecentItemType.PULL_REQUEST, today, RecentReason.APPROVED, 12, "owner/repo", "Fix the flaky test");
        RecentTouch prompted = touch("task:7f3c", RecentItemType.TASK, today, RecentReason.PROMPTED, null, null, "Add a cache");
        when(recent.findTouches(any(), any())).thenReturn(ImmutableList.of(approved, prompted));
        MemoryActivities activities = new MemoryActivities();
        Activity old = new Activity("touch:pr:9@2026-08-01:READ", NOW.minus(ActivityCollector.KEPT).minusSeconds(1), Activity.Verb.READ, Optional.empty(), "pr:9",
                "Old", ImmutableList.of());
        activities.saveAll(ImmutableList.of(old));
        ActivityCollector collector = new ActivityCollector(recent, activities, new WriteVersion(), Clock.fixed(NOW, ZoneOffset.UTC));

        collector.collect();
        collector.collect();

        assertThat(activities.since(Instant.EPOCH)).containsExactly(
                new Activity("touch:pr:41@" + today + ":APPROVED", NOW, Activity.Verb.APPROVED, Optional.of("owner/repo"), "owner/repo#12", "Fix the flaky test",
                        ImmutableList.of()),
                new Activity("touch:task:7f3c@" + today + ":PROMPTED", NOW, Activity.Verb.PROMPTED, Optional.empty(), "task:7f3c", "Add a cache", ImmutableList.of()));
        verify(recent, times(1)).findTouches(LocalDate.ofInstant(NOW.minus(ActivityCollector.KEPT), ZoneId.systemDefault()), today);
    }

    private static RecentTouch touch(String itemKey, RecentItemType type, LocalDate day, RecentReason reason, Integer number, String repo, String title)
    {
        return new RecentTouch(itemKey + "@" + day, type, itemKey, day, NOW, reason, 1, number, title, repo, null, null, false, null, null);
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
    }
}
