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
import { moveTab } from '../tabNavigation';
import { useEffect, useMemo, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import {
  ArrowRight, Check, CircleDot, ExternalLink, GitMerge, GitPullRequest, GitPullRequestDraft, Hand, Hourglass, Laptop, LoaderCircle, MessageCircleQuestion,
  SquareKanban, TimerOff, X, type LucideIcon,
} from 'lucide-react';
import { Button } from '@shifting/ui/slate';
import { relativeTime } from '@shifting/ui/relativeTime';
import Avatar from '../Avatar';
import { mergePull } from '../assistant/pullActions';
import { CardActions, CardAge, Card } from '../cards/Card';
import { errorMessage } from '../errorMessage';
import type { AgendaTargetDto } from '../types';
import { WORK_SOURCES, workPrStatus, type WorkItem, type WorkPr, type WorkSource } from './work';
import { openTarget } from './TodayList';
import '../css/my-work.css';

const FILTERS: ('all' | WorkSource)[] = ['all', 'jira', 'issue', 'local', 'pr'];
const DAY_MS = 24 * 60 * 60 * 1000;
const DATES = [
  { days: 0, label: 'Any time' },
  { days: 1, label: 'Past day' },
  { days: 7, label: 'Past week' },
  { days: 30, label: 'Past month' },
  { days: 90, label: 'Past 3 months' },
];
const SOURCE_ICONS: Record<WorkSource, LucideIcon> = { local: Laptop, jira: SquareKanban, pr: GitPullRequest, issue: CircleDot };
const DECISION_ICONS: Record<string, LucideIcon> = { Approval: Hand, Question: MessageCircleQuestion, Stuck: TimerOff };

/** Every piece of the viewer's work, open or ended, newest first, narrowed by source, repository, agent and when it last moved. */
export function AllMyWork({ items, onDecision, tabsHost = null }: {
  items: WorkItem[];
  onDecision: () => void;
  /** Home's top row, which stays put while the page scrolls: the filters go there. Without it they lead the section. */
  tabsHost?: HTMLElement | null;
}) {
  const [source, setSource] = useState<'all' | WorkSource>('all');
  const [repo, setRepo] = useState('');
  const [agent, setAgent] = useState('');
  const [days, setDays] = useState(0);
  const filtersRef = useRef<HTMLDivElement>(null);
  const repos = [...new Set(items.flatMap(item => item.repos))].sort();
  const agents = [...new Set(items.flatMap(item => item.agents))].sort();
  const since = Date.now() - days * DAY_MS;
  const shown = items.filter(item => (source === 'all' || item.source === source) && (repo === '' || item.repos.includes(repo))
    && (agent === '' || item.agents.includes(agent)) && (days === 0 || Date.parse(item.updatedAt) >= since));

  const filters = (
    <div ref={filtersRef} className="atn-head mw-filters">
      <span className="atn-head__label">All my work</span>
      <span className="atn-count">{shown.length}</span>
      <SourceTabs source={source} onSource={setSource} />
      <div className="mw-selects">
        <select className="mw-select" aria-label="Filter by repository" value={repo} onChange={event => setRepo(event.target.value)}>
          <option value="">All repositories</option>
          {repos.map(each => <option key={each} value={each}>{each}</option>)}
        </select>
        <select className="mw-select" aria-label="Filter by agent" value={agent} onChange={event => setAgent(event.target.value)}>
          <option value="">All agents</option>
          {agents.map(each => <option key={each} value={each}>{each}</option>)}
        </select>
        <select className="mw-select" aria-label="Filter by last update" value={days} onChange={event => setDays(Number(event.target.value))}>
          {DATES.map(each => <option key={each.days} value={each.days}>{each.label}</option>)}
        </select>
      </div>
    </div>
  );

  return (
    <section className="mw" aria-label="All my work">
      {tabsHost === null ? filters : createPortal(filters, tabsHost)}
      {shown.length === 0 ? (
        <div className="mw-empty" role="status">
          {items.length === 0 ? 'No work yet.' : <>
            No work matches these filters.
            <Button variant="outline" size="sm" type="button" onClick={() => {
              setSource('all'); setRepo(''); setAgent(''); setDays(0);
              filtersRef.current?.querySelector<HTMLButtonElement>('[role="tab"]')?.focus();
            }}>Clear filters</Button>
          </>}
        </div>
      ) : (
        <div className="mw-list" role="list" aria-label="Work">
          {shown.map(item => <WorkCard key={item.key} item={item} onOpen={openTarget} onDecision={onDecision} />)}
        </div>
      )}
    </section>
  );
}

function SourceTabs({ source, onSource }: { source: 'all' | WorkSource; onSource: (source: 'all' | WorkSource) => void }) {
  return (
    <div className="mw-tabs" role="tablist" aria-label="Filter my work by source" onKeyDown={moveTab}>
      {FILTERS.map(id => (
        <button key={id} type="button" role="tab" aria-selected={source === id} tabIndex={source === id ? 0 : -1}
          className={`mw-tab${source === id ? ' is-active' : ''}`} onClick={() => onSource(id)}>
          {id === 'all' ? 'All' : WORK_SOURCES[id].filter}
        </button>
      ))}
    </div>
  );
}

/** Where a card's work lives, as its top line names it: the ticket's key, the item's repository and number, or local work's repository. */
function cardLabel(item: WorkItem): string {
  if (item.source === 'jira') return item.label;
  if (item.source === 'local') return [item.repos[0], WORK_SOURCES.local.label].filter(Boolean).join(' · ');
  return item.target.repo === null || item.target.number === null ? item.label : `${item.target.repo}#${item.target.number}`;
}

/** The small circle a card's top line starts with: its lane's colour, gold while it waits on a decision, dashed for a draft. */
function statusClass(item: WorkItem): string {
  if (item.prs.length > 0 && item.prs.every(pr => pr.state === 'draft')) return 'is-draft';
  return item.decision !== null && item.lane === 'progress' ? 'is-decision' : `is-${item.lane}`;
}

function WorkCard({ item, onOpen, onDecision }: { item: WorkItem; onOpen: (target: AgendaTargetDto) => void; onDecision: () => void }) {
  const Source = SOURCE_ICONS[item.source];
  const DecisionIcon = item.decision === null ? null : DECISION_ICONS[item.decision] ?? Hourglass;
  const { running } = item;
  const label = cardLabel(item);
  const mergePrs = item.lane === 'ready' && item.ended === null ? item.prs.filter(pr => pr.state === 'open') : [];
  return (
    <div role="listitem">
      <Card compact className="mw-card" label={`${label}: ${item.title}`} onOpen={() => onOpen(item.target)}>
        <div className="mw-card__head">
          <span className={`mw-status ${statusClass(item)}`} aria-hidden="true" />
          <Source size={14} className="mw-card__source" aria-label={WORK_SOURCES[item.source].label} />
          <span className="mw-card__label" title={label}>{label}</span>
          <CardActions><ExternalLink size={14} className="mw-card__open" aria-label="Open" /></CardActions>
          <CardAge at={item.updatedAt} />
        </div>
        <div className="mw-card__title" title={item.title}>{item.title}</div>
        {item.prs.map(pr => <PrBox key={`${pr.repo}#${pr.number}`} pr={pr} onOpen={onOpen}
          direct={item.source === 'pr' && item.prs.length === 1 && item.target.repo === pr.repo && item.target.number === pr.number} />)}
        {item.prs.length === 0 && item.ended !== null && <div className="mw-card__ended">{item.ended}</div>}
        {running !== null && (
          <div className="mw-run" title={`${running.agent} · ${running.text}`}>
            <LoaderCircle size={14} className="mw-run__spin" aria-label="Running" />
            <span className="mw-run__text">{running.text} · {relativeTime(running.since, { suffix: false })}</span>
          </div>
        )}
        {DecisionIcon !== null && (
          <div>
            <button type="button" className="mw-mark" title="Open in Decide" onClick={event => { event.stopPropagation(); onDecision(); }}>
              <DecisionIcon size={14} aria-hidden="true" />{item.decision}
            </button>
          </div>
        )}
        {mergePrs.length > 0 ? mergePrs.map(pr => (
          <MergeWorkPull key={pr.row?.id ?? `${pr.repo}#${pr.number}`} pr={pr} multiple={mergePrs.length > 1} />
        )) : item.next !== null && (
          <div className="mw-next">
            <ArrowRight size={14} aria-hidden="true" />
            <span className="mw-next__text">{item.next}</span>
            <CardActions>
              <button type="button" className="mw-next__act" onClick={event => { event.stopPropagation(); onOpen(item.target); }}>Open</button>
            </CardActions>
          </div>
        )}
      </Card>
    </div>
  );
}

function MergeWorkPull({ pr, multiple }: { pr: WorkPr; multiple: boolean }) {
  const [state, setState] = useState<'idle' | 'merging' | 'requested'>('idle');
  const [error, setError] = useState<string | null>(null);
  const [loadedHead, setLoadedHead] = useState<string | null>(null);
  const [headError, setHeadError] = useState<string | null>(null);
  const [headAttempt, setHeadAttempt] = useState(0);
  const submitted = useRef(false);
  const row = pr.row;
  const { workspaceId, accountId } = pr;
  const route = useMemo(() => workspaceId ?? (accountId === null ? undefined : { accountId }), [workspaceId, accountId]);
  const head = row?.headSha ?? loadedHead;
  const checkingHead = !head && headError === null;
  const failure = error ?? (!head ? headError : null);

  useEffect(() => {
    if (row?.headSha) return;
    let active = true;
    // A ready summary can exist without a detail snapshot; refreshing loads its commit without marking the PR viewed.
    void window.bridge.refreshPullRequestDetailByRef(pr.repo, pr.number, undefined, true, route).then(refresh => {
      if (!active) return;
      if (!refresh.full || !refresh.detail.headSha) throw new Error('Could not load the latest commit. Try again.');
      setLoadedHead(refresh.detail.headSha);
      window.dispatchEvent(new Event('shifting:pr-attention-updated'));
    }).catch(cause => { if (active) setHeadError(errorMessage(cause)); });
    return () => { active = false; };
  }, [pr.repo, pr.number, row?.headSha, route, headAttempt]);

  const merge = async () => {
    if (submitted.current || !head) return;
    submitted.current = true;
    setState('merging');
    setError(null);
    try {
      await mergePull(pr.repo, pr.number, head, route);
      setState('requested');
    }
    catch (cause) {
      setError(errorMessage(cause));
      setState('idle');
      submitted.current = false;
      return;
    }
    window.dispatchEvent(new Event('shifting:pr-attention-updated'));
  };
  return (
    <div className="mw-merge-action" onClick={event => event.stopPropagation()}>
      <button type="button" className="mw-merge" aria-label={`Merge ${pr.repo} #${pr.number}`} disabled={state !== 'idle' || checkingHead}
        aria-busy={state === 'merging' || checkingHead}
        onClick={() => {
          if (!head) { setHeadError(null); setHeadAttempt(attempt => attempt + 1); }
          else void merge();
        }}>
        {state === 'merging' || checkingHead ? <LoaderCircle size={14} className="mw-run__spin" aria-hidden="true" /> : <GitMerge size={14} aria-hidden="true" />}
        {checkingHead ? 'Checking merge…' : !head ? 'Retry merge check' : state === 'merging' ? 'Merging…' : state === 'requested' ? 'Merge requested'
          : `${multiple ? `Merge #${pr.number}` : 'Merge'} · no conflicts`}
      </button>
      {failure !== null && <div className="mw-merge__error" role="alert">{failure}</div>}
    </div>
  );
}

/** One pull request a card delivers through: its number, its reviewers and checks, and where it stands, in its colour. */
function PrBox({ pr, direct, onOpen }: { pr: WorkPr; direct: boolean; onOpen: (target: AgendaTargetDto) => void }) {
  const status = workPrStatus(pr);
  const ci = pr.state === 'open' ? pr.row?.ciStatus ?? null : null;
  const Icon = pr.state === 'draft' ? GitPullRequestDraft : GitPullRequest;
  const state = <span className={`mw-pr__state is-${pr.state === 'draft' ? 'draft' : status.tone}`}>{status.text}</span>;
  const checks = <>
    {pr.state === 'open' && (pr.row?.requestedReviewers ?? []).map(login => (
      <span key={login} className="mw-reviewer" title={`${login} · review pending`}><Avatar login={login} size={16} /></span>
    ))}
    {ci === 'PASSING' && <Check size={14} className="mw-ci is-passing" aria-label="Checks passing" />}
    {ci === 'FAILING' && <X size={14} className="mw-ci is-failing" aria-label="Checks failing" />}
  </>;
  // The whole card already opens this pull request and names it in its heading.
  if (direct) return <div className="mw-pr__line">{state}{checks}</div>;
  return (
    <button type="button" className="mw-pr" title={pr.title}
      onClick={event => { event.stopPropagation(); onOpen({ kind: 'PULL', repo: pr.repo, number: pr.number, workspaceId: pr.workspaceId, accountId: pr.accountId, id: null, connectionId: null, cloudId: null }); }}>
      <span className="mw-pr__line">
        <Icon size={14} className="mw-pr__icon" aria-hidden="true" />
        <span className="mw-pr__name">{pr.repo} #{pr.number}</span>
        {checks}
      </span>
      {state}
    </button>
  );
}
