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
import { relativeTime } from '@shifting/ui/relativeTime';
import { ArrowLeft, Check, ExternalLink, GitMerge, GitPullRequest, GitPullRequestClosed, GitPullRequestDraft, Link, MessageSquareShare, MessagesSquare, Pencil, Pin, PinOff, RefreshCw, Users } from 'lucide-react';
import { useEffect, useRef, useState, type ComponentProps, type ReactNode } from 'react';
import { pullRef } from '../assistant/pointTargets';
import { errorMessage } from '../errorMessage';
import { pullRequestAttentionKey } from '../home/attention';
import { useShareToChat } from '../chat/ShareToChat';
import type { MoreChoice } from '../home/MoreMenu';
import { setPinned, usePinnedItems } from '../home/pinned';
import { recordAttentionAction } from '../home/useAttentionVisit';
import { useLearnFromPull } from '../memory/useLearnFromPull';
import { useReplayReview } from '../memory/useReplayReview';
import RepoCrumb from '../RepoCrumb';
import { pullCard } from '../starred/StarButton';
import StatusMenu, { type StatusChoice } from '../StatusMenu';
import Toast from '../Toast';
import type { PullRequestDetailDto, PullRequestDto } from '../types';
import UserAvatar from '../UserAvatar';
import WorkHeader, { type WorkChoice } from '../WorkHeader';
import { linkIssueNumbers } from './MarkdownBody';
import { checkTotals, isQueued } from './MergeBox';
import { CheckCounts } from './PrChips';
import type { PullDetailUpdater } from './pullDetail';
import { useProviderName, usePullRequestBridge } from './PullRequestWorkspace';
import { PullRequestStateIcon } from './PullRequestStateIcon';
import { useViewer } from './useViewer';

export const STATUSES: Record<DisplayState, StatusChoice> = {
  Draft: { id: 'draft', label: 'Draft', icon: <GitPullRequestDraft aria-hidden="true" />, tone: 'draft' },
  Open: { id: 'open', label: 'Open', icon: <GitPullRequest aria-hidden="true" />, tone: 'open' },
  Queued: { id: 'open', label: 'Queued', icon: <GitPullRequest aria-hidden="true" />, tone: 'queued' },
  Closed: { id: 'closed', label: 'Closed', icon: <GitPullRequestClosed aria-hidden="true" />, tone: 'closed' },
  Merged: { id: 'merged', label: 'Merged', icon: <GitMerge aria-hidden="true" />, tone: 'merged' },
};
/** What a pull request can be made; a merge cannot be undone. */
export const SETTABLE = [STATUSES.Draft, STATUSES.Open, STATUSES.Closed];

/** The pull request's name, across the header, with its number after it. */
function PullHeading({ title, repo, number }: { title: string; repo: string; number: number }) {
  return <h1 className="work-head__title"><span title={title}>{linkIssueNumbers(title, repo, true)}</span><span className="work-head__number">{` #${number}`}</span></h1>;
}

/** Whether the conversation shows its private threads, which the menu turns on and off while that view is open. */
export type PrivateThreadsChoice = { show: boolean; hidden: number; toggle: () => void };

/** What the page the header is on adds to it: the controls and the row of views, which belong to the page. */
export type PullHeaderHost = Pick<ComponentProps<typeof WorkHeader>, 'beside' | 'compact' | 'heading' | 'act' | 'details' | 'views' | 'actions'> & {
  /** More about the pull request, such as a review to submit. */
  choices?: MoreChoice[];
  /** About the task, on a page that has no bar of its own for it. */
  taskChoices?: (MoreChoice & { title?: string })[];
};

type Props = PullHeaderHost & {
  pr: PullRequestDto;
  detail: PullRequestDetailDto | null;
  workspaceId?: string;
  threads?: PrivateThreadsChoice | null;
  refreshing: boolean;
  onRefresh: () => Promise<void>;
  onDetailUpdate: PullDetailUpdater;
};

/** A pull request's header, over its page and beside its task alike. The caller keys it by the pull request. */
export default function PullRequestHeader(props: Props): React.JSX.Element {
  const { detail } = props;
  return detail === null ? <PullHeader {...props} title={<PullHeading title={props.pr.title} repo={props.pr.repo} number={props.pr.number} />} changes={[]}
    status={<StatusMenu current={STATUSES[displayState(props.pr, null)]} choices={[]} onPick={() => {}} />} />
    : <LoadedHeader {...props} detail={detail} />;
}

