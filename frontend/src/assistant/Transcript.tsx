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
import { Fragment, createContext, useContext, type MouseEvent as ReactMouseEvent, type ReactNode } from 'react';
import { AlarmClock, ArrowDown, ArrowUpRight, Ban, CalendarCheck, CalendarClock, CalendarPlus, CheckCheck, CircleCheck, CircleDot, Clock, Crosshair, EyeOff, Flag, GitBranch, GitCompareArrows, GitMerge, GitPullRequest, GitPullRequestArrow, GitPullRequestClosed, GitPullRequestDraft, ListEnd, LoaderCircle, ListPlus, Mail, MessageSquare, MessageSquarePlus, MessageSquareReply, Pencil, Play, RefreshCw, RotateCw, ScrollText, Send, ShieldCheck, Sparkle, SquareLibrary, SquarePlus, Tag, TriangleAlert, Undo2, UserPlus, Wrench, type LucideIcon } from 'lucide-react';
import { errorMessage } from '../errorMessage';
import { renderMarkdown } from '../agents/markdown';
import PickedText from '../agents/PickedText';
import { clockTime } from '../home/today';
import { requestPullComment } from '../pulls/PullOverview';
import { APPROVAL_NOTICE, type AppNotice } from '../notices/contracts';
import type { SettingsSection } from '../settings/routes';
import type { AgendaTargetDto, AssistantItemDto, AssistantReceiptDto, AssistantRowDto, AssistantViewDto } from '../types';
import AssistantList from './AssistantList';
import { ApprovalCard, NoticeCard, StopButton } from './Cards';
import DraftCard, { TaskDraftCard } from './DraftCard';
import { FileChips, sentFiles } from './MessageFiles';
import PreferenceOfferCard from './PreferenceOfferCard';
import RuleOfferCard from './RuleOfferCard';
import SlackSendCard from './SlackSendCard';
import CalendarOfferCard from './CalendarOfferCard';
import CommentOfferCard from './CommentOfferCard';
import StandardsOfferCard from './StandardsOfferCard';
import { DurableReportCard, ResultCard, type CardHost } from './ResultCards';
import { inDecision, laneOf, type ResultDigest } from './results';
import { answeredOffers, createdDrafts, endedTurns, inAnswerOrder, linkRefs, refFromHref, reportActivity } from './model';
import { approvePull, closePull, mergePull, type PullAction } from './pullActions';

/**
 * The items a conversation shows, in the order it reads: a message sent while a reply was written stands right above its own answer, and
 * what a task's report already tells as its activity stays inside that report.
 */
function shownItems(items: AssistantItemDto[], notices: AppNotice[]): AssistantItemDto[] {
  const activity = reportActivity(items, notices);
  const historical = new Set([...activity.values()].flat().map(item => item.id));
  return inAnswerOrder(items.filter(item => !historical.has(item.id)));
}

/**
 * One conversation's words, answers, receipts and reports, wherever it is read: the user's words, the Assistant's replies and cards, what
 * its actions did, and what the tasks it started raised. Links in a reply open where their item's work lives.
 */
/** Work in progress as Slate draws it: a spinning loader and the running light across its word. */
export function Working({ label, className = 'assistant-typing' }: { label: string; className?: string }) {
  return <span className={className} role="status">
    <span className="sh-spinner is-spinning"><LoaderCircle size={14} aria-hidden="true" /></span><span className="slate-shimmer">{label}</span>
  </span>;
}

