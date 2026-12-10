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
package io.github.shiftinglabs.shifting.app.companion;

import com.google.common.collect.ImmutableList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

import static java.util.Objects.requireNonNull;

/**
 * A reminder starts ringing because time passed, which no write announces; this looks every 15 seconds and, when the reminders ringing on
 * the phones changed, tells the phone transport to send its status, which carries them and their alerts.
 */
@Component
public class CompanionReminderBell
{
    private static final Logger log = LoggerFactory.getLogger(CompanionReminderBell.class);

    private final CompanionSnapshotService snapshots;
    private final CompanionChanges changes;
    private List<CompanionHttpContract.Ringing> rang = ImmutableList.of();

    public CompanionReminderBell(CompanionSnapshotService snapshots, CompanionChanges changes)
    {
        this.snapshots = requireNonNull(snapshots, "snapshots is null");
        this.changes = requireNonNull(changes, "changes is null");
    }

    @Scheduled(initialDelayString = "PT15S", fixedDelayString = "PT15S", scheduler = "backgroundJobScheduler")
    public void check()
    {
        try {
            look();
        }
        catch (RuntimeException failure) {
            log.warn("The ringing reminders could not be read", failure);
        }
    }

    void look()
    {
        List<CompanionHttpContract.Ringing> ringing = snapshots.ringing();
        if (!ringing.equals(rang)) {
            rang = ringing;
            changes.changed(CompanionChanges.Kind.TASKS);
        }
    }
}
