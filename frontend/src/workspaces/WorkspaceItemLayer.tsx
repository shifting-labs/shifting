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
import { useContext, useEffect, useState } from 'react';
import AgentTaskScreen from '../agents/AgentTaskScreen';
import CherryPickTaskScreen from '../commits/CherryPickTaskScreen';
import TaskHeader from '../agents/TaskHeader';
import { zoomReference, type ZoomedReference } from '../githubReference';
import { PullRequestWorkspaceProvider } from '../pulls/PullRequestWorkspace';
import { settingsRoute } from '../settings/routes';
import type { WorkspaceDto } from '../types';
import { LocalWorkItems } from '../workitems/WorkItemsScreen';
import ReviewTaskScreen from '../agents/ReviewTaskScreen';
import { useZoom, ZoomActions, ZoomAsPage, ZoomScrim } from '../Zoom';
import { errorMessage } from '../errorMessage';

type Target = Extract<ZoomedReference, { kind: 'work' | 'task' | 'review' | 'cherry-pick' }>;

const NAMES: Record<Target['kind'], string> = { work: 'Local work item', task: 'Task', review: 'Review', 'cherry-pick': 'Cherry-pick' };

/** Workspace-owned details share the reference stack, leaving the Epic and any work item underneath intact. */
export default function WorkspaceItemLayer({ target, onClose }: { target: Target; onClose: () => void }) {
  const zoom = useZoom(onClose);
  const [workspace, setWorkspace] = useState<WorkspaceDto | null>(null);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    let active = true;
    void window.bridge.getWorkspace(target.workspaceId).then(value => { if (active) setWorkspace(value); })
      .catch(cause => { if (active) setError(errorMessage(cause)); });
    return () => { active = false; };
  }, [target.workspaceId]);
  const page = useContext(ZoomAsPage);
  // A task or review opened as the page shares its header with the pull request's page, which the window's Back leaves.
  const actions = page && (target.kind === 'task' || target.kind === 'review') ? undefined : <ZoomActions {...zoom} label={target.kind === 'work' ? 'work item' : NAMES[target.kind].toLowerCase()} className={target.kind === 'work' ? 'pull-detail__icon-action' : 'agt-headbtn'} />;
  const openPullRequest = (number: number) => {
    if (workspace !== null) zoomReference({ kind: 'pull', workspaceId: workspace.id, repo: `${workspace.monitoredOwner}/${workspace.monitoredRepo}`, number });
  };
  return <PullRequestWorkspaceProvider workspaceId={target.workspaceId} server={workspace?.hostingServer}
    repository={workspace === null ? undefined : `${workspace.monitoredOwner}/${workspace.monitoredRepo}`}>
    {!zoom.full && <ZoomScrim onClose={zoom.close} />}
    <section className={zoom.cardClass} role="dialog" data-navigation-layer aria-label={NAMES[target.kind]}>
      {workspace === null ? <>
        {target.kind !== 'work' ? <TaskHeader topbar={target.kind === 'task'} actions={actions} />
          : <header className="pull-detail__header"><div className="pull-detail__toolbar"><div className="pull-detail__header-actions">{actions}</div></div></header>}
        <div className="pull-detail__body" role={error === null ? 'status' : 'alert'}>{error ?? 'Loading…'}</div>
      </> : target.kind === 'work'
        ? <LocalWorkItems workspace={workspace} zoomedItemId={target.itemId} headerAction={actions} />
        : target.kind === 'review'
        ? <ReviewTaskScreen workspaceId={workspace.id} reviewId={target.reviewId} onBack={zoom.close} headerAction={actions} browserOpen={false} />
        : target.kind === 'cherry-pick'
        ? <CherryPickTaskScreen executionId={target.executionId} onBack={zoom.close} headerAction={actions} onOpenPullRequest={openPullRequest} />
        : <AgentTaskScreen workspaceId={workspace.id} taskId={target.taskId} workspace={workspace} headerAction={actions}
          onOpenSettings={() => { window.location.hash = settingsRoute('ws-agents', workspace.id); }} />}
    </section>
  </PullRequestWorkspaceProvider>;
}
