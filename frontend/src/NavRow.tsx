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
import { ChevronDown, ChevronRight } from 'lucide-react';
import { WorkingLabel } from './agents/RunningTasks';

export type NavRowProps = {
  label: string;
  icon: ReactNode;
  active: boolean;
  disabled?: boolean;
  /** Something running behind the row lights its name. */
  working?: boolean;
  title?: string;
  badge?: { count: number; label: string };
  /** A short fact at the row's end, such as a time. */
  meta?: string;
  /** A page inside a group, set in under the group's entry. */
  sub?: boolean;
  /** A group's own entry, which folds its pages. */
  expanded?: boolean;
  onClick: () => void;
};

/** Every left-nav row, in the sidebar and in the column beside it, so they share size and markup. */
export function NavRow({ label, icon, active, disabled, working, title, badge, meta, sub, expanded, onClick }: NavRowProps) {
  return (
    <button
      type="button"
      className={`app-sidebar__item${active ? ' is-active' : ''}${sub ? ' is-sub' : ''}`}
      aria-expanded={expanded}
      aria-label={badge !== undefined ? `${label}, ${badge.label}` : working ? `${label}, working` : label}
      aria-current={active ? 'page' : undefined}
      title={title ?? label}
      disabled={disabled}
      onClick={onClick}
    >
      <span aria-hidden="true">{icon}</span>
      {working ? <WorkingLabel text={label} /> : <span className="app-sidebar__label">{label}</span>}
      {meta !== undefined && <span className="app-sidebar__meta" aria-hidden="true">{meta}</span>}
      {badge !== undefined && <span className="app-sidebar__badge" aria-hidden="true">{badge.count}</span>}
      {expanded !== undefined && <span className="app-sidebar__fold" aria-hidden="true">{expanded ? <ChevronDown size={14} /> : <ChevronRight size={14} />}</span>}
    </button>
  );
}
