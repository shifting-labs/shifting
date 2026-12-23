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

import { SettingsRow } from '@shifting/ui/settings';
import { Button } from '@shifting/ui/slate';
import { CircleAlert, Cloud, Laptop, Monitor, Smartphone } from 'lucide-react';
import type { ReactNode } from 'react';
import type { RemoteComparison, RemoteDeviceKind } from '../contracts';

/** The settings cards' small parts, for a server of your own and for the one anyone may sign up to. */
export const icon = { size: 16, strokeWidth: 1.7, 'aria-hidden': true } as const;

/** What a server knows of whoever is on it. */
export const SEEN = 'Your email, your GitHub username, your devices’ names, which devices talk, when, and how big each message is. It can’t read them, except your chats with people, if you turn chat on.';

export function Tile({ tone, spin, children }: { tone?: 'good' | 'warning' | 'bad'; spin?: boolean; children: ReactNode }) {
  return <span className={`setw-tile${tone === undefined ? '' : ` is-${tone}`}`} aria-hidden="true">
    {spin === true ? <span className="sh-spinner is-spinning">{children}</span> : children}
  </span>;
}

/** A row led by a tile: the server, a device or a person. Devices under a person sit indented. */
export function TileRow({ tile, title, sub, live, indent, children }: {
  tile: ReactNode; title: ReactNode; sub: ReactNode; live?: boolean; indent?: boolean; children?: ReactNode;
}) {
  return <div className={`setw-row${indent === true ? ' remote-indent' : ''}`}>
    {tile}
    <div className="setw-row-main">
      <div className="setw-row-title">{title}</div>
      <div className="setw-row-sub" role={live === true ? 'status' : undefined}>{sub}</div>
    </div>
    {children !== undefined && <div className="setw-row-controls">{children}</div>}
  </div>;
}

/** A labelled field, with what's wrong with it in place of the line under the label. */
export function FieldRow({ id, label, sub, note, children }: { id: string; label: string; sub: string; note: string | null; children: ReactNode }) {
  return <div className="setw-row">
    <div className="setw-row-main">
      <label className="setw-row-title" htmlFor={id}>{label}</label>
      {note === null ? <div className="setw-row-sub">{sub}</div> : <Note>{note}</Note>}
    </div>
    <div className="setw-row-controls">{children}</div>
  </div>;
}

type Press = { children: ReactNode; disabled?: boolean; onClick: () => void };

/** `label` tells it from others that read the same. */
export function Outline({ children, label, disabled, onClick }: Press & { label?: string }) {
  return <Button variant="outline" type="button" className="setw-btn" aria-label={label} disabled={disabled} onClick={onClick}>{children}</Button>;
}

export function Primary({ children, disabled, onClick }: Press) {
  return <Button type="button" className="setw-btn-primary" disabled={disabled} onClick={onClick}>{children}</Button>;
}

export function Danger({ children, disabled, onClick }: Press) {
  return <Button variant="destructive" type="button" className="setw-btn is-danger" disabled={disabled} onClick={onClick}>{children}</Button>;
}

export function Foot({ children }: { children: ReactNode }) {
  return <div className="setw-foot-row">{children}</div>;
}

export function Note({ children }: { children: ReactNode }) {
  return <div className="setw-row-sub setw-note is-bad"><CircleAlert size={14} aria-hidden="true" /><span>{children}</span></div>;
}

export function Section({ children }: { children: ReactNode }) {
  return <div className="setw-section"><span className="setw-section-title">{children}</span></div>;
}

/** A device's tile; a task host's is the cloud mark, a cloud on a filled tile, as everywhere the app names it. */
export function DeviceTile({ kind }: { kind: RemoteDeviceKind }) {
  if (kind === 'host') return <span className="cloud-mark is-32" aria-hidden="true"><Cloud size={16} /></span>;
  return <Tile>{kind === 'phone' ? <Smartphone {...icon} /> : kind === 'client' ? <Monitor {...icon} /> : <Laptop {...icon} />}</Tile>;
}

export function day(at: number): string {
  return new Date(at).toLocaleDateString('en-US', { month: 'short', day: 'numeric' });
}

/** "just now", "2 min ago", "3 h ago", then the day. */
export function ago(at: number, now: number): string {
  const minutes = Math.floor((now - at) / 60_000);
  if (minutes < 1) return 'just now';
  if (minutes < 60) return `${minutes} min ago`;
  if (minutes < 24 * 60) return `${Math.floor(minutes / 60)} h ago`;
  return day(at);
}

/** 482913 as 482 913, easier to read aloud. */
export function spaced(code: string): string {
  return `${code.slice(0, 3)} ${code.slice(3)}`;
}

/** "Studio Mac and Jane’s iPhone"; past three, the first two and how many more. */
export function listed(names: string[], type: 'conjunction' | 'disjunction'): string {
  return new Intl.ListFormat('en-GB', { type }).format(names.length > 3 ? [...names.slice(0, 2), `${names.length - 2} others`] : names);
}

/** While several devices compare with this Mac, each with its own digits: any one of them can let it in. */
export function SeveralDigits({ comparisons, busy, onConfirm }: { comparisons: RemoteComparison[]; busy: boolean; onConfirm: (digits: string) => void }) {
  const matching = comparisons.filter(one => one.confirmed).map(one => one.name);
  return <>
    {matching.length === 0
      ? <SettingsRow title="Which of these shows the same digits?" subtitle="Any one is enough. Choose They match beside it, then Approve there." />
      : <SettingsRow title={`Now choose Approve on ${listed(matching, 'disjunction')}`} subtitle="This page moves on by itself." />}
    {comparisons.map(({ name, digits, confirmed }) => <SettingsRow key={`${name} ${digits}`} title={name}>
      <output aria-label={`Code for ${name}`} className="remote-code">{spaced(digits)}</output>
      {!confirmed && <Outline label={`They match on ${name}`} disabled={busy} onClick={() => onConfirm(digits)}>They match</Outline>}
    </SettingsRow>)}
  </>;
}
