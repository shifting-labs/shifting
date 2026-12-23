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
import { useEffect, useRef, useState, type ReactNode } from 'react';
import { ChevronDown, Circle, CircleCheck, CircleDashed, CircleDot, CodeXml, GitMerge, GitPullRequest, GitPullRequestClosed, GitPullRequestDraft, Loader, Ticket,
  type LucideIcon } from 'lucide-react';
import { Button } from '@shifting/ui/slate';
import { relativeTime } from '@shifting/ui/relativeTime';
import Avatar from '../Avatar';
import { WORK_GROUPS, type WorkGroup, type WorkPr, type WorkRow } from './work';
import type { RowStep } from './workSteps';

/** One mark and one color for each group, wherever it shows. */
const GROUP_MARKS: Record<WorkGroup, [LucideIcon, string]> = {
  needs: [Circle, 'needs'], run: [Loader, 'run'], ready: [CircleCheck, 'open'], review: [GitPullRequest, 'open'], draft: [GitPullRequestDraft, 'draft'],
  nopr: [CircleDashed, 'quiet'], merged: [GitMerge, 'merged'], closed: [GitPullRequestClosed, 'closed'],
};

/** A group as a tab names it: tickets end in Done, whichever way their pull requests did. */
export type GroupView = { id: WorkGroup; name: string; mark: ReactNode };

export function Mark({ icon: Icon, tone, label }: { icon: LucideIcon; tone: string; label?: string }) {
  const icon = <Icon size={16} role={label === undefined ? undefined : 'img'} aria-label={label} aria-hidden={label === undefined || undefined} />;
  return <span className={`mw-mark is-${tone}`}>{tone === 'run' ? <span className="slate-spin">{icon}</span> : icon}</span>;
}

export const GROUPS: GroupView[] = WORK_GROUPS.map(({ id, name }) => ({ id, name, mark: <Mark icon={GROUP_MARKS[id][0]} tone={GROUP_MARKS[id][1]} /> }));
export const TICKET_GROUPS: GroupView[] = GROUPS.filter(group => group.id !== 'closed')
  .map(group => group.id === 'merged' ? { ...group, name: 'Done', mark: <Mark icon={CircleCheck} tone="merged" /> } : group);

export function PullMark({ state }: { state: WorkPr['state'] }) {
  if (state === 'merged') return <Mark icon={GitMerge} tone="merged" label="Merged pull request" />;
  if (state === 'closed') return <Mark icon={GitPullRequestClosed} tone="closed" label="Closed pull request" />;
  return state === 'draft' ? <Mark icon={GitPullRequestDraft} tone="draft" label="Draft pull request" /> : <Mark icon={GitPullRequest} tone="open" label="Open pull request" />;
}

export function RowMark({ row: { item, pr, byPull, group } }: { row: Pick<WorkRow, 'item' | 'pr' | 'byPull' | 'group'> }) {
  if (byPull && pr !== null) return <PullMark state={pr.state} />;
  if (item.source === 'jira') return <Mark icon={Ticket} tone="ticket" label="Jira ticket" />;
  return item.source === 'issue' ? <Mark icon={CircleDot} tone={group === 'merged' || group === 'closed' ? 'merged' : 'open'} label="Issue" /> : <Mark icon={CodeXml} tone="quiet" label="Local work" />;
}

/** The heading merged work goes under: this week, last week, then its month. Weeks start on Monday. */
export function mergedWhen(at: string, now: Date): string {
  const day = new Date(at);
  const monday = new Date(now.getFullYear(), now.getMonth(), now.getDate() - (now.getDay() + 6) % 7);
  if (day >= monday) return 'This week';
  if (day >= new Date(monday.getFullYear(), monday.getMonth(), monday.getDate() - 7)) return 'Last week';
  return day.toLocaleDateString('en', { month: 'long', ...day.getFullYear() === now.getFullYear() ? {} : { year: 'numeric' } });
}

/** Where a row's pull request stands apart from what it needs or who works on it, so a filter can say what it leaves out. */
function stage({ pr }: WorkRow): WorkGroup {
  return pr === null ? 'nopr' : pr.state === 'open' ? 'review' : pr.state;
}

const FEW = 5;
const PAGE = 50;
const isEnd = (id: WorkGroup) => id === 'merged' || id === 'closed';

type RowProps = {
  selected: string | null;
  onSelect: (row: WorkRow) => void;
  stepOf: (row: WorkRow) => RowStep | null;
  /** What a tab shows in the state's place, such as the ticket's own status. */
  stateOf?: (row: WorkRow) => ReactNode;
  /** A line under the title of a row that says nothing else there. */
  underOf?: (row: WorkRow) => ReactNode;
  /** What went wrong with a row outside its own step, such as a status Jira refused. */
  errorOf?: (row: WorkRow) => string | null;
};

