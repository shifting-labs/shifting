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
import { useEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { Check, ChevronRight, CircleHelp, Compass, EyeOff, Pin, RotateCcw, Sparkles, ThumbsDown, TriangleAlert, Undo2, X } from 'lucide-react';
import { IconButton } from '../cards/Card';
import { errorMessage } from '../errorMessage';
import { areaFolder, shortKey } from './today';
import type { PickReason, PicksDto } from '../types';
import { REASONS, ReasonTile } from './PickParts';

/**
 * The points a pick earns from facts, as the backend's rules give them; the largest one is its why line. People's asks and the user's
 * own pull requests wait in Decide's queue instead, so they earn none.
 */
const POINTS: [fact: string, points: string][] = [
  ['The next ready item of an Epic', '30'],
  ['A small change linked to your work', '30'],
  ['In one of your areas, more for the busiest', '20–40'],
  ['You kept it for today', '+40'],
  ['Finishing it unblocks more of its Epic', '+10'],
  ['New since you last looked', '+10'],
  ['In an area you pinned', '+10'],
  ['Your area is growing', '+5'],
  ['Small, on a day with under two free hours', '+5'],
  ['Shown before, with nothing new', '−15 a day'],
  ['Less like this in its area, in the last 14 days', '−20'],
];

/**
 * "How picks are chosen": the three reasons in plain words and the points behind them, then what the user can change: pin or mute an
 * area, take back a "less like this", turn personal picks off, or forget all of it. A sheet over the Assistant panel; elsewhere over the
 * window.
 */
export default function PicksSheet({ onClose, onChanged }: { onClose: () => void; onChanged: () => void }) {
  const anchor = useRef<HTMLSpanElement>(null);
  const dialog = useRef<HTMLDivElement>(null);
  const [host, setHost] = useState<HTMLElement | null>(null);
  const [picks, setPicks] = useState<PicksDto | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [reset, setReset] = useState<'idle' | 'asking' | 'done'>('idle');

  useEffect(() => {
    setHost(anchor.current?.closest<HTMLElement>('.assistant-float') ?? document.body);
  }, []);
  useEffect(() => {
    let live = true;
    window.bridge.getPicks().then(value => { if (live) setPicks(value); }).catch((failure: unknown) => { if (live) setError(errorMessage(failure)); });
    return () => { live = false; };
  }, []);
  useEffect(() => { dialog.current?.focus(); }, [host]);

  const change = (action: () => Promise<PicksDto>) => {
    setError(null);
    action().then(value => { setPicks(value); onChanged(); }).catch((failure: unknown) => setError(errorMessage(failure)));
  };
  const save = (next: Pick<PicksDto, 'personalized'> & { pinned: string[]; muted: string[] }) =>
    change(() => window.bridge.savePicks(next.pinned, next.muted, next.personalized));
  const pinned = picks?.areas.filter(area => area.pinned).map(area => area.key) ?? [];
  const muted = picks?.areas.filter(area => area.muted).map(area => area.key) ?? [];
  const toggle = (list: string[], key: string) => list.includes(key) ? list.filter(each => each !== key) : [...list, key];

  const sheet = (
    <div className={`picks-sheet${host === document.body ? ' is-window' : ''}`}
      onKeyDown={event => {
        if (event.key !== 'Escape') return;
        // Esc closes the sheet first, and only then the panel under it.
        event.preventDefault();
        event.stopPropagation();
        onClose();
      }}>
      <button type="button" className="picks-sheet__backdrop" tabIndex={-1} aria-label="Close" onClick={onClose} />
      <div ref={dialog} role="dialog" aria-label="How picks are chosen" tabIndex={-1} className="picks-sheet__panel">
        <div className="picks-sheet__head">
          <CircleHelp size={15} aria-hidden="true" />
          <span className="picks-sheet__title">How picks are chosen</span>
          <span className="assistant-spacer" />
          <IconButton label="Close" title="Close (Esc)" onClick={onClose}><X size={14} aria-hidden="true" /></IconButton>
        </div>
        {error !== null && <div className="picks-sheet__error" role="alert"><TriangleAlert size={13} aria-hidden="true" />{error}</div>}
        <div className="picks-sheet__group">
          <span className="picks-sheet__name">Three reasons · up to 5 open at once</span>
          {/* What asks something of the user waits in Decide, so no pick is asked of the user any more. */}
          {(Object.keys(REASONS) as PickReason[]).filter(reason => reason !== 'asked').map(reason => {
            const off = picks !== null && !picks.personalized && (reason === 'focus' || reason === 'explore');
            return (
              <div key={reason} className={`picks-sheet__reason${off ? ' is-off' : ''}`} title={REASONS[reason].tip}>
                <ReasonTile reason={reason} size={24} />
                <span className="picks-sheet__reason-label">{REASONS[reason].label}</span>
                <span className="picks-sheet__reason-phrase">{REASONS[reason].phrase}</span>
                {off && <span className="picks-sheet__off">Off</span>}
              </div>
            );
          })}
        </div>
        <details className="picks-sheet__group picks-sheet__points">
          <summary className="picks-sheet__name"><ChevronRight size={12} aria-hidden="true" />Points · a pick shows from 30</summary>
          {POINTS.map(([fact, points]) => (
            <div key={fact} className="picks-sheet__point">
              <span className="picks-sheet__point-fact">{fact}</span>
              <span className="picks-sheet__point-value">{points}</span>
            </div>
          ))}
        </details>
        {picks !== null && picks.areas.length > 0 && (
          <div className="picks-sheet__group">
            <span className="picks-sheet__name">Areas</span>
            {picks.areas.map(area => (
              <div key={area.key} className="picks-sheet__area">
                <span className="picks-sheet__area-path" title={area.name === null ? area.key : `${area.name} · ${area.key}`}>{area.folder}</span>
                <button type="button" className="picks-sheet__chip" aria-pressed={area.pinned}
                  title={area.pinned ? `Pinned: picks favor ${area.folder}. Click to unpin.` : `Pin ${area.folder}: picks favor it`}
                  onClick={() => save({ pinned: toggle(pinned, area.key), muted, personalized: picks.personalized })}>
                  <Pin size={12} aria-hidden="true" />Pin
                </button>
                <button type="button" className="picks-sheet__chip" aria-pressed={area.muted}
                  title={area.muted ? `Muted: no Focus or Explore picks from ${area.folder}. Click to unmute.` : `Mute ${area.folder}: no Focus or Explore picks from it`}
                  onClick={() => save({ pinned, muted: toggle(muted, area.key), personalized: picks.personalized })}>
                  <EyeOff size={12} aria-hidden="true" />Mute
                </button>
              </div>
            ))}
          </div>
        )}
        <div className="picks-sheet__group">
          <span className="picks-sheet__name">Less like this</span>
          {picks !== null && picks.less.length === 0 && picks.resting.length === 0 && <span className="picks-sheet__none">None marked</span>}
          {picks?.less.map(less => (
            <div key={less.ref} className="picks-sheet__less" title={`${less.ref.replace(/^pr:/, '')} · ${less.title}`}>
              <ThumbsDown size={13} aria-hidden="true" />
              <span className="picks-sheet__less-title">{less.title}</span>
              <span className="picks-sheet__less-key">{shortKey(less.ref)}</span>
              <button type="button" className="assistant-text-button" onClick={() => change(() => window.bridge.undoLess(less.ref))}>
                <Undo2 size={12} aria-hidden="true" />Undo
              </button>
            </div>
          ))}
          {picks?.resting.map(area => (
            <div key={area} className="picks-sheet__less"
              title={`No Explore picks in ${areaFolder(area)} for now: two there were left unfinished in the last 14 days. Reset clears it.`}>
              <Compass size={13} aria-hidden="true" />
              <span className="picks-sheet__less-title">Explore resting in {areaFolder(area)}</span>
            </div>
          ))}
        </div>
        <div className="picks-sheet__group is-settings">
          <div className="picks-sheet__setting" title="Off: picks come only from Asked and Unfinished, not from your areas. Your work is still recorded for Lately and Growth.">
            <Sparkles size={14} aria-hidden="true" />
            <span className="picks-sheet__setting-name">Personalized picks</span>
            <button type="button" role="switch" aria-checked={picks?.personalized ?? true} aria-label="Personalized picks" className="picks-sheet__switch"
              disabled={picks === null} onClick={() => picks !== null && save({ pinned, muted, personalized: !picks.personalized })}>
              <span aria-hidden="true" />
            </button>
          </div>
          {reset === 'idle' && (
            <div className="picks-sheet__setting">
              <RotateCcw size={14} aria-hidden="true" />
              <span className="picks-sheet__setting-name">What was learned</span>
              <Button variant="outline" size="sm" type="button" className="assistant-button is-danger text-destructive" title="Forget pins, mutes, Less like this and skipped explore picks. Your recorded work stays."
                onClick={() => setReset('asking')}>Reset</Button>
            </div>
          )}
          {reset === 'asking' && (
            <div className="picks-sheet__setting is-asking" role="group" aria-label="Reset what was learned?">
              <TriangleAlert size={13} aria-hidden="true" />
              <span className="picks-sheet__setting-name">Forget pins, mutes and marks?</span>
              <Button size="sm" type="button" className="assistant-button is-primary" onClick={() => { setReset('done'); change(() => window.bridge.resetPicks()); }}>Reset</Button>
              <Button variant="outline" size="sm" type="button" className="assistant-button" onClick={() => setReset('idle')}>Cancel</Button>
            </div>
          )}
          {reset === 'done' && (
            <div className="picks-sheet__setting is-done"><Check size={14} aria-hidden="true" /><span className="picks-sheet__setting-name">Reset · picks start fresh</span></div>
          )}
        </div>
      </div>
    </div>
  );
  return <><span ref={anchor} hidden />{host !== null && createPortal(sheet, host)}</>;
}
