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
import { Loader, Maximize2, Sparkle, X } from 'lucide-react';
import { Button } from '@shifting/ui/slate';
import { relativeTime } from '@shifting/ui/relativeTime';
import Avatar from '../Avatar';
import { renderMarkdown } from '../agents/markdown';
import { ApprovalCard, NoticeCard } from '../assistant/Cards';
import { SmallCard, focusAnswer, useShownBeside } from '../assistant/SmallCard';
import { useDigests } from '../assistant/useDigests';
import { errorMessage } from '../errorMessage';
import { zoomReference } from '../githubReference';
import { APPROVAL_NOTICE, type AppNotice } from '../notices/contracts';
import { closedIssues } from '../pulls/PullDetails';
import type { AgendaTargetDto, PullRequestDetailDto } from '../types';
import { LayerCovered } from '../Zoom';
import { AI_DRAFT, YOU, dropWords, keepWords, pickedWording, useCommentWords } from './commentWords';
import { pullAsks, type PullAsk } from './pullAsks';
import { ReplyBox, caretAtEnd } from './ReplyBox';
import { requireThreadSeen, threadSeen } from './storedThreads';
import { openTarget } from './TodayList';
import type { TodayAgenda } from './useTodayAgenda';
import { PullMark, RowMark } from './WorkRows';
import WorkPull, { StepButton } from './WorkPull';
import { pullRouteOf, pullTarget, type RowStep } from './workSteps';
import { pullPlace, repoName, type WorkPr, type WorkRow } from './work';

export const rowTarget = (row: WorkRow): AgendaTargetDto => row.byPull && row.pr !== null ? pullTarget(row.pr) : row.item.target;

/** What is selected, whole enough to act on without leaving the list. `answering` changes with each Reply or Answer clicked in a row. */
export default function WorkPanel({ row, step, fix, today, viewer, answering, ticket, onClose }: {
  row: WorkRow;
  step: RowStep | null;
  /** The agent's fix for a stuck pull request, as Home offers it. */
  fix: RowStep | null;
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
  // A ticket lists its pull requests as lines, and opens the one people ask something on or that is stuck.
  const shown = pr !== null && (ownTicket === null || row.action === 'fix' || row.action === 'reply' && pullPlace(pr).action === 'reply') ? pr : null;
  const others = item.prs.filter(each => each !== shown);
  // A pull request shows what stops it beside the button that fixes it, so its own part places that step.
  const stuck = shown !== null && row.action === 'fix';
  const doing = step === null || row.action === 'reply' || row.action === 'answer' || stuck ? null : <StepButton step={step} />;
  // A pull request that names its row heads the details itself, with all of it under the title.
  const named = shown !== null && byPull;
  const asks = item.decision !== null && <AgentAsks notice={item.decision} />;
  const running = item.running !== null && item.decision === null && (
    <Section title={<><span className="slate-spin"><Loader aria-hidden="true" /></span>{item.running.agent}</>}><div className="slate-shimmer">{item.running.text}</div></Section>
  );
  const work = <>
    {step?.error != null && <p className="mw-error" role="alert">{step.error}</p>}
    {shown !== null && <WorkPull key={`${shown.repo}#${shown.number}`} pr={shown} title={named ? row.title : null} viewer={viewer} step={stuck && step?.reads !== true ? step : null} fix={fix}
      running={named && <>{running}{doing !== null && <div className="mw-panel__step">{doing}</div>}</>} agentAsks={ownTicket === null && asks} links={body => linkLines(row, others, closedIssues(body))}
      asked={(detail, onSent) => <Asked pr={shown} detail={detail} viewer={viewer} today={today} answering={row.action === 'reply' ? answering : 0} onSent={onSent} />} />}
    {!named && <Linked row={row} others={others} title={ownTicket === null ? 'Linked' : 'Work on it'} />}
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
        {!named && <h2>{row.title}</h2>}
        {(ownTicket !== null || shown === null) && asks}
        {!named && running}
        {ownTicket !== null ? ownTicket({ action: doing, answering: shown === null ? answering : 0, children: work })
          : <>{!named && doing !== null && <div className="mw-panel__step">{doing}</div>}{work}</>}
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

const SHOWN_ASKS = 3;

/** What people asked, newest first, and one box that answers the comment picked. */
function Asked({ detail, ...props }: Omit<Parameters<typeof Asks>[0], 'head' | 'asks'> & { detail: PullRequestDetailDto }) {
  const asks = pullAsks(detail.recentActivity, props.viewer);
  return asks.length === 0 ? null : <Asks head={detail.headSha} asks={asks} {...props} />;
}

function Asks({ pr, head, asks, viewer, today, answering, onSent }: {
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

/** What else the work is made of: the ticket or issue it came from, its other pull requests and its task. Null when there is nothing else. */
function linkLines({ item, byPull, group }: WorkRow, others: WorkPr[], closes: number[]): ReactNode {
  const { task, target } = item;
  // An issue the pull request says it closes is listed with the others it closes.
  const source = byPull && item.source !== 'pr' && !(target.kind === 'ISSUE' && target.number !== null && closes.includes(target.number));
  if (!source && others.length === 0 && task === null) return null;
  return <>
    {source && <LinkLine mark={<RowMark row={{ item, pr: null, byPull: false, group }} />} title={item.title} about={[item.label, item.ticket?.status.name].filter(Boolean).join(' · ')} onOpen={() => openTarget(target)} />}
    {others.map(pr => <LinkLine key={`${pr.repo}#${pr.number}`} mark={<PullMark state={pr.state} />} title={pr.title} about={`${repoName(pr.repo)} #${pr.number} · ${pullPlace(pr).state.text}`} onOpen={() => openTarget(pullTarget(pr))} />)}
    {task !== null && task.workspaceId !== null && <LinkLine mark={<RowMark row={{ item: { ...item, source: 'local' }, pr: null, byPull: false, group }} />} title={task.title}
      about={['Task', item.running === null ? relativeTime(task.updatedAt) : 'running'].filter(Boolean).join(' · ')} onOpen={() => { if (task.workspaceId !== null) zoomReference({ kind: 'task', workspaceId: task.workspaceId, taskId: task.id }); }} />}
  </>;
}

function Linked({ row, others, title }: { row: WorkRow; others: WorkPr[]; title: string }) {
  const lines = linkLines(row, others, []);
  return lines !== null && <Section title={title}>{lines}</Section>;
}

function LinkLine({ mark, title, about, onOpen }: { mark: ReactNode; title: string; about: string; onOpen: () => void }) {
  return <button type="button" className="mw-line is-link" title={title} onClick={onOpen}>{mark}<span className="mw-cut">{title}</span><span className="mw-line__end">{about}</span></button>;
}
