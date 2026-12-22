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
import { badgeCount } from '@shifting/ui/displayText';
import type { ReactNode } from 'react';

/** A working name: its words say what runs, so it carries no decoration of its own. */
export function WorkingLabel({ text, className = '' }: { text: string; className?: string }) {
  return <span className={`app-sidebar__label is-working${className === '' ? '' : ` ${className}`}`}>{text}</span>;
}

export type NavRowProps = {
  label: string;
  icon: ReactNode;
  active: boolean;
  disabled?: boolean;
  title?: string;
  badge?: { count: number; label: string };
  /** A short fact at the row's end, such as a time. */
  meta?: string;
  onClick: () => void;
};

/** Every row of the column's places and of settings' nav, so they share size and markup. */
export function NavRow({ label, icon, active, disabled, title, badge, meta, onClick }: NavRowProps) {
  return (
    <button
      type="button"
      className={`app-sidebar__item${active ? ' is-active' : ''}`}
      aria-label={badge !== undefined ? `${label}, ${badge.label}` : label}
      aria-current={active ? 'page' : undefined}
      title={title ?? label}
      disabled={disabled}
      onClick={onClick}
    >
      <span aria-hidden="true">{icon}</span>
      <span className="app-sidebar__label">{label}</span>
      {meta !== undefined && <span className="app-sidebar__meta" aria-hidden="true">{meta}</span>}
      {badge !== undefined && <span className="app-sidebar__badge" aria-hidden="true">{badgeCount(badge.count)}</span>}
    </button>
  );
}
