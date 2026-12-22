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
package io.github.shiftinglabs.shifting.app.home;

import io.github.shiftinglabs.shifting.core.domain.HomeDecision;
import io.github.shiftinglabs.shifting.core.store.HomeDecisionStore;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

import static java.util.Objects.requireNonNull;

/** The decisions made on Home in the last day, on this Mac and its phones, which both Finished tabs list. */
@Service
public class HomeDecisions
{
    public static final Duration KEPT = Duration.ofHours(24);

    private final HomeDecisionStore store;
    private final Clock clock;

    public HomeDecisions(HomeDecisionStore store, Clock clock)
    {
        this.store = requireNonNull(store, "store is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** Keeps a decision for a day; older ones go on the way. */
    public void record(HomeDecision decision)
    {
        requireNonNull(decision, "decision is null");
        store.deleteBefore(clock.instant().minus(KEPT));
        store.save(decision);
    }

    /** Takes back what was kept about a decision, once it no longer stands. */
    public void forget(String id)
    {
        store.delete(id);
    }

    /** The last day's decisions, newest first. */
    public List<HomeDecision> recent()
    {
        return store.listAfter(clock.instant().minus(KEPT));
    }
}
