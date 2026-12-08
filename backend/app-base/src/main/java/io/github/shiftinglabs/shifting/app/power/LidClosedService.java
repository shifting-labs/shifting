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

import io.github.shiftinglabs.shifting.agent.core.impl.AgentRuntimeRegistry;
import io.github.shiftinglabs.shifting.app.power.LidClosedStatus.Stop;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;
import java.util.OptionalInt;

import static java.util.Objects.requireNonNull;

/**
 * Keeps this Mac running with the lid closed when the user chose so. macOS sleeps on a closed lid whatever an app
 * holds, so this turns sleep off system-wide ({@code pmset disablesleep}) through the rule the user allowed, and turns
 * it back on when the choice no longer asks for it, at 20% battery, when the Mac runs hot, and when the backend stops.
 */
@Service
public class LidClosedService
{
    static final String KEY = "app.lidClosed";
    private static final Logger log = LoggerFactory.getLogger(LidClosedService.class);
    // macOS reports a busy but healthy Mac at 2, which ProcessInfo calls "fair"; 3 and up is when it starts throttling.
    private static final int HOT_PRESSURE = 3;
    private static final int BATTERY_STOP = 20;
    // A gap above the stop, so a battery hovering at 20% doesn't switch sleep on and off.
    private static final int BATTERY_RESUME = 25;
    private static final Duration BATTERY_READ_EVERY = Duration.ofMinutes(1);

    private final AppSettingsStore store;
    private final AgentRuntimeRegistry runtimes;
    private final LidHost host;
    private final Clock clock;

    private boolean started;
    private boolean holding;
    private Stop stoppedBy = Stop.NONE;
    private Optional<Battery> battery = Optional.empty();
    private Instant batteryReadAt = Instant.MIN;

    public LidClosedService(AppSettingsStore store, AgentRuntimeRegistry runtimes, LidHost host, Clock clock)
    {
        this.store = requireNonNull(store, "store is null");
        this.runtimes = requireNonNull(runtimes, "runtimes is null");
        this.host = requireNonNull(host, "host is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public LidClosed mode()
    {
        return store.get(KEY)
                .flatMap(saved -> Arrays.stream(LidClosed.values()).filter(mode -> mode.name().equals(saved)).findFirst())
                .orElse(LidClosed.SLEEP);
    }

    public synchronized LidClosedStatus status()
    {
        OptionalInt percent = stoppedBy == Stop.BATTERY ? battery.map(reading -> OptionalInt.of(reading.percent())).orElse(OptionalInt.empty()) : OptionalInt.empty();
        return new LidClosedStatus(mode(), host.permitted(), holding, stoppedBy, percent, runtimes.tasksWithRunningTurns().size());
    }

    public synchronized LidClosedStatus mode(LidClosed mode)
    {
        store.put(KEY, mode.name());
        follow();
        return status();
    }

    @Scheduled(initialDelayString = "PT5S", fixedDelayString = "PT5S", scheduler = "workflowScheduler")
    public synchronized void follow()
    {
        if (!started) {
            // A hold left by a backend that crashed is ours to keep or undo.
            holding = host.held();
            started = true;
        }
        if (!host.permitted()) {
            // Removing the rule already turned sleep back on as root; without it there is nothing to switch.
            forget();
            return;
        }
        LidClosed mode = mode();
        boolean wanted = mode == LidClosed.STAY_AWAKE || mode == LidClosed.FINISH_TASKS && !runtimes.tasksWithRunningTurns().isEmpty();
        stoppedBy = wanted ? safety() : Stop.NONE;
        hold(wanted && stoppedBy == Stop.NONE);
    }

    @PreDestroy
    public synchronized void release()
    {
        if (holding && !host.disableSleep(false)) {
            // The watcher turns sleep back on once this process is gone.
            return;
        }
        holding = false;
        host.held(false);
        host.unwatch();
    }

    private Stop safety()
    {
        if (host.thermalPressure() >= HOT_PRESSURE) {
            return Stop.HEAT;
        }
        Instant now = clock.instant();
        if (!now.isBefore(batteryReadAt.plus(BATTERY_READ_EVERY))) {
            battery = host.battery();
            batteryReadAt = now;
        }
        int floor = stoppedBy == Stop.BATTERY ? BATTERY_RESUME : BATTERY_STOP;
        return battery.filter(reading -> reading.onBattery() && reading.percent() <= floor).isPresent() ? Stop.BATTERY : Stop.NONE;
    }

    private void hold(boolean wanted)
    {
        if (wanted == holding) {
            if (holding) {
                host.watch();
            }
            return;
        }
        if (!host.disableSleep(wanted)) {
            log.warn("Could not turn sleep {}; trying again shortly", wanted ? "off" : "on");
            return;
        }
        holding = wanted;
        host.held(wanted);
        if (wanted) {
            host.watch();
        }
        else {
            host.unwatch();
        }
    }

    private void forget()
    {
        if (holding) {
            holding = false;
            host.held(false);
            host.unwatch();
        }
        stoppedBy = Stop.NONE;
    }
}
