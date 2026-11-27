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
package io.github.shiftinglabs.shifting.app.scheduler;

import io.github.shiftinglabs.shifting.app.repository.github.GitHubRateLimitException.Outcome;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRefreshService;
import io.github.shiftinglabs.shifting.app.service.settings.AppSettingsService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceMetadataService;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static io.github.shiftinglabs.shifting.app.repository.github.GitHubRateLimitException.refreshQuietly;
import static java.util.Objects.requireNonNull;

/** Periodically refreshes pull requests and checks repository metadata freshness outside quiet hours. */
@Component
public class PullRequestSyncJob
{
    private static final Logger log = LoggerFactory.getLogger(PullRequestSyncJob.class);
    /** Fast discovery has its own job; this wake checks only reconciliation and detail warming. */
    private static final long TICK_MILLIS = 60_000L;

    private final PullRequestRefreshService refreshService;
    private final WorkspaceMetadataService metadata;
    private final WorkspaceStore workspaces;
    private final CredentialService credentials;
    private final AppSettingsService appSettings;
    private final Clock clock;
    private final Pass dashboard = new Pass(Duration.ofMinutes(30));
    private final Pass workspaceScan = new Pass(Duration.ofMinutes(30));
    private final Pass warming = new Pass(Duration.ofMinutes(10));

    public PullRequestSyncJob(
            PullRequestRefreshService refreshService,
            WorkspaceMetadataService metadata,
            WorkspaceStore workspaces,
            CredentialService credentials,
            AppSettingsService appSettings,
            Clock clock)
    {
        this.refreshService = requireNonNull(refreshService, "refreshService is null");
        this.metadata = requireNonNull(metadata, "metadata is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.credentials = requireNonNull(credentials, "credentials is null");
        this.appSettings = requireNonNull(appSettings, "appSettings is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    @Scheduled(fixedDelay = TICK_MILLIS, scheduler = "repositorySyncScheduler")
    public void tick()
    {
        if (appSettings.inQuietHours()) {
            log.debug("Sync skipped: quiet hours");
            return;
        }
        Instant now = Instant.now(clock);
        boolean globalConfigured = credentials.isGitHubAccountConfigured();
        if (refreshService.hasDiscoveryAccounts() && dashboard.due(now)) {
            dashboard.ran(now, refreshQuietly(log, "Pull request refresh for global dashboard", refreshService::refreshScheduledDashboard));
        }
        if (workspaceScan.due(now)) {
            List<Workspace> watched = workspaces.findAll();
            Outcome outcome = Outcome.DONE;
            for (Workspace workspace : watched) {
                if (refreshQuietly(log, "Pull request refresh for " + workspace.monitoredRepository().fullName(),
                        () -> refreshService.refreshWorkspace(workspace.id())) == Outcome.FAILED) {
                    outcome = Outcome.FAILED;
                }
            }
            workspaceScan.ran(now, outcome);
            // Workspaces on the same hosting repository share its metadata.
            Set<Long> metadataRepositories = new HashSet<>();
            watched.stream()
                    .filter(workspace -> workspaces.findHostingRepositoryId(workspace.id()).filter(metadataRepositories::add).isPresent())
                    .forEach(workspace -> metadata.synchronize(workspace.id()));
        }
        if (globalConfigured && warming.due(now)) {
            warming.ran(now, refreshQuietly(log, "Pull request refresh for warm PR details",
                    () -> refreshService.warmRecentDetails(appSettings.preferences().prWarmCount())));
        }
    }

    /**
     * One periodic pass, due once its interval passed. A failed pass, often the network still waking with the Mac, is tried once
     * more after two minutes; a second failure in a row waits the full interval, so a repository that always fails cannot set the pace.
     */
    private static final class Pass
    {
        private static final Duration RETRY = Duration.ofMinutes(2);

        private final Duration interval;
        private Instant next = Instant.EPOCH;
        private boolean retrying;

        private Pass(Duration interval)
        {
            this.interval = requireNonNull(interval, "interval is null");
        }

        boolean due(Instant now)
        {
            return !now.isBefore(next);
        }

        void ran(Instant now, Outcome outcome)
        {
            retrying = outcome == Outcome.FAILED && !retrying;
            next = now.plus(retrying ? RETRY : interval);
        }
    }
}
