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
import { LoaderCircle } from 'lucide-react';
import { RowMenu, useRowMenu, type RowMenuItem } from './WorkRowMenu';

/** A working name: its words say what runs, so it carries no decoration of its own. */
export function WorkingLabel({ text, className = '' }: { text: string; className?: string }) {
  return <span className={`app-sidebar__label is-working${className === '' ? '' : ` ${className}`}`}>{text}</span>;
}

export type NavRowProps = {
  label: string;
  icon: ReactNode;
  active: boolean;
  disabled?: boolean;
  /** Something running behind the row lights its name. */
  working?: boolean;
  title?: string;
  /** Secondary text under the title in the work list. */
  detail?: string;
  badge?: { count: number; label: string };
  /** A short fact at the row's end, such as a time. */
  meta?: string;
  /** The work list's rows have a ⋯ menu, which right-click and Shift+F10 also open. */
  menu?: RowMenuItem[];
  onClick: () => void;
};

/** Every left-nav row, in the sidebar and in the column beside it, so they share size and markup. */
export function NavRow({ menu, ...props }: NavRowProps) {
  return menu === undefined ? <RowButton {...props} /> : <MenuRow {...props} menu={menu} />;
}

function MenuRow({ menu, ...props }: Omit<NavRowProps, 'menu'> & { menu: RowMenuItem[] }) {
  const { open, setOpen, rowProps } = useRowMenu();
  return <div className="nav-row" {...rowProps}>
    <RowButton {...props} />
    <RowMenu label={props.label} items={menu} open={open} onOpenChange={setOpen} />
  </div>;
}

function RowButton({ label, icon, active, disabled, working, title, detail, badge, meta, onClick }: Omit<NavRowProps, 'menu'>) {
  const name = working ? <WorkingLabel text={label} /> : <span className="app-sidebar__label">{label}</span>;
  return (
    <button
      type="button"
      className={`app-sidebar__item${active ? ' is-active' : ''}${detail ? ' has-detail' : ''}`}
      aria-label={badge !== undefined ? `${label}, ${badge.label}` : working ? `${label}, working` : label}
      aria-description={detail || undefined}
      aria-current={active ? 'page' : undefined}
      title={title ?? label}
      disabled={disabled}
      onClick={onClick}
    >
      <span aria-hidden="true">{icon}</span>
      {detail ? <span className="nav-row__body">{name}<span className="nav-row__detail">{detail}</span></span> : name}
      {working && <span className="sh-spinner is-spinning app-sidebar__working" aria-hidden="true"><LoaderCircle size={14} /></span>}
      {meta !== undefined && <span className="app-sidebar__meta" aria-hidden="true">{meta}</span>}
      {badge !== undefined && <span className="app-sidebar__badge" aria-hidden="true">{badge.count}</span>}
    </button>
  );
}
