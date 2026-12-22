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
import { useCallback, useRef, useState, type ReactNode } from 'react';
import { ChevronDown, X } from 'lucide-react';
import { MenuItem, Popover } from '@shifting/jira/renderer';
import { shortDate } from '@shifting/ui/displayText';
import { DayField } from '../calendar/DayTimeFields';
import { isoDay, shiftDay } from '../recent/model';
import { repoName, type WorkGroup, type WorkRow } from './work';
import type { GroupView } from './WorkRows';

const DATES = [
  { days: 0, label: 'Today' },
  { days: 7, label: 'Past week' },
  { days: 30, label: 'Past month' },
  { days: 90, label: 'Past 3 months' },
];

/** What the list is narrowed to besides a status: `days` back from today, or the days `from` and `to`, each empty when open. */
export type Narrow = { repo: string; days: number | null; from: string; to: string };
const ANY_TIME = { days: null, from: '', to: '' };
export const EVERYTHING: Narrow = { repo: '', ...ANY_TIME };

/** Whether something last changed on `at` is in the days picked, both ends included. */
export function changedWithin(at: string, { days, from, to }: Narrow, now = new Date()): boolean {
  const day = isoDay(new Date(at));
  const since = days === null ? from : shiftDay(isoDay(now), -days);
  return day >= since && (to === '' || day <= to);
}

function dateText({ days, from, to }: Narrow): string | null {
  if (days !== null) return DATES.find(each => each.days === days)?.label ?? null;
  if (from !== '' && to !== '') return from === to ? shortDate(from) : `${shortDate(from)} to ${shortDate(to)}`;
  return from !== '' ? `Since ${shortDate(from)}` : to !== '' ? `Until ${shortDate(to)}` : null;
}

/** One filter: a button that says what is picked, with ✕ to take it back, over its choices. It looks as the Jira tab's own menus beside it do. */
function FilterMenu({ name, any, value, onClear, children }: { name: string; any: string; value: string | null; onClear: () => void; children: (close: () => void) => ReactNode }) {
  const [open, setOpen] = useState(false);
  const button = useRef<HTMLButtonElement>(null);
  const close = useCallback(() => { setOpen(false); button.current?.focus(); }, []);
  return (
    <div className="jira-anchor">
      <button ref={button} type="button" className={`jira-chip-button${value === null ? '' : ' is-on'}`} aria-label={`${name}: ${value ?? any}`} aria-haspopup="dialog" aria-expanded={open} onClick={() => setOpen(now => !now)}>
        <span className="jira-chip-button__value">{value ?? any}</span>{value === null && <ChevronDown size={14} aria-hidden="true" />}</button>
      {value !== null && <button type="button" className="mw-filter__off" aria-label={any} title={any} onClick={() => { onClear(); close(); }}><X size={14} aria-hidden="true" /></button>}
      {open && <Popover label={name} className="mw-filter__menu" onClose={close}>{children(close)}</Popover>}
    </div>
  );
}

/** Where work stands, with how much of it there is; a status with nothing is left out. */
export function StatusFilter({ groups, rows, only, onOnly }: { groups: GroupView[]; rows: WorkRow[]; only: WorkGroup | null; onOnly: (group: WorkGroup | null) => void }) {
  const counted = groups.map(group => ({ ...group, count: rows.filter(row => row.group === group.id).length }));
  return (
    <FilterMenu name="Status" any="Any status" value={groups.find(group => group.id === only)?.name ?? null} onClear={() => onOnly(null)}>
      {close => <>
        <MenuItem selected={only === null} onPick={() => { onOnly(null); close(); }}>Any status</MenuItem>
        {counted.filter(({ id, count }) => count > 0 || id === only).map(({ id, name, mark, count }) => (
          <MenuItem key={id} selected={id === only} onPick={() => { onOnly(id); close(); }}>{mark}<span>{name}</span>{id !== only && <small>{count}</small>}</MenuItem>
        ))}
      </>}
    </FilterMenu>
  );
}

export function DateFilter({ narrow, onNarrow }: { narrow: Narrow; onNarrow: (next: Narrow) => void }) {
  const day = (id: string, label: string, end: 'from' | 'to') => (
    <div><label htmlFor={id}>{label}</label><DayField id={id} value={narrow[end]} onChange={value => onNarrow({ ...narrow, days: null, [end]: value })} /></div>
  );
  return (
    <FilterMenu name="Last changed" any="Any time" value={dateText(narrow)} onClear={() => onNarrow({ ...narrow, ...ANY_TIME })}>
      {close => <>
        <div className="jira-menu__title">Last changed</div>
        {[{ days: null, label: 'Any time' }, ...DATES].map(({ days, label }) => (
          <MenuItem key={label} selected={narrow.days === days && (days !== null || dateText(narrow) === null)} onPick={() => { onNarrow({ ...narrow, ...ANY_TIME, days }); close(); }}>{label}</MenuItem>
        ))}
        <div className="mw-filter__days">{day('mw-from', 'From', 'from')}{day('mw-to', 'To', 'to')}</div>
      </>}
    </FilterMenu>
  );
}

export function RepositoryFilter({ rows, narrow, onNarrow }: { rows: WorkRow[]; narrow: Narrow; onNarrow: (next: Narrow) => void }) {
  const repos = [...new Set(rows.flatMap(row => row.item.repos))].sort();
  return (
    <FilterMenu name="Repository" any="All repositories" value={narrow.repo === '' ? null : repoName(narrow.repo)} onClear={() => onNarrow({ ...narrow, repo: '' })}>
      {close => ['', ...repos].map(repo => (
        <MenuItem key={repo} selected={repo === narrow.repo} onPick={() => { onNarrow({ ...narrow, repo }); close(); }}><span className="mw-cut">{repo === '' ? 'All repositories' : repo}</span></MenuItem>
      ))}
    </FilterMenu>
  );
}