/** The groups of one tab. A group picked as the status shows alone; ended work is folded until it is asked for. */
export function WorkGroups({ rows, groups, only, onOnly, finding, ...row }: RowProps & {
  rows: WorkRow[];
  groups: GroupView[];
  only: WorkGroup | null;
  onOnly: (group: WorkGroup | null) => void;
  /** Words are being looked for, so nothing found stays folded. */
  finding: boolean;
}) {
  const [folded, setFolded] = useState<ReadonlySet<WorkGroup>>(new Set(['merged', 'closed']));
  const [whole, setWhole] = useState<ReadonlySet<WorkGroup>>(new Set());
  const toggle = (set: ReadonlySet<WorkGroup>, id: WorkGroup) => new Set(set.has(id) ? [...set].filter(each => each !== id) : [...set, id]);
  const shown = groups.filter(group => (only === null || only === group.id) && rows.some(each => each.group === group.id));
  if (shown.length === 0) return <p className="mw-none" role="status">{finding ? 'Nothing matches.' : 'Nothing here right now.'}</p>;
  return shown.map(group => {
    const own = rows.filter(each => each.group === group.id);
    const open = only !== null || finding || !folded.has(group.id);
    const cut = isEnd(group.id) || only !== null || finding || whole.has(group.id) || own.length <= FEW + 1 ? own.length : FEW;
    const elsewhere = only === null ? [] : rows.filter(each => each.group !== group.id && stage(each) === group.id);
    const recent = group.id === 'merged' && !open ? own.filter(each => mergedWhen(each.at, new Date()) === 'This week').length : 0;
    return (
      <section key={group.id} className="mw-group" aria-label={group.name}>
        <button type="button" className="mw-group__head" aria-expanded={open} title={only === null ? undefined : 'Show every group'}
          onClick={() => only === null ? setFolded(now => toggle(now, group.id)) : onOnly(null)}>
          <ChevronDown size={14} className={`mw-group__fold${open ? '' : ' is-folded'}`} aria-hidden="true" />
          {group.mark}<span>{group.name}</span><small>{own.length}</small>
          {recent > 0 && <span className="mw-group__note">{recent} this week</span>}
        </button>
        {open && (isEnd(group.id) ? <EndedRows rows={own} weeks={group.id === 'merged'} {...row} />
          : own.slice(0, cut).map(each => <Row key={each.key} row={each} {...row} />))}
        {open && cut < own.length && <Button variant="ghost" size="sm" type="button" className="mw-more" onClick={() => setWhole(now => toggle(now, group.id))}>Show {own.length - cut} more</Button>}
        {elsewhere.length > 0 && <p className="mw-foot">{elsewhere.length} more {elsewhere.length === 1 ? 'is' : 'are'} listed under {
          groups.filter(each => elsewhere.some(other => other.group === each.id)).map(each => each.name).join(' and ')}</p>}
      </section>
    );
  });
}

/** Ended work reaches back years, so it draws a page at a time as its end scrolls into view. */
function EndedRows({ rows, weeks, ...props }: RowProps & { rows: WorkRow[]; weeks: boolean }) {
  const [count, setCount] = useState(PAGE);
  const end = useRef<HTMLParagraphElement>(null);
  const more = rows.length > count;
  useEffect(() => {
    if (end.current === null) return;
    const seen = new IntersectionObserver(([entry]) => { if (entry.isIntersecting) setCount(now => now + PAGE); }, { rootMargin: '200px' });
    seen.observe(end.current);
    return () => seen.disconnect();
  }, [count, more]);
  const now = new Date();
  return <>
    {rows.slice(0, count).map((row, index) => {
      const when = weeks ? mergedWhen(row.at, now) : '';
      return <div key={row.key} className="mw-contents">
        {when !== '' && (index === 0 || mergedWhen(rows[index - 1].at, now) !== when) && <h3 className="mw-week">{when}</h3>}
        <Row row={row} {...props} />
      </div>;
    })}
    {more && <p ref={end} className="mw-foot">{rows.length - count} older ones load as you scroll</p>}
  </>;
}

function Row({ row, selected, onSelect, stepOf, stateOf, underOf, errorOf }: RowProps & { row: WorkRow }) {
  const { note, pr, state } = row;
  const step = stepOf(row);
  const under = note === null ? underOf?.(row) ?? null : null;
  const error = step?.error ?? errorOf?.(row) ?? null;
  const people = step === null && pr?.state === 'open' ? pr.row?.requestedReviewers ?? [] : [];
  const on = selected === row.key;
  return (
    <div className={`mw-row${note !== null || under !== null || error !== null ? ' is-loud' : ''}${on ? ' is-on' : ''}${row.group === 'draft' || row.group === 'nopr' ? ' is-calm' : ''}`} data-row={row.key}>
      <button type="button" className="mw-row__hit" aria-label={`${row.title}${row.ref === '' ? '' : `, ${row.ref}`}`} aria-pressed={on} onClick={() => onSelect(row)} />
      <RowMark row={row} />
      <div className="mw-row__main">
        <div className="mw-row__title"><span className="mw-cut" title={row.title}>{row.title}</span><span className="mw-row__ref">{row.ref}</span></div>
        {error !== null ? <div className="mw-row__note is-error mw-cut" role="alert" title={error}>{error}</div>
          : note !== null ? <div className="mw-row__note mw-cut" title={`${note.who} ${note.text}`}><span className="mw-row__who">{note.who}</span> <span className={note.live ? 'slate-shimmer' : undefined}>{note.text}</span></div>
            : under !== null && <div className="mw-row__note">{under}</div>}
      </div>
      {stateOf === undefined || step?.says != null ? <span className={`mw-row__state mw-cut is-${step?.says == null ? state.tone : 'neutral'}`} title={step?.says ?? state.text}>{step?.says ?? state.text}</span> : <span className="mw-row__cell">{stateOf(row)}</span>}
      <span className="mw-row__end">
        {people.slice(0, 3).map(login => <span key={login} className="mw-face" title={`${login} · review pending`}><Avatar login={login} size={20} /></span>)}
        {people.length > 3 && <span className="mw-row__others">+{people.length - 3}</span>}
        {step !== null && <Button variant="outline" size="sm" type="button" className="mw-act" title={step.title} disabled={step.disabled} aria-busy={step.busy || undefined} onClick={step.run}>{step.label}</Button>}
      </span>
      <time className="mw-row__age" dateTime={row.at} title={new Date(row.at).toLocaleString()}>{relativeTime(row.at, { suffix: false })}</time>
    </div>
  );
}
