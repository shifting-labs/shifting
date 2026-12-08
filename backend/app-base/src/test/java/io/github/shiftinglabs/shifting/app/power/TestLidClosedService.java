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
package io.github.shiftinglabs.shifting.app.power;

import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.impl.AgentRuntimeRegistry;
import io.github.shiftinglabs.shifting.agent.core.impl.RunningTurn;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.app.power.LidClosedStatus.Stop;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

final class TestLidClosedService
{
    private final InMemoryAppSettingsStore store = new InMemoryAppSettingsStore();
    private final AgentRuntimeRegistry runtimes = new AgentRuntimeRegistry(mock(AgentTaskStore.class), ignored -> {}, ignored -> false, true);
    private final FakeHost host = new FakeHost();
    private final MovingClock clock = new MovingClock();
    private final LidClosedService service = new LidClosedService(store, runtimes, host, clock);

    @Test
    void sleepIsTheDefaultAndNeverTouchesSleep()
    {
        host.permitted = true;
        service.follow();

        assertThat(service.mode()).isEqualTo(LidClosed.SLEEP);
        assertThat(host.switches).isEmpty();
        assertThat(service.status()).isEqualTo(new LidClosedStatus(LidClosed.SLEEP, true, false, Stop.NONE, OptionalInt.empty(), 0));
    }

    @Test
    void anUnreadableSavedModeReadsAsSleep()
    {
        store.put(LidClosedService.KEY, "NAP");

        assertThat(service.mode()).isEqualTo(LidClosed.SLEEP);
    }

    @Test
    void withoutThePermissionNothingIsSwitched()
    {
        service.mode(LidClosed.STAY_AWAKE);

        assertThat(host.switches).isEmpty();
        assertThat(service.status().holding()).isFalse();
        assertThat(service.status().permitted()).isFalse();
    }

    @Test
    void stayAwakeHoldsOnceUntilSleepIsChosen()
    {
        host.permitted = true;
        service.mode(LidClosed.STAY_AWAKE);
        service.follow();

        assertThat(host.switches).containsExactly(true);
        assertThat(host.held).isTrue();
        assertThat(host.watching).isTrue();
        assertThat(service.status().holding()).isTrue();

        service.mode(LidClosed.SLEEP);

        assertThat(host.switches).containsExactly(true, false);
        assertThat(host.held).isFalse();
        assertThat(host.watching).isFalse();
    }

    @Test
    void finishTasksHoldsOnlyWhileATurnRuns()
    {
        host.permitted = true;
        service.mode(LidClosed.FINISH_TASKS);
        assertThat(host.switches).isEmpty();

        TurnId turn = TurnId.random();
        RunningTurn running = mock(RunningTurn.class);
        runtimes.registerRunning(TaskId.random(), turn, running);
        service.follow();
        assertThat(service.status().runningTasks()).isEqualTo(1);
        assertThat(host.switches).containsExactly(true);

        runtimes.removeRunning(turn, running);
        service.follow();
        assertThat(host.switches).containsExactly(true, false);
    }

    @Test
    void lowBatteryStopsTheHoldUntilItIsWellAboveTheStop()
    {
        host.permitted = true;
        host.battery = Optional.of(new Battery(true, 21));
        service.mode(LidClosed.STAY_AWAKE);
        assertThat(host.switches).containsExactly(true);

        host.battery = Optional.of(new Battery(true, 20));
        service.follow();
        // The reading is a minute old only after a minute.
        assertThat(host.switches).containsExactly(true);
        clock.advance(Duration.ofMinutes(1));
        service.follow();
        assertThat(host.switches).containsExactly(true, false);
        assertThat(service.status()).isEqualTo(new LidClosedStatus(LidClosed.STAY_AWAKE, true, false, Stop.BATTERY, OptionalInt.of(20), 0));

        host.battery = Optional.of(new Battery(false, 23));
        clock.advance(Duration.ofMinutes(1));
        service.follow();
        assertThat(host.switches).containsExactly(true, false, true);

        host.battery = Optional.of(new Battery(true, 20));
        clock.advance(Duration.ofMinutes(1));
        service.follow();
        host.battery = Optional.of(new Battery(true, 25));
        clock.advance(Duration.ofMinutes(1));
        service.follow();
        assertThat(host.switches).containsExactly(true, false, true, false);
        host.battery = Optional.of(new Battery(true, 26));
        clock.advance(Duration.ofMinutes(1));
        service.follow();
        assertThat(host.switches).containsExactly(true, false, true, false, true);
        assertThat(host.batteryReads).isEqualTo(6);
    }