/** What needs the pull request's detail, which is changing it. */
function LoadedHeader({ detail, ...props }: Props & { detail: PullRequestDetailDto }) {
  const { pr, workspaceId, onDetailUpdate, onRefresh, beside, heading } = props;
  const viewerLogin = useViewer(true)?.login;
  const authored = pr.origin === 'AUTHORED' || (viewerLogin !== undefined && detail.author?.toLowerCase() === viewerLogin.toLowerCase());
  const title = usePullTitle(pr, detail, onDetailUpdate);
  const state = displayState(pr, detail);
  const canChange = detail.viewerCanWrite || authored;
  const status = usePullStatus(detail, onDetailUpdate, onRefresh);
  const learn = useLearnFromPull(workspaceId, detail.repo, detail.number);
  const replay = useReplayReview(workspaceId, detail.repo, detail.number);
  const choices: Record<OverviewAction, MoreChoice | null> = { learn: learn.choice, replay: replay.choice };
  // The title is changed where it shows, which a page's header does not while another view is open.
  const changes = [beside || heading != null ? title.choice : null,
    ...overviewActions(state, workspaceId !== undefined).map(id => choices[id])].filter(choice => choice !== null);
  return <><PullHeader {...props} compact={props.compact && !title.editing} detail={detail} title={title.node} changes={changes}
    status={<StatusMenu current={STATUSES[state]} choices={canChange && state !== 'Merged' ? SETTABLE : []} busy={status.busy} onPick={status.set} />} />{status.toast}{learn.toast}{replay.toast}</>;
}

function PullHeader({ pr, detail, workspaceId, threads, refreshing, onRefresh, title, status, changes, choices, taskChoices, ...host }: Omit<Props, 'onDetailUpdate'> & {
  title: ReactNode;
  status: ReactNode;
  changes: MoreChoice[];
}) {
  const provider = useProviderName();
  const bridge = usePullRequestBridge();
  const name = detail?.title ?? pr.title;
  const url = detail?.htmlUrl ?? pr.htmlUrl;
  const key = pullRequestAttentionKey(pr);
  const pinned = usePinnedItems().some(item => item.key === key);
  const state = displayState(pr, detail);
  const author = detail?.author ?? pr.author;
  const created = detail?.createdAt ?? pr.createdAt;
  const base = detail?.baseRef ?? null;
  const branch = detail?.headRef ?? pr.headRef ?? null;
  const reviewers = detail?.reviewers ?? [];
  const { share, asking } = useShareToChat();
  const menu: WorkChoice[] = [
    { id: 'open', label: `Open on ${provider}`, icon: <ExternalLink aria-hidden="true" />, hint: '', run: () => { void bridge.openInAppBrowser(url, undefined, true); } },
    { id: 'copy', label: 'Copy link', icon: <Link aria-hidden="true" />, hint: '', run: () => { void navigator.clipboard.writeText(url); } },
    ...share === null || provider !== 'GitHub' ? [] : [{ id: 'share', label: 'Share to chat', icon: <MessageSquareShare aria-hidden="true" />, hint: '', run: () => share(url, `#${pr.number} ${name}`) }],
    { id: 'pin', label: pinned ? 'Unpin' : 'Pin to the work list', icon: pinned ? <PinOff aria-hidden="true" /> : <Pin aria-hidden="true" />, hint: '',
      run: () => setPinned({ key, title: name, reference: `${pr.repo} #${pr.number}`, target: { kind: 'pull', repo: pr.repo, number: pr.number, workspaceId } }, !pinned) },
    ...changes,
    ...threads == null ? [] : [{ id: 'threads', label: threads.show ? 'Hide private threads' : 'Show private threads', icon: <MessagesSquare aria-hidden="true" />,
      hint: !threads.show && threads.hidden > 0 ? `${threads.hidden} hidden` : '', run: threads.toggle }],
    ...choices ?? [],
    { id: 'refresh', label: 'Refresh', icon: <RefreshCw aria-hidden="true" />, hint: refreshing ? 'Refreshing…' : '', disabled: refreshing, run: () => { void onRefresh(); } },
  ].map(choice => ({ ...choice, section: 'Pull request' as const }));
  // Put away, the details leave their two counts in this line.
  const folded = host.details?.shown !== true;
  const mark = <PullRequestStateIcon pullRequest={{ state: state === 'Merged' || state === 'Closed' ? state.toLowerCase() : 'open', draft: state === 'Draft', queued: state === 'Queued' }} size={16} />;
  return <>{asking}<WorkHeader {...host} star={pullCard(pr, name, workspaceId)}
    point={{ kind: 'pull', ref: pullRef(pr.repo, pr.number), label: `#${pr.number} ${name}` }}
    title={title}
    menu={[...menu, ...(taskChoices ?? []).map(choice => ({ ...choice, section: 'Task' as const }))]}
    lead={host.beside ? <span className="work-head__lead">
      {author && <UserAvatar login={author} avatarUrl={detail?.authorAvatarUrl ?? pr.authorAvatarUrl} size={20} />}
      <RepoCrumb repo={pr.repo} size={16} radius={4} className="work-fact work-fact--repo" workspaceId={workspaceId} />
      {created !== null && <time dateTime={created} title={created}>{relativeTime(created)}</time>}
    </span> : <span className="work-head__where">
      {mark}<RepoCrumb repo={pr.repo} label={pr.repo.slice(pr.repo.lastIndexOf('/') + 1)} size={16} className="work-head__repo" workspaceId={workspaceId} />
      <span className="work-head__here" title={name}>{name}</span>
    </span>}
    mark={mark}
    facts={<>
      {status}
      {branch !== null && <span className="work-fact work-fact--branches">{base !== null && <><BranchName name={base} /><ArrowLeft aria-hidden="true" /></>}<BranchName name={branch} /></span>}
      {folded && detail !== null && detail.checkRuns.length > 0 && <button type="button" className="work-sum" title="Checks" onClick={host.details?.onToggle}><CheckCounts checks={checkTotals(detail.checkRuns)} failedFirst /></button>}
      {folded && reviewers.length > 0 && <button type="button" className="work-sum" title="Reviewers who approved" onClick={host.details?.onToggle}>
        <Users aria-hidden="true" />{reviewers.filter(reviewer => reviewer.state.toUpperCase() === 'APPROVED').length}/{reviewers.length}</button>}
    </>} /></>;
}