export default function Transcript({ conversation, chat, notices, chatEnabled, turns = false, typing = false, onShow, onOpenReceipt, onSettings, onRetry, onRefresh,
  onAnswered, onOpenNotice, onClearNotice, onFailure }: {
  conversation: string;
  /** The conversation as last read. */
  chat: AssistantViewDto | null;
  /** The notices still waiting: a report shows its task's notice as that notice's own card while it lasts. */
  notices: AppNotice[];
  chatEnabled: boolean;
  /** Each turn of the Assistant's beside one sparkle tile, the user's own words standing alone, as a conversation window or page draws it. */
  turns?: boolean;
  /** The Assistant writing shows as three dots, as the design draws it, rather than as "Thinking". */
  typing?: boolean;
  onShow: (target: AgendaTargetDto) => void;
  onOpenReceipt: (receipt: AssistantReceiptDto) => void;
  onSettings: (section: SettingsSection) => void;
  onRetry: () => void;
  onRefresh: () => void;
  onAnswered: (noticeId: string) => void;
  onOpenNotice: (noticeId: string) => void;
  onClearNotice: (noticeId: string) => void;
  onFailure: (message: string) => void;
}) {
  const items = chat?.items ?? [];
  const running = chat?.running ?? false;
  const waitingIds = new Set(chat?.waiting ?? []);
  const shown = shownItems(items, notices);
  // A receipt a card's button left after a failed reply, or a task's report, does not end that exchange, so Retry stays on the failure.
  const lastExchange = shown.findLast(item => item.kind !== 'RECEIPT' && item.kind !== 'REPORT')?.id;
  const ended = endedTurns(items);
  const targets: Record<string, AgendaTargetDto> = {};
  for (const item of items) Object.assign(targets, item.targets);
  const drafts = createdDrafts(items);
  const offersAnswered = answeredOffers(items);
  // A reminder the Assistant set keeps Undo until its removal's receipt is in.
  const undone = new Set(items.flatMap(item => item.key?.startsWith(UNDONE_KEY) === true ? [item.key.slice(UNDONE_KEY.length)] : []));
  const undoReminder = (item: AssistantItemDto) => {
    void window.bridge.undoAssistantReminder(item.conversationId, item.id).then(onRefresh, (failure: unknown) => onFailure(errorMessage(failure)));
  };
  // Reply links carry refs, so they open where the item's work lives instead of as a web page.
  const openLink = (event: ReactMouseEvent) => {
    const anchor = event.target instanceof Element ? event.target.closest('a') : null;
    const ref = anchor === null ? null : refFromHref(anchor.getAttribute('href') ?? '');
    if (ref === null) return;
    event.preventDefault();
    if (ref in targets) onShow(targets[ref]);
  };
  // The user's own click on a task's card; the list shows it completed once the day is read again, and the card says why it could not.
  const completeTask = (target: AgendaTargetDto): Promise<void> => {
    if (target.id === null || target.workspaceId === null) return Promise.resolve();
    return window.bridge.completeAgentTask(target.id, target.workspaceId).then(onRefresh);
  };
  // The user's own click on a pull request's card: Comment opens it at its comment box, and the others act as its page's controls do.
  const actOnPull = (target: AgendaTargetDto, action: PullAction, head: string | null): Promise<void> => {
    if (target.repo === null || target.number === null) return Promise.resolve();
    if (action === 'comment') {
      requestPullComment(target.repo, target.number);
      onShow(target);
      return Promise.resolve();
    }
    // The conversation keeps a receipt of the click, as it does for the assistant's own actions; a lost receipt never undoes the click.
    const kept = (done: 'approve' | 'merge' | 'close') => Promise.resolve()
      .then(() => window.bridge.recordAssistantPullAction(conversation, `pr:${target.repo}#${target.number}`, done)).catch(() => {}).then(onRefresh);
    // A review draft the user wrote goes out from the pull request's own review, never from a one-click button.
    if (action === 'approve') return approvePull(target.repo, target.number, head, target.workspaceId ?? undefined).then(sent => sent ? kept('approve') : onShow(target));
    const acted = action === 'merge' ? mergePull(target.repo, target.number, head, target.workspaceId ?? undefined) : closePull(target.repo, target.number, target.workspaceId ?? undefined);
    return acted.then(() => kept(action));
  };
  // Only a task's latest report takes a reply; the earlier ones are its history.
  const latestReports = new Map<string, string>();
  for (const item of items.toSorted((left, right) => Date.parse(left.at) - Date.parse(right.at))) {
    const task = item.report?.target.id;
    if (task != null) latestReports.set(task, item.id);
  }
  // The user's words go straight to the report's task, with no model between; the receipt comes with the next read, a failure in the card.
  const replyOnReport = (itemId: string) => (text: string, key: string): Promise<void> =>
    window.bridge.replyFromAssistant(conversation, itemId, text, key).then(() => onRefresh());
  const reportEntry = (item: AssistantItemDto) => {
    const notice = notices.find(each => each.id === item.report?.noticeId);
    // Not while the task waits on an approval, which its card's buttons answer.
    const replyable = item.report?.target.kind === 'TASK' && latestReports.get(item.report?.target.id ?? '') === item.id && notice?.id.startsWith(APPROVAL_NOTICE) !== true;
    return <Report key={item.id} item={item} notice={notice} conversation={conversation} onAnswered={onAnswered} onOpenNotice={onOpenNotice}
      onClearNotice={onClearNotice} onShow={onShow} onReply={replyable ? replyOnReport(item.id) : undefined} />;
  };
  const entries: ReactNode[] = shown.map(item => item.kind === 'RECEIPT'
    ? <Receipt key={item.id} item={item} ended={ended.has(item.id)} onOpen={onOpenReceipt} onSettings={onSettings}
      onUndo={item.key?.startsWith(REMINDER_KEY) === true && !undone.has(item.key.slice(REMINDER_KEY.length)) ? () => undoReminder(item) : undefined} />
    : item.kind === 'REPORT'
      ? reportEntry(item)
      : <Entry key={item.id} item={item} waiting={waitingIds.has(item.id)} rows={chat?.rows ?? {}} drafts={drafts} offersAnswered={offersAnswered} model={chat?.model ?? null}
        retryable={chatEnabled && !running && item.id === lastExchange} onRetry={onRetry} onSettings={onSettings} onOpen={onShow} onComplete={completeTask}
        onPull={actOnPull} onRefresh={onRefresh} />);
  // Thinking stands under the message being answered, above any still waiting in line.
  const waitingFrom = shown.findIndex(item => waitingIds.has(item.id));
  const said = shown.map(item => item.kind !== 'USER');
  if (running) {
    const at = waitingFrom === -1 ? entries.length : waitingFrom;
    entries.splice(at, 0, typing
      ? <Working key="thinking" label="Writing" />
      : <Working key="thinking" label="Thinking" className="assistant-thinking" />);
    said.splice(at, 0, true);
  }
  if (!turns) return <div className="assistant-talk" onClickCapture={openLink} onAuxClickCapture={openLink}>{entries}</div>;
  const grouped: { assistant: boolean; nodes: ReactNode[] }[] = [];
  entries.forEach((node, index) => {
    const last = grouped.at(-1);
    if (said[index] && last?.assistant === true) last.nodes.push(node);
    else grouped.push({ assistant: said[index], nodes: [node] });
  });
  return (
    <div className="assistant-talk" onClickCapture={openLink} onAuxClickCapture={openLink}>
      {grouped.map((turn, index) => !turn.assistant ? <Fragment key={index}>{turn.nodes}</Fragment> : (
        <div key={index} className="assistant-zoom__turn">
          <span className="assistant-zoom__mark is-turn" aria-hidden="true"><Sparkle size={14} /></span>
          <div className="assistant-zoom__said">{turn.nodes}</div>
        </div>
      ))}
    </div>
  );
}