    @Test
    void throttlingHeatStopsTheHoldAndABusyMacKeepsIt()
    {
        host.permitted = true;
        host.thermalPressure = 2;
        service.mode(LidClosed.STAY_AWAKE);
        assertThat(host.switches).containsExactly(true);

        host.thermalPressure = 3;
        service.follow();
        assertThat(host.switches).containsExactly(true, false);
        assertThat(service.status().stoppedBy()).isEqualTo(Stop.HEAT);

        host.thermalPressure = 2;
        service.follow();
        assertThat(host.switches).containsExactly(true, false, true);
        assertThat(service.status().stoppedBy()).isEqualTo(Stop.NONE);
    }

    @Test
    void aHoldLeftByACrashedBackendIsUndoneWhenNothingAsksForIt()
    {
        host.permitted = true;
        host.held = true;
        service.follow();

        assertThat(host.switches).containsExactly(false);
        assertThat(host.held).isFalse();
    }

    @Test
    void aHoldLeftByACrashedBackendIsKeptAndWatchedWhenTheModeAsksForIt()
    {
        host.permitted = true;
        host.held = true;
        store.put(LidClosedService.KEY, LidClosed.STAY_AWAKE.name());
        service.follow();

        assertThat(host.switches).isEmpty();
        assertThat(host.watching).isTrue();
        assertThat(service.status().holding()).isTrue();
    }

    @Test
    void removingThePermissionForgetsTheHoldWithoutSwitching()
    {
        host.permitted = true;
        service.mode(LidClosed.STAY_AWAKE);
        host.permitted = false;
        service.follow();

        assertThat(host.switches).containsExactly(true);
        assertThat(host.held).isFalse();
        assertThat(host.watching).isFalse();
        assertThat(service.status().holding()).isFalse();
    }

    @Test
    void aFailedSwitchIsTriedAgainOnTheNextTick()
    {
        host.permitted = true;
        host.switchWorks = false;
        service.mode(LidClosed.STAY_AWAKE);
        assertThat(service.status().holding()).isFalse();

        host.switchWorks = true;
        service.follow();
        assertThat(service.status().holding()).isTrue();
        assertThat(host.switches).containsExactly(true, true);
    }

    @Test
    void stoppingTheBackendTurnsSleepBackOn()
    {
        host.permitted = true;
        service.mode(LidClosed.STAY_AWAKE);
        service.release();

        assertThat(host.switches).containsExactly(true, false);
        assertThat(host.held).isFalse();
        assertThat(host.watching).isFalse();
    }

    @Test
    void aFailedReleaseLeavesTheWatcherToTurnSleepBackOn()
    {
        host.permitted = true;
        service.mode(LidClosed.STAY_AWAKE);
        host.switchWorks = false;
        service.release();

        assertThat(host.held).isTrue();
        assertThat(host.watching).isTrue();
    }

    private static final class FakeHost
            implements LidHost
    {
        boolean permitted;
        boolean switchWorks = true;
        final List<Boolean> switches = new ArrayList<>();
        Optional<Battery> battery = Optional.empty();
        int batteryReads;
        int thermalPressure;
        boolean held;
        boolean watching;

        @Override
        public boolean permitted()
        {
            return permitted;
        }

        @Override
        public boolean disableSleep(boolean disabled)
        {
            switches.add(disabled);
            return switchWorks;
        }

        @Override
        public Optional<Battery> battery()
        {
            batteryReads++;
            return battery;
        }

        @Override
        public int thermalPressure()
        {
            return thermalPressure;
        }

        @Override
        public boolean held()
        {
            return held;
        }

        @Override
        public void held(boolean held)
        {
            this.held = held;
        }

        @Override
        public void watch()
        {
            watching = true;
        }

        @Override
        public void unwatch()
        {
            watching = false;
        }
    }

    private static final class MovingClock
            extends Clock
    {
        private Instant now = Instant.parse("2026-12-08T02:00:00Z");

        void advance(Duration duration)
        {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone()
        {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone)
        {
            return this;
        }

        @Override
        public Instant instant()
        {
            return now;
        }
    }
}
