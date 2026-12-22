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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.git.CommitHistoryRef;
import io.github.shiftinglabs.shifting.app.git.CommitHistoryRef.Source;
import io.github.shiftinglabs.shifting.app.git.CommitHistoryService;
import io.github.shiftinglabs.shifting.app.service.settings.AppSettingsService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceSummary;
import io.github.shiftinglabs.shifting.core.domain.CommitRefreshStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static java.util.Objects.requireNonNull;

/** Refreshes due commit snapshots through the same service used by manual refresh. */
@Component
public class CommitHistorySyncJob
{
    private static final Logger log = LoggerFactory.getLogger(CommitHistorySyncJob.class);
    // Each refresh runs several git commands and a fetch per remote; the Commits tab keeps its Refresh button for newer history.
    private static final Duration FRESHNESS = Duration.ofMinutes(15);

    private final WorkspaceRepositoryService repositories;
    private final CommitHistoryService commits;
    private final AppSettingsService appSettings;
    private final Clock clock;

    public CommitHistorySyncJob(WorkspaceRepositoryService repositories, CommitHistoryService commits, AppSettingsService appSettings, Clock clock)
    {
        this.repositories = requireNonNull(repositories, "repositories is null");
        this.commits = requireNonNull(commits, "commits is null");
        this.appSettings = requireNonNull(appSettings, "appSettings is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    @Scheduled(fixedDelay = 60_000, scheduler = "commitHistoryScheduler")
    public void tick()
    {
        // Startup and manual refreshes are never paused; only the periodic tick is.
        if (appSettings.inQuietHours()) {
            return;
        }
        refreshDue();
    }

    void refreshDue()
    {
        Instant staleBefore = clock.instant().minus(FRESHNESS);
        for (WorkspaceSummary workspace : repositories.listWorkspaces()) {
            try {
                CommitRefreshStatus status = commits.getRefreshStatus(workspace.id());
                if (!due(status, staleBefore)) {
                    continue;
                }
                commits.refreshIfDue(workspace.id(), refs(workspace), staleBefore);
            }
            catch (RuntimeException failure) {
                log.warn("Could not refresh commits for workspace {}: {}", workspace.id(), failure.getMessage());
            }
        }
    }

    private static boolean due(CommitRefreshStatus status, Instant staleBefore)
    {
        boolean successStale = status.lastSucceededAt().map(value -> value.isBefore(staleBefore)).orElse(true);
        boolean attemptStale = status.lastAttemptAt().map(value -> value.isBefore(staleBefore)).orElse(true);
        return successStale && attemptStale;
    }

    private static List<CommitHistoryRef> refs(WorkspaceSummary workspace)
    {
        List<CommitHistoryRef> refs = new ArrayList<>();
        refs.add(new CommitHistoryRef(Source.WORKSPACE, workspace.defaultBranch()));
        if (workspace.upstreamRepositoryId() != null) {
            refs.add(new CommitHistoryRef(Source.UPSTREAM, requireNonNull(workspace.upstreamDefaultBranch(), "linked upstream default branch is null")));
        }
        return ImmutableList.copyOf(refs);
    }
}