function Entry({ item, waiting, rows, drafts, offersAnswered, model, retryable, onRetry, onSettings, onOpen, onComplete, onPull, onRefresh }: {
  item: AssistantItemDto;
  /** A message still in line behind the reply being written. */
  waiting: boolean;
  rows: Record<string, AssistantRowDto>;
  /** The work items of the drafts the user already created, and the tasks of those they started. */
  drafts: ReadonlySet<string>;
  /** The offered rules and preferences the user already saved or left unsaved. */
  offersAnswered: ReadonlySet<string>;
  /** The model the assistant answers with, as the composer names it. */
  model: string | null;
  retryable: boolean;
  onRetry: () => void;
  onSettings: (section: SettingsSection) => void;
  onOpen: (target: AgendaTargetDto) => void;
  onComplete: (target: AgendaTargetDto) => Promise<void>;
  onPull: (target: AgendaTargetDto, action: PullAction, head: string | null) => Promise<void>;
  onRefresh: () => void;
}) {
  if (item.kind === 'USER') {
    return <>
      <div className="assistant-time">{clockTime(item.at)}</div>
      <div className={`agt-user${waiting ? ' is-waiting' : ''}`}><div className="agt-user__bubble" title={`Sent at ${clockTime(item.at)}`}>
        <FileChips files={sentFiles(item.files)} /><PickedText text={item.text} /></div></div>
      {item.target != null && <div className="assistant-waiting-note is-pointed" title="What the message was about"><Crosshair size={12} aria-hidden="true" />{item.target.label}</div>}
      {waiting && <div className="assistant-waiting-note"><Clock size={12} aria-hidden="true" />Answers after the current reply</div>}
    </>;
  }
  if (item.kind === 'REPLY') return <div className="assistant-reply">{renderMarkdown(linkRefs(item.text, item.targets))}</div>;
  if (item.kind === 'LIST') return <AssistantList item={item} rows={rows} onOpen={onOpen} onComplete={onComplete} onPull={onPull} />;
  if (item.kind === 'DRAFT') return <DraftCard item={item} created={item.draft !== null && drafts.has(item.draft.workItemId)} onCreated={onRefresh} onOpen={onOpen} />;
  if (item.kind === 'TASK_DRAFT') return <TaskDraftCard item={item} started={item.taskDraft != null && drafts.has(item.taskDraft.taskId)} onStarted={onRefresh} />;
  if (item.kind === 'RULE') return <RuleOfferCard item={item} answered={offersAnswered.has(item.id)} onAnswered={onRefresh} />;
  if (item.kind === 'PREFERENCE') return <PreferenceOfferCard item={item} answered={offersAnswered.has(item.id)} onAnswered={onRefresh} />;
  if (item.kind === 'STANDARDS') return <StandardsOfferCard item={item} answered={offersAnswered.has(item.id)} onAnswered={onRefresh} />;
  if (item.kind === 'SLACK') return <SlackSendCard item={item} answered={offersAnswered.has(item.id)} onAnswered={onRefresh} />;
  if (item.kind === 'CALENDAR') return <CalendarOfferCard item={item} answered={offersAnswered.has(item.id)} onAnswered={onRefresh} />;
  if (item.kind === 'COMMENT') return <CommentOfferCard item={item} answered={offersAnswered.has(item.id)} onAnswered={onRefresh} />;
  return (
    <div className="assistant-failure" role="status"
      title={item.notReady ? `${model ?? 'The Assistant'} answers through your Claude account. Sign in from Settings → Models.` : undefined}>
      <TriangleAlert size={14} aria-hidden="true" />
      <span>{item.text}</span>
      <span className="assistant-spacer" />
      {item.notReady && <Button variant="outline" size="sm" type="button" className="assistant-button" onClick={() => onSettings('models')}>Open Settings</Button>}
      {retryable && <Button variant="outline" size="sm" type="button" className="assistant-button" onClick={onRetry}><RotateCw size={12} aria-hidden="true" />Retry</Button>}
    </div>
  );
}

