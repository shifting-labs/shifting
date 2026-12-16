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
import { useEffect, useState } from 'react';
import { Link2, X } from 'lucide-react';
import { useAsyncAction } from '../useAsyncAction';
import { errorMessage } from '../errorMessage';
import { zoomReference } from '../githubReference';
import { Pill, SourceIcon } from '../cards/Card';
import type { AttentionTone } from '../home/attention';
import type { CloseRule, GoalItemDto, WorkItemDto } from './contracts';
import { GOAL_SOURCES } from './model';
import { GOALS_CHANGED } from './changes';
import { openGoalItem } from './open';

const TONE: Record<GoalItemDto['state'], AttentionTone> = { WORKING: 'blue', MERGED: 'purple', IDLE: 'neutral', ENDED: 'neutral', UNKNOWN: 'neutral' };
type Linkable = 'PULL_REQUEST' | 'TASK';
const linkable = (link: GoalItemDto): link is GoalItemDto & { kind: Linkable } => link.kind === 'PULL_REQUEST' || link.kind === 'TASK';
/** A pull request's key names its repository; a task's names only itself. */
const where = (link: GoalItemDto) => link.kind === 'PULL_REQUEST' ? link.key.slice(0, link.key.lastIndexOf('#')) : 'Agent task';

/** The pull requests and agent tasks one work item links, from any repository. */
export function LinkedWork({ work, onChanged }: { work: WorkItemDto; onChanged: () => Promise<void> }) {
  const [picking, setPicking] = useState(false);
  const [query, setQuery] = useState('');
  const [found, setFound] = useState<GoalItemDto[] | null>(null);
  const { busy, error, setError, run } = useAsyncAction();
  const links = work.links.filter(linkable);
  const done = links.filter(link => link.state === 'MERGED' || link.state === 'ENDED').length;
  useEffect(() => {
    if (!picking) return;
    let active = true;
    setFound(null);
    // ponytail: one search per pause in typing; the backend reads only local stores, so no paging yet.
    const timer = window.setTimeout(() => {
      void window.bridge.workItemLinkCandidates(query).then(values => { if (active) setFound(values); }, cause => { if (active) setError(errorMessage(cause)); });
    }, 200);
    return () => { active = false; window.clearTimeout(timer); };
  }, [picking, query, setError]);
  const change = (kind: Linkable, key: string, remove: boolean) => run(async () => {
    if (remove) await window.bridge.unlinkWorkItem(work.workspaceId, work.id, work.revision, kind, key);
    else await window.bridge.linkWorkItem(work.workspaceId, work.id, work.revision, kind, key);
    await onChanged();
    window.dispatchEvent(new CustomEvent(GOALS_CHANGED, { detail: work.workspaceId }));
  });
  const open = (link: GoalItemDto) => openGoalItem(link, work.workspaceId, taskId => zoomReference({ kind: 'task', workspaceId: work.workspaceId, taskId }));
  const linked = new Set(links.map(link => `${link.kind}:${link.key.toLowerCase()}`));
  const choices = (found ?? []).filter(linkable).filter(item => !linked.has(`${item.kind}:${item.key.toLowerCase()}`));
  return <section className="wi-section" aria-label="Linked pull requests and tasks">
    <header className="wi-section__head">
      <h3>Linked pull requests and tasks</h3>
      {links.length > 0 && <span className="wi-muted">{done} of {links.length} done</span>}
      <Button variant="outline" size="sm" type="button" className="wi-section__action" aria-expanded={picking} onClick={() => { setPicking(!picking); setQuery(''); }}>
        {picking ? <X size={14} aria-hidden="true" /> : <Link2 size={14} aria-hidden="true" />}{picking ? 'Done' : 'Link'}
      </Button>
    </header>
    {(links.length > 0 || picking) && <div className="wi-card">
      {links.map(link => <div className="wi-row" key={`${link.kind}:${link.key}`}>
        <SourceIcon source={GOAL_SOURCES[link.kind]} size={16} tinted ended={link.state === 'MERGED' ? 'merged' : null} />
        <span className="wi-row__text">
          <button type="button" className="wi-link" onClick={() => open(link)}>{link.title}</button>
          <small><span className="wi-mono">{link.kind === 'PULL_REQUEST' ? link.key : where(link)}</span></small>
        </span>
        <Pill tone={TONE[link.state]}>{link.status}</Pill>
        <Button variant="ghost" size="icon-sm" type="button" aria-label={`Unlink ${link.title}`} title="Unlink" disabled={busy} onClick={() => void change(link.kind, link.key, true)}>
          <X size={16} aria-hidden="true" /></Button>
      </div>)}
      {picking && <div className="wi-picker">
        <input type="search" className="wi-input" autoFocus aria-label="Search pull requests and tasks to link" placeholder="Search pull requests and tasks in every repository"
          value={query} onChange={event => setQuery(event.target.value)} />
        {found === null && <p className="wi-muted">Searching…</p>}
        {choices.slice(0, 12).map(item => <div className="wi-row" key={`${item.kind}:${item.key}`}>
          <SourceIcon source={GOAL_SOURCES[item.kind]} size={16} tinted />
          <span className="wi-row__text">{item.title}<small><span className="wi-mono">{item.kind === 'PULL_REQUEST' ? item.key : where(item)}</span> · {item.status}</small></span>
          <Button variant="outline" size="sm" type="button" aria-label={`Link ${item.title}`} disabled={busy} onClick={() => void change(item.kind, item.key, false)}>Link</Button>
        </div>)}
        {found !== null && choices.length === 0 && <p className="wi-muted">{query.trim() ? 'Nothing matches.' : 'No pull requests or tasks to link.'}</p>}
      </div>}
    </div>}
    {links.length === 0 && !picking && <p className="wi-muted">Link the pull requests and tasks this work needs, in any repository.</p>}
    {error && <p className="wi-error" role="alert">{error}</p>}
  </section>;
}

