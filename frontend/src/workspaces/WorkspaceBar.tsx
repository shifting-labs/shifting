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
import StarButton from '../starred/StarButton';
import RepoAvatar from '../RepoAvatar';
import { useMemoryNeeds } from '../memory/needs';
import type { WorkspaceDto } from '../types';
import { workspaceHasReadableCode, type WorkspaceTab } from './model';

const TABS: Array<{ tab: WorkspaceTab; label: string }> = [
  { tab: 'home', label: 'Overview' },
  { tab: 'tasks', label: 'Tasks' },
  { tab: 'prs', label: 'Pull requests' },
  { tab: 'issues', label: 'Work items' },
  { tab: 'commits', label: 'Commits' },
  { tab: 'context', label: 'Memory' },
  { tab: 'artifacts', label: 'Artifacts' },
];

/** The workspace's name and its tabs, over every workspace page. */
export default function WorkspaceBar({ workspace, tab, relatedWorkspaceId, tasksWaiting, onSelectTab }: {
  workspace: WorkspaceDto;
  tab: WorkspaceTab;
  /** A related workspace's page shows under this one's name, so none of its tabs is current. */
  relatedWorkspaceId: string | null;
  tasksWaiting: number;
  onSelectTab: (tab: WorkspaceTab) => void;
}) {
  const memoryNeeds = useMemoryNeeds(workspace.id, tab) ?? 0;
  const count = (each: WorkspaceTab) => each === 'tasks' ? tasksWaiting : each === 'context' ? memoryNeeds : 0;
  const slash = workspace.name.lastIndexOf('/');
  return (
    <header className="ws-bar">
      <span className="ws-bar__name" title={workspace.localRepositoryPath}>
        <RepoAvatar github={workspace.hostingServer.provider !== 'GITLAB'} owner={workspace.monitoredOwner} repo={workspace.monitoredRepo} size={18} />
        <span>
          {slash > 0 && <span className="ws-bar__owner">{workspace.name.slice(0, slash + 1)}</span>}
          <span className="ws-bar__repo">{workspace.name.slice(slash + 1)}</span>
        </span>
      </span>
      <StarButton card={{ target: { kind: 'workspace', workspaceId: workspace.id }, title: workspace.name.slice(slash + 1), meta: `Workspace · ${workspace.monitoredOwner}` }} />
      <nav className="ws-bar__tabs" aria-label="Workspace navigation">
        {TABS.map(each => {
          const current = relatedWorkspaceId === null && (tab === each.tab || each.tab === 'issues' && tab === 'jira');
          const disabled = each.tab === 'commits' && !workspaceHasReadableCode(workspace);
          const waiting = count(each.tab);
          return (
            <button key={each.tab} type="button" className={`ws-bar__tab${current ? ' is-on' : ''}`}
              aria-current={current ? 'page' : undefined} disabled={disabled}
              aria-label={waiting > 0 ? `${each.label}, ${waiting} need you` : each.label}
              title={disabled ? 'Available after the repository is cloned.' : each.label}
              onClick={() => onSelectTab(each.tab)}>
              {each.label}
              {waiting > 0 && <span className="ws-bar__count" aria-hidden="true">{waiting}</span>}
            </button>
          );
        })}
      </nav>
    </header>
  );
}