/** The results' digests and where their links go, for the reports the conversation shows inside the views. */
export const Digests = createContext<{ digests: ReadonlyMap<string, ResultDigest>; host: CardHost } | null>(null);

/**
 * What a task the conversation started or sent words to raised: while its notice lasts, that notice's own card, answered or opened in
 * place; after, the durable result and its evidence remain. A task's latest report takes a reply.
 */
function Report({ item, notice, conversation, onAnswered, onOpenNotice, onClearNotice, onShow, onReply }: {
  item: AssistantItemDto;
  notice: AppNotice | undefined;
  conversation: string;
  onAnswered: (id: string) => void;
  onOpenNotice: (id: string) => void;
  onClearNotice: (id: string) => void;
  onShow: (target: AgendaTargetDto) => void;
  onReply?: (text: string, key: string) => Promise<void>;
}) {
  const shared = useContext(Digests);
  const report = item.report;
  if (report === null) return null;
  // While its notice lasts, the report is that notice's own card; the card then answers, acts and replies itself.
  if (notice !== undefined && report.outcome === null) {
    const open = () => onOpenNotice(notice.id);
    const digest = shared?.digests.get(notice.id);
    const entry = notice.id.startsWith(APPROVAL_NOTICE)
      ? <ApprovalCard notice={notice} conversation={conversation} onAnswered={() => onAnswered(notice.id)} onOpen={open} />
      : inDecision(notice) ? <NoticeCard notice={notice} digest={digest} onOpen={open} onClear={() => onClearNotice(notice.id)} />
        : shared !== null ? <ResultCard notice={notice} lane={laneOf(notice, digest)} digest={digest} host={shared.host}>
          {report.assessment !== null && <div className="assistant-card__assessment">{report.assessment}</div>}
        </ResultCard>
          : <DurableReportCard report={report} text={item.text} onOpen={() => onShow(report.target)} />;
    return <div className="assistant-work-report">{entry}</div>;
  }
  // One key per report for its offer, so a second click reaches the task once.
  return <div className="assistant-work-report"><DurableReportCard report={report} text={item.text} onOpen={() => onShow(report.target)} onReply={onReply}
    onOffer={onReply === undefined ? undefined : words => onReply(words, `offer:${item.id}`)} /></div>;
}

