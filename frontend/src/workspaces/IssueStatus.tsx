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
import { useEffect, useState } from 'react';
import StatusMenu, { type StatusChoice, type StatusTone } from '../StatusMenu';
import { errorMessage } from '../errorMessage';
import { MetadataPicker } from '../pulls/PullMetadata';
import type { IssueStandingDto, IssueStatusDto } from '../types';

/** What an issue has where its server tracks only open and closed. */
export const OPEN_STATUS: IssueStatusDto = { name: 'Open', category: 'open' };
export const CLOSED_STATUS: IssueStatusDto = { name: 'Closed', category: 'completed' };
const ENDS = ['completed', 'not_planned', 'duplicate'];
/** The steps a stored issue names without their category. */
const STEPS: Record<string, string> = { Draft: 'backlog', Backlog: 'backlog', Todo: 'planned', 'In progress': 'started', 'In review': 'started' };

export const statusCloses = (status: IssueStatusDto): boolean => ENDS.includes(status.category);
/** An open issue's status from its stored row, which keeps only the name. */
export const storedStatus = (name: string | null | undefined): IssueStatusDto => name != null && name in STEPS ? { name, category: STEPS[name] } : OPEN_STATUS;

export function statusTone({ category }: IssueStatusDto): StatusTone {
  return category === 'completed' ? 'merged' : ENDS.includes(category) ? 'draft' : 'open';
}

/** A step's mark, as GitHub draws it: a dot, then a circle that fills as the work moves on, then a check, or a line through it. */
export function IssueMark({ status, size = 16, className }: { status: IssueStatusDto; size?: number; className?: string }) {
  const filled = status.name === 'In review' ? .75 : status.category === 'started' ? .5 : status.category === 'planned' ? .25 : 0;
  const angle = 2 * Math.PI * filled;
  return <svg className={['issue-mark', `is-${statusTone(status)}`, className].filter(Boolean).join(' ')} width={size} height={size} viewBox="0 0 16 16" aria-hidden="true">
    <circle cx="8" cy="8" r="6.5" fill="none" stroke="currentColor" strokeWidth="1.5" />
    {status.category === 'completed' ? <path d="m5.4 8.2 1.8 1.8 3.4-3.7" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" strokeLinejoin="round" />
      : statusCloses(status) ? <path d="m5.4 10.6 5.2-5.2" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" />
        : filled === 0 ? <circle cx="8" cy="8" r="1.75" fill="currentColor" />
          : <path d={`M8 8V4.2A3.8 3.8 0 ${filled > .5 ? 1 : 0} 1 ${(8 + 3.8 * Math.sin(angle)).toFixed(2)} ${(8 - 3.8 * Math.cos(angle)).toFixed(2)}Z`} fill="currentColor" />}
  </svg>;
}

const choiceOf = (status: IssueStatusDto): StatusChoice => ({ id: status.name, label: status.name, icon: <IssueMark status={status} />, tone: statusTone(status) });

/** The issue's status, which this user can change to whatever its server offers them. A duplicate first names the issue it repeats. */
export function IssueStatus({ status, standing, workspaceId, number, busy, onChange }: {
  status: IssueStatusDto;
  standing: IssueStandingDto | null;
  workspaceId: string;
  number: number;
  busy: boolean;
  onChange: (status: string, duplicateOf: number | null) => void;
}) {
  const choices = standing?.choices ?? [];
  return <StatusMenu current={choiceOf(status)} choices={choices.map(choiceOf)} busy={busy} onPick={choice => onChange(choice.id, null)}
    next={(choice, close) => choices.find(candidate => candidate.name === choice.id)?.category !== 'duplicate' ? null
      : <RepeatedIssue key="repeats" workspaceId={workspaceId} number={number} onPick={original => { close(); onChange(choice.id, original); }} />} />;
}

/** Which issue a duplicate repeats: an open one of the repository by its title, or any by its number. */
function RepeatedIssue({ workspaceId, number, onPick }: { workspaceId: string; number: number; onPick: (original: number) => void }) {
  const [query, setQuery] = useState('');
  const [found, setFound] = useState<{ number: number; title: string }[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const typed = Number(/^#?(\d+)$/.exec(query.trim())?.[1] ?? 0);
  useEffect(() => {
    let live = true;
    const timer = window.setTimeout(() => {
      void window.bridge.fetchWorkspaceIssues(workspaceId, 0, 20, query.trim() === '' ? undefined : { q: query.trim() })
        .then(page => { if (live) { setFound(page.issues); setError(null); } }, failure => { if (live) setError(errorMessage(failure)); });
    }, 200);
    return () => { live = false; window.clearTimeout(timer); };
  }, [workspaceId, query]);
  const listed = (found ?? []).filter(issue => issue.number !== number);
  const named = typed > 0 && typed !== number && !listed.some(issue => issue.number === typed) ? [{ number: typed, title: `Issue #${typed}` }] : [];
  return <MetadataPicker ariaLabel="issues this repeats" placeholder="Duplicate of: title or #number" query={query} setQuery={setQuery} loading={found === null} updating={false}
    loadingText={error ?? 'Reading issues…'} emptyText="No open issue matches. Type its number." onToggle={option => onPick(Number(option.key))}
    options={[...named, ...listed].map(issue => ({ key: String(issue.number), label: issue.title, hint: `#${issue.number}`, icon: <IssueMark status={OPEN_STATUS} />, selected: false }))} />;
}
