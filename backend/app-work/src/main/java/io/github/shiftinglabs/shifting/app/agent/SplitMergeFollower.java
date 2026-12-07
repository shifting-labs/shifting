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
package io.github.shiftinglabs.shifting.app.agent;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.app.agent.RelatedWorkspaceWork.WaitEnd;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestDetailRefreshed;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRefreshService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestsRefreshed;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static java.util.Objects.requireNonNull;

/** Runs a task again once the pull request of the split task it waits for merges, and stops the wait when that pull request closes unmerged. */
@Component
public class SplitMergeFollower
{
    private static final Logger log = LoggerFactory.getLogger(SplitMergeFollower.class);

    private final WorkspaceStore workspaces;
    private final RelatedWorkspaceWork related;
    private final AgentTaskStore tasks;
    private final TaskPullRequestOwnership ownership;
    private final ObjectProvider<PullRequestRefreshService> refresh;
    private final Executor executor;

    @Autowired
    public SplitMergeFollower(WorkspaceStore workspaces, RelatedWorkspaceWork related, AgentTaskStore tasks, TaskPullRequestOwnership ownership,
            ObjectProvider<PullRequestRefreshService> refresh)
    {
        this(workspaces, related, tasks, ownership, refresh, Executors.newSingleThreadExecutor(Thread.ofVirtual().name("split-merge-", 0).factory()));
    }

    SplitMergeFollower(WorkspaceStore workspaces, RelatedWorkspaceWork related, AgentTaskStore tasks, TaskPullRequestOwnership ownership,
            ObjectProvider<PullRequestRefreshService> refresh, Executor executor)
    {
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.related = requireNonNull(related, "related is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.ownership = requireNonNull(ownership, "ownership is null");
        this.refresh = requireNonNull(refresh, "refresh is null");
        this.executor = requireNonNull(executor, "executor is null");
    }

    /** Merges that happened while Shifting was stopped. */
    @EventListener(ApplicationReadyEvent.class)
    public void restore()
    {
        executor.execute(this::check);
    }

    @EventListener
    public void detailRefreshed(PullRequestDetailRefreshed event)
    {
        executor.execute(this::check);
    }

    /** A list refresh says nothing about a pull request that left the open list, so each one waited on is read again. */
    @EventListener
    public void listsRefreshed(PullRequestsRefreshed event)
    {
        executor.execute(this::follow);
    }

    void follow()
    {
        for (Workspace workspace : workspaces.findAllRetained()) {
            for (RelatedWorkspaceWork.Link link : related.waiting(workspace.id())) {
                for (PullRequest pr : pullRequests(link)) {
                    if (TaskPullRequestOwnership.isOpen(pr)) {
                        try {
                            refresh.getObject().refreshDetail(pr.repo(), pr.number());
                        }
                        catch (RuntimeException failure) {
                            log.debug("Could not read {}#{} for the task waiting on it: {}", pr.repo(), pr.number(), failure.toString());
                        }
                    }
                }
            }
        }
        check();
    }

    void check()
    {
        for (Workspace workspace : workspaces.findAllRetained()) {
            for (RelatedWorkspaceWork.Link link : related.waiting(workspace.id())) {
                ended(pullRequests(link)).ifPresent(reason -> {
                    try {
                        related.endWait(workspace.id(), link.targetTaskId(), reason);
                    }
                    catch (RuntimeException failure) {
                        // A busy or briefly unavailable task is tried again on the next refresh.
                        log.info("Task {} keeps waiting on its split for now: {}", link.sourceTaskId(), failure.toString());
                    }
                });
            }
        }
    }

    private List<PullRequest> pullRequests(RelatedWorkspaceWork.Link link)
    {
        return tasks.find(TaskId.valueOf(link.targetTaskId())).map(ownership::pullRequests).orElse(ImmutableList.of());
    }

    private static Optional<WaitEnd> ended(List<PullRequest> owned)
    {
        if (owned.stream().anyMatch(pr -> "merged".equalsIgnoreCase(pr.state()))) {
            return Optional.of(WaitEnd.MERGED);
        }
        // A closed pull request can be reopened or replaced: the split has ended unmerged only when every one is closed.
        if (!owned.isEmpty() && owned.stream().allMatch(pr -> "closed".equalsIgnoreCase(pr.state()))) {
            return Optional.of(WaitEnd.CLOSED);
        }
        return Optional.empty();
    }

    @PreDestroy
    public void close()
    {
        if (executor instanceof ExecutorService service) {
            service.shutdownNow();
        }
    }
}