// Twins of AssistantCalendar.REMINDER and UNDONE: a reminder's receipt, and the one its Undo leaves.
const REMINDER_KEY = 'reminder:';
const UNDONE_KEY = 'reminder-undo:';

const ACTED: Record<AssistantReceiptDto['operation'], LucideIcon> = {
  START_TASK: Play, ANSWER_APPROVAL: ShieldCheck, ANSWER_QUESTION: MessageSquareReply, REPLY_TO_TASK: Send, OPEN: ArrowUpRight, MARK_EPIC: Flag,
  ADD_TO_EPIC: ListPlus, CREATE_WORK_ITEM: SquarePlus, CREATE_EPIC: CircleDot, ACKNOWLEDGE: CheckCheck, SNOOZE: AlarmClock,
  MAKE_AGENDA: CalendarCheck, SAVE_RULE: ScrollText, SAVE_PREFERENCE: SquareLibrary, CLOSE_PULL_REQUEST: GitPullRequestClosed, MARK_READY: GitPullRequestArrow, RERUN_CHECKS: RefreshCw,
  REQUEST_REVIEW: UserPlus, SET_LABELS: Tag, COMMENT: MessageSquare, APPROVE: CircleCheck, EDIT_PULL_REQUEST: Pencil, MERGE: GitMerge,
  REOPEN_PULL_REQUEST: GitPullRequest, MARK_DRAFT: GitPullRequestDraft, UPDATE_BRANCH: GitCompareArrows, RENAME_BRANCH: GitBranch,
  POST_FINDINGS: MessageSquarePlus, FIX_FINDINGS: Wrench, DISMISS_FINDINGS: EyeOff, SEND_INVITE: CalendarPlus, MOVE_EVENT: CalendarClock, SEND_MAIL: Mail,
  REMIND: AlarmClock,
};

/**
 * What an action did, or why it did not, on one line, with the user's own words in its tooltip; then Stop for the turn it started in a
 * task until that turn ends, Settings to the switch that is off, and Open to where it acted, or to where to settle what refused it. A
 * refusal points down at the card's buttons when they are the way to do it.
 */
function Receipt({ item, ended, onOpen, onSettings, onUndo }: {
  item: AssistantItemDto;
  /** The turn it started has ended, as a later report or receipt in the conversation says. */
  ended: boolean;
  onOpen: (receipt: AssistantReceiptDto) => void;
  onSettings: (section: SettingsSection) => void;
  /** Takes back what it did, as a reminder the Assistant set; absent once taken back. */
  onUndo?: () => void;
}) {
  const receipt = item.receipt;
  if (receipt === null) return null;
  const { target, page, turnId, outcome, fix, words, detail } = receipt;
  // A reply to a task at work waits behind its turn, which its detail says.
  const Icon = outcome === 'FAILED' ? TriangleAlert : outcome === 'REFUSED' ? Ban
    : receipt.operation === 'REPLY_TO_TASK' && detail !== null ? ListEnd : ACTED[receipt.operation];
  // Exactly what was taken as the user's: what a task was sent, or what the assistant acted on.
  const tip = [item.text, words === null ? null : `“${words}”`, detail].filter(each => each !== null).join(' · ');
  return (
    <div className={`assistant-receipt${outcome === 'DONE' ? '' : ' is-refused'}`} title={tip}>
      <Icon className="assistant-receipt__icon" size={14} aria-hidden="true" />
      <div className="assistant-receipt__text">
        <span className="assistant-receipt__lead">{item.text}</span>{detail !== null && ` · ${detail}`}{fix === 'BUTTONS' && <ArrowDown className="assistant-receipt__down" size={12} aria-hidden="true" />}
      </div>
      {turnId !== null && !ended && <StopButton turnId={turnId} />}
      {fix === 'SETTINGS' && <Button variant="outline" size="sm" type="button" className="assistant-button" onClick={() => onSettings('features')}>Settings</Button>}
      {(outcome === 'DONE' || fix === 'OPEN') && (target !== null || page !== null) && <Button variant="outline" size="sm" type="button" className="assistant-button" onClick={() => onOpen(receipt)}>Open</Button>}
      {onUndo !== undefined && <Button variant="outline" size="sm" type="button" className="assistant-button" onClick={onUndo}><Undo2 size={12} aria-hidden="true" />Undo</Button>}
    </div>
  );
}
