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
import { useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { Check, CircleCheck, CircleDashed, CircleMinus, CircleX, Clock, Loader, Maximize2, MessageSquare, Sparkle, X, type LucideIcon } from 'lucide-react';
import { Button, DiffStat } from '@shifting/ui/slate';
import { plural } from '@shifting/ui/displayText';
import { relativeTime } from '@shifting/ui/relativeTime';
import Avatar from '../Avatar';
import { renderMarkdown } from '../agents/markdown';
import { ApprovalCard, NoticeCard } from '../assistant/Cards';
import { SmallCard, focusAnswer, useShownBeside } from '../assistant/SmallCard';
import { useDigests } from '../assistant/useDigests';
import { errorMessage } from '../errorMessage';
import { zoomReference } from '../githubReference';
import { APPROVAL_NOTICE, type AppNotice } from '../notices/contracts';
import { displayActor } from '../pulls/model';
import { PrStateChip } from '../pulls/PrChips';
import type { AgendaTargetDto, PullRequestDetailDto } from '../types';
import { LayerCovered } from '../Zoom';
import { AI_DRAFT, YOU, dropWords, keepWords, pickedWording, useCommentWords } from './commentWords';
import { pullAsks, type PullAsk } from './pullAsks';
import { ReplyBox, caretAtEnd } from './ReplyBox';
import { requireThreadSeen, threadSeen } from './storedThreads';
import { openTarget } from './TodayList';
import type { TodayAgenda } from './useTodayAgenda';
import { PullMark, RowMark } from './WorkRows';
import { pullRouteOf, pullTarget, type RowStep } from './workSteps';
import { pullPlace, repoName, type WorkPr, type WorkRow } from './work';

export const rowTarget = (row: WorkRow): AgendaTargetDto => row.byPull && row.pr !== null ? pullTarget(row.pr) : row.item.target;

/** What is selected, whole enough to act on without leaving the list. `answering` changes with each Reply or Answer clicked in a row. */
export default function WorkPanel({ row, step, today, viewer, answering, ticket, onClose }: {
  row: WorkRow;
  step: RowStep | null;
  today: TodayAgenda;
  viewer: string | null;
  answering: number;
  /** Draws a ticket with its own step and its work inside; null on a row that is not one. */
  ticket: ((own: { action: ReactNode; answering: number; children: ReactNode }) => ReactNode) | null;
  onClose: () => void;
}) {
  const { item, pr, byPull } = row;
  useEffect(() => { if (answering > 0 && item.decision !== null) focusAnswer(); }, [answering, item.decision]);
  const ownTicket = byPull ? null : ticket;
  // A ticket lists its pull requests as lines, and opens the one people ask something on.
  const shown = pr !== null && (ownTicket === null || row.action === 'reply' && pullPlace(pr).action === 'reply') ? pr : null;
  const others = item.prs.filter(each => each !== shown);
  const doing = step === null || row.action === 'reply' || row.action === 'answer' ? null : (
    <>
      <Button variant="outline" size="sm" type="button" title={step.title} disabled={step.disabled} aria-busy={step.busy || undefined} onClick={step.run}>{step.label}</Button>
      {step.says !== null && <span className="mw-quiet">{step.says}</span>}
    </>
  );
  const asks = item.decision !== null && <AgentAsks notice={item.decision} />;
  const work = <>
    {step?.error != null && <p className="mw-error" role="alert">{step.error}</p>}
    {shown !== null && <PullPart key={`${shown.repo}#${shown.number}`} pr={shown} named={byPull} viewer={viewer} today={today} answering={row.action === 'reply' ? answering : 0} asks={ownTicket === null && asks} />}
    <Linked row={row} others={others} title={ownTicket === null ? 'Linked' : 'Work on it'} />
  </>;
  return (
    <aside className="mw-panel" aria-label="Details">
      <div className="mw-panel__bar">
        <span className="mw-cut">{row.ref}</span>
        {ownTicket !== null && item.ticket !== null && <Button variant="ghost" size="sm" type="button" title="Open the ticket on Jira's site" onClick={() => { if (item.ticket !== null) void window.bridge.openInAppBrowser(item.ticket.url); }}>Open in Jira</Button>}
        <Button variant="ghost" size="sm" type="button" title="Open the whole page" onClick={() => openTarget(rowTarget(row))}><Maximize2 aria-hidden="true" />Open</Button>
        <Button variant="ghost" size="icon-sm" type="button" aria-label="Close the details" title="Close (Esc)" onClick={onClose}><X aria-hidden="true" /></Button>
      </div>
      <div className="mw-panel__body">
        <h2>{row.title}</h2>
        {(ownTicket !== null || shown === null) && asks}
        {item.running !== null && item.decision === null && (
          <Section title={<><span className="slate-spin"><Loader aria-hidden="true" /></span>{item.running.agent}</>}><div className="slate-shimmer">{item.running.text}</div></Section>
        )}
        {ownTicket !== null ? ownTicket({ action: doing, answering: shown === null ? answering : 0, children: work })
          : <>{doing !== null && <div className="mw-panel__step">{doing}</div>}{work}</>}
      </div>
    </aside>
  );
}

function Section({ title, count, children }: { title: ReactNode; count?: number; children: ReactNode }) {
  return <section className="mw-part"><h3>{title}{count !== undefined && <small>{count}</small>}</h3>{children}</section>;
}

/** What an agent waits on, with the answers it takes, as Decide holds it. */
function AgentAsks({ notice }: { notice: AppNotice }) {
  const { digests } = useDigests(useMemo(() => [notice], [notice]));
  useShownBeside(useContext(LayerCovered) ? null : notice.id);
  const { workspaceId, taskId, reviewId } = notice;
  const open = () => zoomReference(reviewId === null ? { kind: 'task', workspaceId, taskId } : { kind: 'review', workspaceId, reviewId });
  return (
    <div className="mw-agent">
      <SmallCard notice={notice} place="panel">
        {notice.id.startsWith(APPROVAL_NOTICE) ? <ApprovalCard notice={notice} conversation={null} onAnswered={() => {}} onOpen={open} />
          : <NoticeCard notice={notice} digest={digests.get(notice.id)} onOpen={open} onClear={() => window.bridge.removeAppNotice(notice.id)} />}
      </SmallCard>
    </div>
  );
}

/** A pull request as the panel shows it: where it stands, what was asked with a reply under it, who reviews it and its checks. */
function PullPart({ pr, named, viewer, today, answering, asks: agentAsks }: {
  pr: WorkPr;
  named: boolean;
  viewer: string | null;
  today: TodayAgenda;
  answering: number;
  /** What an agent asks about it, under its facts. */
  asks: ReactNode;
}) {
  const [detail, setDetail] = useState<PullRequestDetailDto | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [again, setAgain] = useState(0);
  const { repo, number, workspaceId, accountId } = pr;
  const version = pr.row?.updatedAt;
  useEffect(() => {
    let current = true;
    setError(null);
    // Looking here is not reading the pull request, so it stays unviewed.
    void window.bridge.fetchPullRequestDetailByRef(repo, number, pullRouteOf(pr), true)
      .then(found => { if (current) setDetail(found); }, (cause: unknown) => { if (current) setError(errorMessage(cause)); });
    return () => { current = false; };
    // The pull request is rebuilt with every read of the list; these name it.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [repo, number, workspaceId, accountId, version, again]);
  if (detail === null) {
    return <>
      {error === null ? <p className="mw-quiet" role="status">Loading…</p>
        : <p className="mw-error" role="alert">{error} <Button variant="outline" size="sm" type="button" onClick={() => setAgain(value => value + 1)}>Try again</Button></p>}
      {agentAsks}
    </>;
  }
  const state = pr.state === 'draft' ? 'open' : pr.state;
  const since = state === 'merged' ? `Merged ${relativeTime(detail.mergedAt ?? detail.updatedAt, { style: 'long' })}` : `Opened ${relativeTime(detail.createdAt, { style: 'long' })}`;
  const asks = state === 'open' ? pullAsks(detail.recentActivity, viewer) : [];
  return <>
    <div className="mw-facts">
      {!named && <button type="button" className="mw-link" onClick={() => openTarget(pullTarget(pr))}>{repoName(repo)} #{number}</button>}
      <PrStateChip state={state} draft={pr.state === 'draft'} /><span>{since}</span>
      <DiffStat additions={detail.additions} deletions={detail.deletions} bar={false} />
    </div>
    {agentAsks}
    {asks.length > 0 && <Asked pr={pr} head={detail.headSha} asks={asks} viewer={viewer} today={today} answering={answering} onSent={setDetail} />}
    {detail.reviewers.length > 0 && <Section title="Reviewers">{detail.reviewers.map(reviewer => <Reviewer key={reviewer.login} reviewer={reviewer} activity={detail.recentActivity} />)}</Section>}
    <Checks runs={detail.checkRuns} />
  </>;
}

const SHOWN_ASKS = 3;

/** What people asked, newest first, and one box that answers the comment picked. */
function Asked({ pr, head, asks, viewer, today, answering, onSent }: {
  pr: WorkPr;
  head: string | null;
  asks: PullAsk[];
  viewer: string | null;
  today: TodayAgenda;
  answering: number;
  onSent: (detail: PullRequestDetailDto) => void;
}) {
  const [picked, setPicked] = useState<string | null>(null);
  const [whole, setWhole] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const box = useRef<HTMLTextAreaElement>(null);
  const ask = asks.find(each => each.key === picked) ?? asks[0];
  const target = pullTarget(pr);
  // The words are kept for what they answer, so they can never be sent anywhere else.
  const key = `reply:my-work:${pr.repo}#${pr.number}:${ask.comment ?? 'pull'}`;
  const words = useCommentWords(key, { by: YOU, text: '' }, null);
  const text = words.versions[words.at].text.trim();
  useEffect(() => { if (answering > 0) caretAtEnd(box); }, [answering]);
  const waits = today.agenda?.waiting?.find(({ item }) => item.target.number === pr.number && item.target.repo?.toLowerCase() === pr.repo.toLowerCase());
  const prepared = waits === undefined ? undefined : today.agenda?.reads[waits.item.ref]?.actions.find(action => action.kind === 'REPLY' && action.text !== null && (action.thread ?? null) === ask.comment);
  const send = async () => {
    if (text === '' || busy) return;
    setBusy(true);
    setError(null);
    const route = pullRouteOf(pr);
    try {
      if (ask.thread !== null && ask.comment !== null) await requireThreadSeen(target, ask.comment, threadSeen(ask.thread, head));
      const detail = ask.comment === null ? await window.bridge.commentPr(pr.repo, pr.number, text, route)
        : await window.bridge.replyToReviewComment(pr.repo, pr.number, ask.comment, text, route);
      dropWords(key);
      setPicked(null);
      onSent(detail);
      window.dispatchEvent(new Event('shifting:pr-attention-updated'));
      today.reload();
    }
    catch (cause) { setError(errorMessage(cause)); }
    finally { setBusy(false); }
  };
  const shown = whole ? asks : asks.slice(0, SHOWN_ASKS);
  return (
    <Section title="Asked of you" count={asks.length > 1 ? asks.length : undefined}>
      {shown.map(each => (
        <article key={each.key} className={`mw-ask${asks.length > 1 && each.key === ask.key ? ' is-on' : ''}`}>
          <Avatar login={each.who} avatarUrl={each.avatarUrl} size={24} />
          <div>
            <div className="mw-ask__head"><span>{each.who}</span><time dateTime={each.at ?? undefined}>{relativeTime(each.at, { suffix: false })}</time>
              {each.path !== null && <code title={each.path}>{each.path.slice(each.path.lastIndexOf('/') + 1)}{each.line === null ? '' : `:${each.line}`}</code>}
              {asks.length > 1 && <Button variant="ghost" size="sm" type="button" aria-pressed={each.key === ask.key} onClick={() => { setPicked(each.key); caretAtEnd(box); }}>Reply</Button>}
            </div>
            <div className="mw-ask__text">{renderMarkdown(each.text, pr.repo)}</div>
          </div>
        </article>
      ))}
      {shown.length < asks.length && <Button variant="ghost" size="sm" type="button" onClick={() => setWhole(true)}>Show {asks.length - shown.length} more</Button>}
      <ReplyBox label={`Reply to ${ask.who}`} placeholder={asks.length > 1 ? `Reply to ${ask.who}` : 'Reply'} target={target} words={words} busy={busy} inputRef={box}
        onWords={next => keepWords(key, next)} onSubmit={() => { void send(); }}>
        {viewer !== null && <span className="mw-posts mw-cut">Posts on {pr.row?.htmlUrl?.includes('github.com') === false ? 'the pull request' : 'GitHub'} as {viewer}</span>}
        {prepared?.text != null && <Button variant="ghost" size="sm" type="button" disabled={busy} title="Puts the reply Shifting drafted in the box. Nothing is posted."
          onClick={() => { keepWords(key, pickedWording(words, { by: AI_DRAFT, text: prepared.text ?? '' }, null)); caretAtEnd(box); }}><Sparkle aria-hidden="true" />Draft reply</Button>}
        <Button size="sm" type="button" disabled={text === '' || busy} aria-busy={busy || undefined} onClick={() => { void send(); }}>{busy ? 'Sending…' : 'Reply'}</Button>
      </ReplyBox>
      {error !== null && <p className="mw-error" role="alert">{error}</p>}
    </Section>
  );
}

const REVIEWS: Record<string, [string, LucideIcon, string]> = {
  APPROVED: ['Approved', Check, 'open'], CHANGES_REQUESTED: ['Asked for changes', CircleX, 'red'], COMMENTED: ['Commented', MessageSquare, 'quiet'],
  DISMISSED: ['Review dismissed', CircleMinus, 'quiet'],
};

function Reviewer({ reviewer: { login, avatarUrl, state }, activity }: { reviewer: PullRequestDetailDto['reviewers'][number]; activity: PullRequestDetailDto['recentActivity'] }) {
  const asked = activity.findLast(each => each.eventType === 'review_requested' && each.payload.requestedReviewer?.toLowerCase() === login.toLowerCase())?.timestamp ?? null;
  const days = asked === null ? 0 : Math.floor((Date.now() - Date.parse(asked)) / 86_400_000);
  const [words, Icon, tone] = REVIEWS[state.toUpperCase()] ?? [days === 0 ? 'No answer yet' : `No answer for ${plural(days, 'day')}`, Clock, 'quiet'];
  return <div className="mw-line"><Avatar login={login} avatarUrl={avatarUrl} size={20} /><span className="mw-cut">{displayActor(login)}</span><span className="mw-line__end">{words}</span>
    <span className={`mw-mark is-${tone}`}><Icon size={16} aria-hidden="true" /></span></div>;
}

function Checks({ runs }: { runs: PullRequestDetailDto['checkRuns'] }) {
  if (runs.length === 0) return null;
  const count = (category: string) => runs.filter(run => run.category === category).length;
  // The list counts a cancelled check as failing too.
  const failing = count('failing') + count('cancelled');
  const pending = count('pending');
  const words = [[failing, 'failing'], [pending, 'running'], [count('successful'), 'passed']].flatMap(([number, name]) => number === 0 ? [] : [`${number} ${name}`]);
  const [Icon, tone] = failing > 0 ? [CircleX, 'red'] as const : pending > 0 ? [CircleDashed, 'quiet'] as const : [CircleCheck, 'open'] as const;
  return <Section title="Checks"><div className="mw-line"><span className={`mw-mark is-${tone}`}><Icon size={16} aria-hidden="true" /></span>{words.join(', ') || 'None ran'}</div></Section>;
}

/** What else the work is made of: the ticket or issue it came from, its other pull requests and its task. */
function Linked({ row: { item, byPull, group }, others, title }: { row: WorkRow; others: WorkPr[]; title: string }) {
  const { task } = item;
  const source = byPull && item.source !== 'pr';
  if (!source && others.length === 0 && task === null) return null;
  return (
    <Section title={title}>
      {source && <LinkLine mark={<RowMark row={{ item, pr: null, byPull: false, group }} />} title={item.title} about={[item.label, item.ticket?.status.name].filter(Boolean).join(' · ')} onOpen={() => openTarget(item.target)} />}
      {others.map(pr => <LinkLine key={`${pr.repo}#${pr.number}`} mark={<PullMark state={pr.state} />} title={pr.title} about={`${repoName(pr.repo)} #${pr.number} · ${pullPlace(pr).state.text}`} onOpen={() => openTarget(pullTarget(pr))} />)}
      {task !== null && task.workspaceId !== null && <LinkLine mark={<RowMark row={{ item: { ...item, source: 'local' }, pr: null, byPull: false, group }} />} title={task.title}
        about={['Task', item.running === null ? relativeTime(task.updatedAt) : 'running'].filter(Boolean).join(' · ')} onOpen={() => { if (task.workspaceId !== null) zoomReference({ kind: 'task', workspaceId: task.workspaceId, taskId: task.id }); }} />}
    </Section>
  );
}

function LinkLine({ mark, title, about, onOpen }: { mark: ReactNode; title: string; about: string; onOpen: () => void }) {
  return <button type="button" className="mw-line is-link" title={title} onClick={onOpen}>{mark}<span className="mw-cut">{title}</span><span className="mw-line__end">{about}</span></button>;
}
