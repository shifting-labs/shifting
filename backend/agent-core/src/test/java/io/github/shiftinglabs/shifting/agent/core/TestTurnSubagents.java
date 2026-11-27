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
package io.github.shiftinglabs.shifting.agent.core;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.codej.AgentEvent;
import io.github.shiftinglabs.codej.Source;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestTurnSubagents
{
    private static final Instant NOW = Instant.parse("2026-08-16T00:00:00Z");
    private static final Source CHILD = new Source(Optional.of("child"), Optional.empty(), Optional.of("Reviewer"));

    @Test
    void keepsReportedLifecycleAndRequiresAnExplicitStartToResumeAChild()
    {
        TurnSubagents started = TurnSubagents.empty().observe(event(CHILD, AgentEvent.Activity.STARTED), NOW);
        assertThat(started.children()).singleElement().satisfies(child -> {
            assertThat(child.id()).isEqualTo("child");
            assertThat(child.state()).isEqualTo(TurnSubagents.State.RUNNING);
            assertThat(child.observedAt()).isEqualTo(NOW);
        });
        assertThat(started.observe(event(CHILD, AgentEvent.Activity.PROGRESS), NOW.plusSeconds(1))).isSameAs(started);
        TurnSubagents completed = started.observe(event(CHILD, AgentEvent.Activity.COMPLETED), NOW.plusSeconds(2));
        assertThat(completed.observe(event(CHILD, AgentEvent.Activity.PROGRESS), NOW.plusSeconds(3))).isSameAs(completed);
        TurnSubagents resumed = completed.observe(event(CHILD, AgentEvent.Activity.STARTED), NOW.plusSeconds(4));
        assertThat(resumed.children()).singleElement().satisfies(child -> assertThat(child.state()).isEqualTo(TurnSubagents.State.RUNNING));
        TurnSubagents failed = resumed.observe(event(CHILD, AgentEvent.Activity.FAILED), NOW.plusSeconds(5));
        assertThat(failed.finish(NOW.plusSeconds(6))).isEqualTo(failed);
        TurnSubagents stopped = resumed.observe(event(CHILD, AgentEvent.Activity.STOPPED), NOW.plusSeconds(5));
        assertThat(stopped.children()).singleElement().satisfies(child -> assertThat(child.state()).isEqualTo(TurnSubagents.State.STOPPED));
        assertThat(stopped.finish(NOW.plusSeconds(6))).isEqualTo(stopped);
        assertThat(resumed.finish(NOW.plusSeconds(6)).children()).singleElement().satisfies(child -> {
            assertThat(child.state()).isEqualTo(TurnSubagents.State.UNKNOWN);
            assertThat(child.observedAt()).isEqualTo(NOW.plusSeconds(6));
        });
    }

    @Test
    void excludesUnidentifiableOrContradictoryChildrenAndBoundsRowsAndUnicodeLabels()
    {
        TurnSubagents empty = TurnSubagents.empty();
        assertThat(empty.observe(event(Source.root(), AgentEvent.Activity.STARTED), NOW)).isSameAs(empty);
        for (Source source : ImmutableList.of(new Source(Optional.empty(), Optional.of("parent"), Optional.empty()),
                new Source(Optional.of("bad id"), Optional.empty(), Optional.empty()),
                new Source(Optional.of("child"), Optional.of("child"), Optional.empty()))) {
            TurnSubagents omitted = empty.observe(event(source, AgentEvent.Activity.STARTED), NOW);
            assertThat(omitted.children()).isEmpty();
            assertThat(omitted.truncated()).isTrue();
        }
        TurnSubagents snapshot = empty;
        for (int index = 0; index < 33; index++) {
            snapshot = snapshot.observe(event(new Source(Optional.of("child-" + index), Optional.empty(), Optional.of("🧭".repeat(501))), AgentEvent.Activity.STARTED), NOW);
        }
        assertThat(snapshot.children()).hasSize(32).allSatisfy(child -> assertThat(child.label()).isEqualTo("🧭".repeat(500)));
        assertThat(snapshot.truncated()).isTrue();
        Source changedParent = new Source(Optional.of("child-0"), Optional.of("another-parent"), Optional.empty());
        assertThat(snapshot.observe(event(changedParent, AgentEvent.Activity.FAILED), NOW.plusSeconds(1))).isSameAs(snapshot);
        TurnSubagents.Child first = snapshot.children().getFirst();
        assertThatThrownBy(() -> new TurnSubagents(ImmutableList.of(first, first), false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void neverMovesObservedTimeBackwardsOrInventsAnEndTime()
    {
        TurnSubagents started = TurnSubagents.empty().observe(event(CHILD, AgentEvent.Activity.PROGRESS), NOW);
        TurnSubagents completed = started.observe(event(CHILD, AgentEvent.Activity.COMPLETED), NOW.minusSeconds(1));
        assertThat(completed.children().getFirst().observedAt()).isEqualTo(NOW);
        assertThat(started.finish(NOW.minusSeconds(2)).children().getFirst().observedAt()).isEqualTo(NOW);
    }

    private static AgentEvent.Subagent event(Source source, AgentEvent.Activity activity)
    {
        return new AgentEvent.Subagent(source, activity);
    }
}
