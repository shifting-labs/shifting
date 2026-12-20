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
import type { ReactNode } from 'react';
import { moveTab } from '../tabNavigation';

export type HeaderTab = 'overview' | 'files' | 'changes' | 'review' | 'code';

/** A linked pull request can be on screen while Changes still belongs to the task's worktree. */
export default function PullRequestViews({ tab, number, changes, onTab, codeDisabled, action, children, label = 'Pull request views' }: {
  tab: HeaderTab | null;
  number?: number;
  changes: 'changes' | 'files';
  onTab: (tab: HeaderTab) => void;
  codeDisabled?: string;
  children?: ReactNode;
  /** The one thing to do next, at the row's end on every view. */
  action?: ReactNode;
  label?: string;
}) {
  const views: { key: HeaderTab; label: string; name?: string; title?: string; disabled?: string }[] = [
    { key: 'overview', label: 'Pull request', name: number === undefined ? undefined : `Pull request #${number}` },
    { key: changes, label: 'Changes' },
    { key: 'review', label: 'Summary' },
    { key: 'code', label: 'Code', title: 'Explore code in Tears of time', disabled: codeDisabled },
  ];
  const active = tab === 'files' || tab === 'changes' ? changes : tab;
  return <div className="pull-detail__views">
    <div className="pull-detail__tablist" role="tablist" aria-label={label} onKeyDown={moveTab}>
    {views.map(view => (
      <button key={view.key} type="button" role="tab" className="pull-detail__view"
        aria-selected={active === view.key} aria-label={view.name ?? view.label}
        aria-disabled={view.disabled !== undefined} title={view.disabled ?? view.title}
        tabIndex={active === view.key ? 0 : -1}
        onClick={view.disabled === undefined ? () => onTab(view.key) : undefined}>
        {view.label}
      </button>
    ))}
    {children}
    </div>
    {action && <div className="pull-detail__next">{action}</div>}
  </div>;
}
