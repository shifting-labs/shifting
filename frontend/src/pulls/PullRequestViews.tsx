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

/** The pull request's views as a row of buttons, with how much each holds. */
export default function PullRequestViews({ tab, changes, counts = {}, onTab, codeDisabled, end, children, label = 'Pull request views' }: {
  tab: HeaderTab | null;
  changes: 'changes' | 'files';
  counts?: { overview?: number; changes?: number };
  onTab: (tab: HeaderTab) => void;
  codeDisabled?: string;
  children?: ReactNode;
  /** At the row's end on every view, such as the lines added and removed. */
  end?: ReactNode;
  label?: string;
}) {
  const views: { key: HeaderTab; label: string; count?: number; title?: string; disabled?: string }[] = [
    { key: 'overview', label: 'Overview', count: counts.overview },
    { key: changes, label: 'Changes', count: counts.changes },
    { key: 'review', label: 'Summary' },
    { key: 'code', label: 'Code', title: 'Explore code in Tears of time', disabled: codeDisabled },
  ];
  const active = tab === 'files' || tab === 'changes' ? changes : tab;
  return <div className="pull-detail__views">
    <div className="pull-detail__tablist" role="tablist" aria-label={label} onKeyDown={moveTab}>
    {views.map(view => (
      <button key={view.key} type="button" role="tab" className="pull-detail__view"
        aria-selected={active === view.key} aria-label={view.label}
        aria-disabled={view.disabled !== undefined} title={view.disabled ?? view.title}
        tabIndex={active === view.key ? 0 : -1}
        onClick={view.disabled === undefined ? () => onTab(view.key) : undefined}>
        {view.label}{view.count !== undefined && view.count > 0 && <span className="work-count">{view.count}</span>}
      </button>
    ))}
    {children}
    </div>
    {end}
  </div>;
}

/** The Changes view's own tools, under the header. */
export function ChangesTools({ onToolbar, children }: { onToolbar?: (target: HTMLDivElement | null) => void; children?: ReactNode }) {
  return <div className="tb-subrow pull-detail__changes-tools">
    <div className="pull-detail__changes-toolbar" ref={onToolbar} />
    {children}
  </div>;
}
