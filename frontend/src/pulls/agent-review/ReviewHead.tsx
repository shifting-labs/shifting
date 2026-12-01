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
import { Button } from '@shifting/ui/slate';
import { Activity, Check, ChevronDown, Link2, MessageSquare, MoreHorizontal, type LucideIcon } from 'lucide-react';
import type { ReactNode } from 'react';
import { LocalNote, MenuButton, SEVERITIES, SeverityTile, Tile, type Severity, type TileTone } from './parts';

/** What the review is doing, as a tile and two words; a null icon is a spinner. */
export type ReviewHeadState = { tone: TileTone; icon: LucideIcon | null; label: string; sub: string; title: string };

/** The one action that fits the state; `busy` marks it while its own request is awaited. */
export type ReviewHeadAction = { label: string; icon: LucideIcon; title?: string; disabled?: boolean; busy?: boolean; onClick: () => void };

/** A review round in the picker, oldest first. */
export type ReviewHeadRound = { id: string; headSha: string; when: string; count: number };

export type ReviewPanel = 'ask' | 'activity' | 'evidence';

export function StateTile({ state, size }: { state: ReviewHeadState; size?: 'sm' }) {
  return <Tile tone={state.tone} size={size} title={size === undefined ? undefined : [state.label, state.sub].filter(Boolean).join(' ')}>
    {state.icon === null ? <span className="agr-spinner" aria-hidden="true" /> : <state.icon size={size === 'sm' ? 10 : 12} strokeWidth={1.75} aria-hidden="true" />}
  </Tile>;
}

/** Severity counts that filter the findings; zeros are hidden. */
export function SeverityCounts({ counts, selected, onSelect }: {
  counts: Record<Severity, number>; selected: Severity | null; onSelect: (severity: Severity | null) => void;
}) {
  return <>{SEVERITIES.map(severity => counts[severity] === 0 ? null : <button key={severity} type="button" className="sm-cnt" aria-pressed={selected === severity}
    title={`${counts[severity]} ${severity} · open. ${selected === severity ? 'Click to show every severity.' : 'Click to show only these.'}`}
    onClick={() => onSelect(selected === severity ? null : severity)}>
    <SeverityTile severity={severity} title="" />{counts[severity]}
  </button>)}</>;
}

/**
 * The review's head: its state and the one action that fits it, then what it found and the panels that open below.
 * It stays above the review column's scroll.
 */
export default function ReviewHead({ state, primary, rounds, round, onRound, total, counts, severity, onSeverity, provisional, panel, onPanel, activityNote, evidence, asked, canAsk, menu, onMenuOpen }: {
  state: ReviewHeadState;
  primary: ReviewHeadAction | null;
  rounds: ReviewHeadRound[];
  /** The round shown, by id; 'all' for every round. */
  round: string;
  /** Picks 'all', a round's id, or 'last' to follow the newest round. */
  onRound: (round: string) => void;
  /** Findings across every round. */
  total: number;
  counts: Record<Severity, number>;
  severity: Severity | null;
  onSeverity: (severity: Severity | null) => void;
  /** Findings that can still change because the review runs. */
  provisional: number;
  panel: ReviewPanel | null;
  onPanel: (panel: ReviewPanel) => void;
  /** Why Activity wants a look: coverage is incomplete, or a check could not be made. */
  activityNote: string | null;
  evidence: number;
  asked: number;
  canAsk: boolean;
  /** The More menu's items; null when the review offers none. */
  menu: ((close: () => void) => ReactNode) | null;
  onMenuOpen?: () => void;
}) {
  const shown = rounds.findIndex(item => item.id === round);
  return <header className="rh">
    <div className="rh__row">
      <span className="rh__state" title={state.title}>
        <StateTile state={state} />
        <span className="sm-ell">{state.label}</span>{state.sub !== '' && <span className="sm-dim sm-small sm-ell">{state.sub}</span>}
      </span>
      {rounds.length > 1 && <MenuButton left width={300} title="Findings belong to the round that found them"
        button={{ className: 'rh__round', content: <>{shown < 0 ? 'All rounds' : `Round ${shown + 1}`}<ChevronDown size={12} strokeWidth={1.5} aria-hidden="true" /></> }}>
        {close => {
          const item = (id: string, label: string, sha: string, meta: string, current: boolean) => <button key={id} type="button" role="menuitemradio" aria-checked={current}
            className="sm-menu__i" onClick={() => { close(); onRound(id); }}>
            <span className="sm-menu__check">{current && <Check size={14} strokeWidth={1.5} aria-hidden="true" />}</span>
            <span>{label}</span><span className="sm-mono sm-dim">{sha}</span><span className="sm-menu__meta">{meta}</span>
          </button>;
          return <>
            {item('all', 'All rounds', '', String(total), shown < 0)}
            <div className="sm-menu__sep" />
            {rounds.map((entry, index) => item(index === rounds.length - 1 ? 'last' : entry.id, `Round ${index + 1}`, entry.headSha.slice(0, 7),
              `${entry.when} · ${entry.count}`, index === shown)).reverse()}
          </>;
        }}
      </MenuButton>}
      <span className="sm-gap" />
      <LocalNote />
      {primary !== null && <Button variant="outline" size="xs" type="button" className="sm-btn" title={primary.title} disabled={primary.disabled} aria-busy={primary.busy} onClick={primary.onClick}>
        <primary.icon size={12} strokeWidth={1.5} aria-hidden="true" />{primary.label}
      </Button>}
      {menu !== null && <MenuButton width={280} label="More review actions" title="More" onOpen={onMenuOpen}
        button={{ className: 'sm-ib', content: <MoreHorizontal size={14} strokeWidth={1.5} aria-hidden="true" /> }}>{menu}</MenuButton>}
    </div>
    <div className="rh__row">
      <SeverityCounts counts={counts} selected={severity} onSelect={onSeverity} />
      {provisional > 0 && <span className="rh__prov" title="Provisional until the review finishes">{provisional} provisional</span>}
      <span className="sm-gap" />
      <button type="button" className={`sm-ib${panel === 'activity' ? ' is-on' : ''}`} aria-label="Activity" aria-pressed={panel === 'activity'}
        title={activityNote === null ? 'Activity' : `Activity · ${activityNote}`} onClick={() => onPanel('activity')}>
        <Activity size={14} strokeWidth={1.5} aria-hidden="true" />{activityNote !== null && <span className="sm-ib__dot" />}
      </button>
      {evidence > 0 && <button type="button" className={`sm-ibc${panel === 'evidence' ? ' is-on' : ''}`} aria-pressed={panel === 'evidence'}
        title={`Evidence · ${evidence} ${evidence === 1 ? 'reference' : 'references'}`} onClick={() => onPanel('evidence')}>
        <Link2 size={14} strokeWidth={1.5} aria-hidden="true" />{evidence}
      </button>}
      <button type="button" className={`sm-ibc${panel === 'ask' ? ' is-on' : ''}`} aria-label="Ask the reviewer" aria-pressed={panel === 'ask'} disabled={!canAsk && asked === 0}
        title={canAsk || asked > 0 ? 'Ask the reviewer about the whole review' : 'Ask once the review has run'} onClick={() => onPanel('ask')}>
        <MessageSquare size={14} strokeWidth={1.5} aria-hidden="true" />{asked > 0 && asked}
      </button>
    </div>
  </header>;
}
