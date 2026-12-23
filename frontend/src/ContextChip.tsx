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

import { CalendarDays, CircleDot, CodeXml, GitPullRequest, Mail, X } from 'lucide-react';
import type { ReactNode } from 'react';
import { SlackMark } from './slack/SlackMark';
import './css/context-chip.css';

/** What a message is about, shown in its composer as a chip; its words go in front of the message only when it is sent. */
export type About = { kind: 'mail' | 'event' | 'slack' | 'pull' | 'issue' | 'task'; name: string; detail: string; words: string };

/** The message to send: the chip's words, then what the user typed. */
export const withAbout = (about: About | null, typed: string): string => about === null ? typed : `${about.words}${typed}`;

/**
 * One thing a message goes with, inside its composer: its icon, its name and a quieter detail, with × to leave it out. With `onOpen`
 * the chip is a button that shows what it holds.
 */
export function ContextChip({ icon, name, detail, title, removeLabel, onRemove, onOpen, open }: {
  icon: ReactNode;
  name: string;
  detail?: string;
  title?: string;
  removeLabel?: string;
  onRemove?: () => void;
  onOpen?: () => void;
  open?: boolean;
}) {
  const label = <>
    {icon}
    <span className="ctx-chip__name">{name}</span>
    {detail !== undefined && detail !== '' && <span className="ctx-chip__detail">{detail}</span>}
  </>;
  return (
    <span className={`ctx-chip${open ? ' is-open' : ''}`} title={title}>
      {onOpen === undefined ? label : <button type="button" className="ctx-chip__open" aria-expanded={open} onClick={onOpen}>{label}</button>}
      {onRemove !== undefined && <button type="button" className="ctx-chip__x" aria-label={removeLabel} title={removeLabel} onClick={onRemove}>
        <X size={12} aria-hidden="true" /></button>}
    </span>
  );
}

const ICONS: Record<About['kind'], ReactNode> = {
  mail: <Mail size={14} aria-hidden="true" />,
  event: <CalendarDays size={14} aria-hidden="true" />,
  slack: <SlackMark size={14} />,
  pull: <GitPullRequest size={14} aria-hidden="true" />,
  issue: <CircleDot size={14} aria-hidden="true" />,
  task: <CodeXml size={14} aria-hidden="true" />,
};

/** The chip of what a message is about, in a row of its own above the words. */
export function AboutChip({ about, onRemove }: { about: About | null; onRemove: () => void }) {
  if (about === null) return null;
  return (
    <div className="ctx-chips">
      <ContextChip icon={ICONS[about.kind]} name={about.name} detail={about.detail} title={`${about.name} · ${about.detail}`} removeLabel={`Leave out ${about.name}`}
        onRemove={onRemove} />
    </div>
  );
}