/** How many lines the pull request adds and removes, at the end of its views. */
export function LineDelta({ additions, deletions }: { additions: number; deletions: number }) {
  return <span className="work-delta" title="Lines added and removed"><span>+{additions}</span><span>−{deletions}</span></span>;
}

/** The head branch, which a press copies. A long name is cut at its start, so its distinctive end stays in view. */
export function BranchName({ name }: { name: string }) {
  const [copied, setCopied] = useState(false);
  useEffect(() => {
    if (!copied) return;
    const timer = window.setTimeout(() => setCopied(false), 1_500);
    return () => window.clearTimeout(timer);
  }, [copied]);
  return <button type="button" className="work-fact__copy" aria-label={copied ? 'Copied' : `Copy branch name ${name}`} title={copied ? 'Copied' : `Copy ${name}`}
    onClick={() => { void navigator.clipboard.writeText(name).then(() => setCopied(true), () => {}); }}>
    <code><bdi>{name}</bdi></code>{copied && <Check aria-hidden="true" />}
  </button>;
}

type DisplayState = 'Open' | 'Draft' | 'Queued' | 'Merged' | 'Closed';

export function displayState(pr: PullRequestDto, detail: PullRequestDetailDto | null): DisplayState {
  // A task's list hears what its agent changed before the page reads it again, and a folded page reads nothing.
  const { state, draft } = detail === null || Date.parse(pr.updatedAt) > Date.parse(detail.updatedAt ?? '') ? pr : detail;
  return state === 'merged' ? 'Merged' : state === 'closed' ? 'Closed' : draft ? 'Draft' : detail !== null && isQueued(detail.recentActivity) ? 'Queued' : 'Open';
}

export type OverviewAction = 'learn' | 'replay';

/** What the menu can do to the pull request itself, in order. */
export function overviewActions(displayState: string, contributors: boolean): OverviewAction[] {
  return [
    ...contributors && (displayState === 'Merged' || displayState === 'Closed') ? ['learn' as const] : [],
    ...contributors && displayState === 'Merged' ? ['replay' as const] : [],
  ];
}

