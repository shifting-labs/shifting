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
import com.bytequay.core.domain.Gain;
import com.bytequay.core.domain.GainRecord;
import com.bytequay.core.store.ActivityStore;
import com.bytequay.core.store.GainStore;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestGainLog
{
    private static final Instant NOW = Instant.parse("2026-11-17T09:00:00Z");

    @Test
    void keepsEachGainWithTheAreaItStrengthenedMostOnceTheLedgerMoves()
    {
        Gain shipped = new Gain(Gain.Kind.SHIPPED, NOW, "owner/repo#12", "Expose snapshot id", Optional.of("owner/repo"), 7, Optional.empty());
        Gain learned = new Gain(Gain.Kind.LEARNED, NOW, "memory:m1", "Read snapshot ids from committed metadata", Optional.of("owner/repo"), 1, Optional.empty());
        Gain elsewhere = new Gain(Gain.Kind.CLOSED, NOW, "task:7f3c", "Add a cache", Optional.empty(), 1, Optional.empty());
        Gains gains = mock(Gains.class);
        when(gains.recent(any())).thenReturn(ImmutableList.of(shipped, learned, elsewhere));
        AreaProfiles profiles = mock(AreaProfiles.class);
        when(profiles.mainAreas(any())).thenReturn(ImmutableMap.of("owner/repo#12", "owner/repo:plugin/storage"));
        GainStore store = mock(GainStore.class);
        GainLog log = new GainLog(gains, profiles, mock(ActivityStore.class), store, new WriteVersion(), Clock.fixed(NOW, ZoneOffset.UTC));

        log.keep();
        log.keep();

        // A gain placed in no area counts for its repository; one that belongs to no repository has nothing to strengthen.
        verify(store, times(1)).saveAll(ImmutableList.of(new GainRecord("owner/repo:plugin/storage", shipped), new GainRecord("owner/repo", learned)));
    }
}