type Mode = 'OFF' | CloseRule['mode'];
const MODES: [Mode, string][] = [['OFF', 'Off'], ['ASK', 'Ask me first'], ['AUTO', 'Close automatically']];

/** When the work's issue or ticket closes: the rule, what it waits on, and the click that closes it when the rule asks first. */
export function CloseRuleCard({ work, source, onChanged }: {
  work: WorkItemDto; source: { kind: 'ISSUE' | 'JIRA'; label: string }; onChanged: () => Promise<void>;
}) {
  const closing = work.closing ?? null;
  const rule = closing?.rule ?? null;
  const [status, setStatus] = useState(rule?.status ?? '');
  const { busy, error, run } = useAsyncAction();
  useEffect(() => setStatus(rule?.status ?? ''), [rule?.status]);
  const jira = source.kind === 'JIRA';
  const save = (next: { mode?: Mode; status?: string; comment?: boolean; includeUnmerged?: boolean }) => run(async () => {
    const mode = next.mode ?? rule?.mode ?? 'ASK';
    await window.bridge.setWorkItemCloseRule(work.workspaceId, work.id, work.revision, mode === 'OFF' ? null
      : { mode, status: jira ? (next.status ?? status).trim() || null : null, comment: next.comment ?? rule?.comment ?? true,
        includeUnmerged: next.includeUnmerged ?? rule?.includeUnmerged ?? false });
    await onChanged();
  });
  const act = (dismiss: boolean) => run(async () => {
    if (dismiss) await window.bridge.dismissWorkItemClose(work.workspaceId, work.id);
    else await window.bridge.closeWorkItemSource(work.workspaceId, work.id);
    await onChanged();
  });
  const verb = jira ? `Move ${source.label} to ${status.trim() || 'Done'}` : `Close ${source.label}`;
  return <section className="wi-section" aria-label={`When to close ${source.label}`}>
    <header className="wi-section__head"><h3>When to close {source.label}</h3></header>
    <div className="wi-card wi-close">
      <div className="wi-close__rule">
        <span>When the work is done and linked tasks finish, {jira ? 'move it to' : 'close the issue'}</span>
        {jira && <input className="wi-input wi-close__status" aria-label="Jira status to move it to" placeholder="Done" value={status} disabled={busy || rule === null}
          onChange={event => setStatus(event.target.value)} onBlur={() => { if (rule !== null && status.trim() !== (rule.status ?? '')) void save({ status }); }} />}
        <label className="wi-check"><input type="checkbox" checked={rule?.comment ?? true} disabled={busy || rule === null}
          onChange={event => void save({ comment: event.target.checked })} />Comment with the pull request links</label>
        <label className="wi-check"><input type="checkbox" checked={rule?.includeUnmerged ?? false} disabled={busy || rule === null}
          onChange={event => void save({ includeUnmerged: event.target.checked })} />Also close if all pull requests close without merging</label>
      </div>
      <div className="wi-close__foot">
        <span className="wi-muted" role="status">{closing === null ? `${source.label} stays open until you close it.` : closing.detail}</span>
        <div role="radiogroup" aria-label="How to close" className="wi-segmented">
          {MODES.map(([value, label]) => <button key={value} type="button" role="radio" aria-checked={(rule?.mode ?? 'OFF') === value} disabled={busy}
            onClick={() => { if ((rule?.mode ?? 'OFF') !== value) void save({ mode: value }); }}>{label}</button>)}
        </div>
      </div>
      {closing !== null && (closing.stage === 'FAILED' || closing.stage === 'READY' && rule?.mode === 'ASK') && <div className="wi-close__ask">
        <Button size="sm" type="button" disabled={busy} onClick={() => void act(false)}>{closing.stage === 'FAILED' ? 'Try again' : verb}</Button>
        {!closing.dismissed && <Button variant="ghost" size="sm" type="button" disabled={busy} onClick={() => void act(true)}>Not now</Button>}
      </div>}
    </div>
    {error && <p className="wi-error" role="alert">{error}</p>}
  </section>;
}