/** Makes the pull request a draft, open or closed on its host. A closed one opens again as it was, then takes the state asked for. */
export function usePullStatus(detail: PullRequestDetailDto, onDetailUpdate: PullDetailUpdater, onRefresh: () => Promise<void>): { set: (choice: Pick<StatusChoice, 'id'>) => void; busy: boolean; toast: ReactNode } {
  const bridge = usePullRequestBridge();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<{ id: number; text: string } | null>(null);
  const { repo, number } = detail;
  const set = async (id: string) => {
    const closed = detail.state?.toLowerCase() === 'closed';
    const draft = id === 'draft';
    const write = async (act: (repo: string, number: number) => Promise<void>, change: Partial<PullRequestDetailDto>) => {
      await act(repo, number);
      onDetailUpdate(repo, number, current => ({ ...current, ...change }));
    };
    setBusy(true);
    try {
      if (id === 'closed') await write(bridge.closePr, { state: 'closed' });
      else {
        if (closed) await write(bridge.reopenPr, { state: 'open' });
        if (detail.draft !== draft) await write(draft ? bridge.convertPrToDraft : bridge.markPrReadyForReview, { draft });
      }
      recordAttentionAction(pullRequestAttentionKey(detail), 'update');
      await onRefresh();
    }
    catch (failure) {
      setError({ id: Date.now(), text: errorMessage(failure) });
    }
    finally {
      setBusy(false);
    }
  };
  return {
    set: choice => { void set(choice.id); }, busy,
    toast: error !== null && <Toast key={error.id} text={error.text} onDismiss={() => setError(null)} />,
  };
}

/** The pull request's title and, for whoever may change it, the menu's choice that turns it into an editor. */
export function usePullTitle(pr: PullRequestDto, detail: PullRequestDetailDto, onDetailUpdate: PullDetailUpdater): { node: ReactNode; editing: boolean; choice: MoreChoice | null } {
  const bridge = usePullRequestBridge();
  const title = detail.title ?? pr.title;
  const canEdit = detail.viewerCanWrite || pr.origin === 'AUTHORED';
  const [edit, setEdit] = useState<{ base: string; draft: string } | null>(null);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const writeInFlight = useRef(false);
  const nextTitle = edit?.draft.trim() ?? '';

  const cancel = () => {
    if (writeInFlight.current) return;
    setEdit(null);
    setError(null);
  };
  const save = async () => {
    if (!canEdit || edit === null || !nextTitle || nextTitle === title || writeInFlight.current) return;
    if (title !== edit.base) {
      setError('The title changed while you were editing. Reopen the editor to use the latest version.');
      return;
    }
    writeInFlight.current = true;
    setSaving(true);
    setError(null);
    try {
      await bridge.updatePrTitle(detail.repo, detail.number, nextTitle);
      onDetailUpdate(detail.repo, detail.number, current => ({ ...current, title: nextTitle }));
      recordAttentionAction(pullRequestAttentionKey(detail), 'update');
      setEdit(null);
    }
    catch (failure) {
      setError(`Could not update title. ${errorMessage(failure)}`);
    }
    finally {
      writeInFlight.current = false;
      setSaving(false);
    }
  };

  return {
    editing: edit !== null,
    choice: canEdit ? { id: 'title', label: 'Edit title', icon: <Pencil aria-hidden="true" />, hint: '', disabled: edit !== null, run: () => {
      setEdit({ base: title, draft: title });
      setError(null);
    } } : null,
    node: edit === null ? <PullHeading title={title} repo={detail.repo} number={detail.number} /> : <form className="pr-title-editor" onSubmit={event => { event.preventDefault(); void save(); }}>
      <textarea aria-label="Pull request title" value={edit.draft} disabled={saving} autoFocus required rows={3}
        onChange={event => setEdit({ ...edit, draft: event.target.value.replace(/[\r\n]+/g, ' ') })}
        onKeyDown={event => {
          if (event.key === 'Escape') { event.preventDefault(); cancel(); }
          if (event.key === 'Enter' && !event.nativeEvent.isComposing) { event.preventDefault(); void save(); }
        }} />
      <div className="pr-description-editor__actions">
        <button type="button" disabled={saving} onClick={cancel}>Cancel</button>
        <button className="is-primary" type="submit" disabled={saving || !canEdit || !nextTitle || nextTitle === title}>
          {saving ? 'Saving…' : 'Save'}
        </button>
      </div>
      {error && <div className="pr-title-editor__error" role="alert">{error}</div>}
    </form>,
  };
}
