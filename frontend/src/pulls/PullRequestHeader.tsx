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
import { StateBadge, type WorkLineageNode } from '@shifting/ui/slate';
import { ArrowLeft, Check, ExternalLink, GitPullRequestDraft, Link, MessagesSquare, Pencil, Pin, PinOff, RefreshCw } from 'lucide-react';
import { useEffect, useRef, useState, type ComponentProps, type ReactNode } from 'react';
import { taskInputs } from '../agents/lineage';
import { WorkRelation, type useRelatedPullRequests } from '../agents/RelatedPullRequests';
import { pullRef } from '../assistant/pointTargets';
import { errorMessage } from '../errorMessage';
import { openActivityLink, parseGitHubReference } from '../githubReference';
import { pullRequestAttentionKey } from '../home/attention';
import type { MoreChoice } from '../home/MoreMenu';
import { setPinned, usePinnedItems } from '../home/pinned';
import { recordAttentionAction } from '../home/useAttentionVisit';
import { useLearnFromPull } from '../memory/useLearnFromPull';
import { useReplayReview } from '../memory/useReplayReview';
import type { ReferenceCardItem } from '../ReferenceCard';
import RepoCrumb from '../RepoCrumb';
import { pullCard } from '../starred/StarButton';
import Toast from '../Toast';
import type { AgentTaskDto, PullRequestDetailDto, PullRequestDto, RelatedPullRequestDto } from '../types';
import UserAvatar from '../UserAvatar';
import WorkHeader, { type WorkChoice } from '../WorkHeader';
import { linkIssueNumbers, loadPreview, referenceCardItem } from './MarkdownBody';
import { checkTotals, isQueued } from './MergeBox';
import { CheckCounts } from './PrChips';
import type { PullDetailUpdater } from './pullDetail';
import { useProviderName, usePullRequestBridge } from './PullRequestWorkspace';
import { PullRequestIcon } from './PullRowItem';
import { useViewer } from './useViewer';

const STATE_BADGES = { Open: 'open', Draft: 'draft', Merged: 'merged', Closed: 'closed' } as const;

/** The pull request's name, across the header, with its number after it. */
function PullHeading({ title, repo, number }: { title: string; repo: string; number: number }) {
  return <h1 className="work-head__title"><span title={title}>{linkIssueNumbers(title, repo, true)}</span><span className="work-head__number">{` #${number}`}</span></h1>;
}

/** What started the work: the issues the description says it closes, then what its task was started from. */
function useStartedFrom(detail: PullRequestDetailDto, url: string, task: AgentTaskDto | null): WorkLineageNode[] {
  const started = task === null ? [] : taskInputs(task);
  const closes = [...new Set([...(detail.body ?? '').matchAll(CLOSES)].map(match => Number(match[1])))]
    .filter(number => !started.some(input => input.label === `#${number}`))
    .map(number => ({ number, href: url.replace(/\/pull\/\d+.*$/, `/issues/${number}`) }));
  const issues = useLinkedIssues(closes.map(({ href }) => href));
  return [
    ...closes.map(({ number, href }) => ({ kind: 'issue' as const, label: `#${number}`, title: issues[href]?.title, onOpen: () => { void openActivityLink(href); } })),
    ...started,
  ];
}

/** Whether the conversation shows its private threads, which the menu turns on and off while that view is open. */
export type PrivateThreadsChoice = { show: boolean; hidden: number; toggle: () => void };

/** What the page the header is on adds to it: the controls that belong to the page, not to the pull request. */
export type PullHeaderHost = {
  compact: boolean;
  panes?: ComponentProps<typeof WorkHeader>['panes'];
  /** The task that made the pull request, with a way to show it. */
  task: AgentTaskDto | null;
  onOpenTask?: () => void;
  related: ReturnType<typeof useRelatedPullRequests>;
  onPickRelated: (item: RelatedPullRequestDto) => void;
  /** The work's own repository, which its other pull requests are named from; this one's unless the page says otherwise. */
  ownRepo?: string;
  /** More about the pull request, such as the task its button does not start. */
  choices?: MoreChoice[];
  taskChoices?: (MoreChoice & { title?: string })[];
  /** Marks beside the facts, such as the task this one waits on. */
  marks?: ReactNode;
  live?: ReactNode;
  actions?: ReactNode;
  /** The task's name while it is being changed, in the title's place. */
  renaming?: ReactNode;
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
  return detail === null ? <PullHeader {...props} title={<PullHeading title={props.pr.title} repo={props.pr.repo} number={props.pr.number} />} inputs={[]} changes={[]} />
    : <LoadedHeader {...props} detail={detail} />;
}

/** What needs the pull request's detail: changing it, and what its description says it closes. */
function LoadedHeader({ detail, ...props }: Props & { detail: PullRequestDetailDto }) {
  const { pr, workspaceId, onDetailUpdate, onRefresh } = props;
  const viewerLogin = useViewer(true)?.login;
  const authored = pr.origin === 'AUTHORED' || (viewerLogin !== undefined && detail.author?.toLowerCase() === viewerLogin.toLowerCase());
  const title = usePullTitle(pr, detail, onDetailUpdate);
  const draft = useDraftToggle(detail, onDetailUpdate, onRefresh);
  const learn = useLearnFromPull(workspaceId, detail.repo, detail.number);
  const replay = useReplayReview(workspaceId, detail.repo, detail.number);
  const inputs = useStartedFrom(detail, detail.htmlUrl ?? pr.htmlUrl, props.task);
  const choices: Record<OverviewAction, MoreChoice | null> = { draft: draft.choice, learn: learn.choice, replay: replay.choice };
  const changes = [title.choice, ...overviewActions(displayState(pr, detail), detail.viewerCanWrite || authored, workspaceId !== undefined).map(id => choices[id])]
    .filter(choice => choice !== null);
  return <><PullHeader {...props} detail={detail} title={title.node} inputs={inputs} changes={changes} />{draft.toast}{learn.toast}{replay.toast}</>;
}

function PullHeader({ pr, detail, workspaceId, threads, refreshing, onRefresh, title, inputs, changes, ...host }: Omit<Props, 'onDetailUpdate'> & {
  title: ReactNode;
  inputs: WorkLineageNode[];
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
  const base = detail?.baseRef ?? null;
  const branch = detail?.headRef ?? pr.headRef ?? null;
  const { related, task } = host;
  const menu: WorkChoice[] = [
    { id: 'open', label: `Open on ${provider}`, icon: <ExternalLink aria-hidden="true" />, hint: '', run: () => { void bridge.openInAppBrowser(url, undefined, true); } },
    { id: 'copy', label: 'Copy link', icon: <Link aria-hidden="true" />, hint: '', run: () => { void navigator.clipboard.writeText(url); } },
    { id: 'pin', label: pinned ? 'Unpin' : 'Pin to the work list', icon: pinned ? <PinOff aria-hidden="true" /> : <Pin aria-hidden="true" />, hint: '',
      run: () => setPinned({ key, title: name, reference: `${pr.repo} #${pr.number}`, target: { kind: 'pull', repo: pr.repo, number: pr.number, workspaceId } }, !pinned) },
    ...changes,
    ...threads == null ? [] : [{ id: 'threads', label: threads.show ? 'Hide private threads' : 'Show private threads', icon: <MessagesSquare aria-hidden="true" />,
      hint: !threads.show && threads.hidden > 0 ? `${threads.hidden} hidden` : '', run: threads.toggle }],
    ...host.choices ?? [],
    { id: 'refresh', label: 'Refresh', icon: <RefreshCw aria-hidden="true" />, hint: refreshing ? 'Refreshing…' : '', disabled: refreshing, run: () => { void onRefresh(); } },
  ].map(choice => ({ ...choice, section: 'Pull request' as const }));
  return <WorkHeader compact={host.compact} panes={host.panes} star={pullCard(pr, name, workspaceId)} actions={host.actions} live={host.live}
    point={{ kind: 'pull', ref: pullRef(pr.repo, pr.number), label: `#${pr.number} ${name}` }}
    title={host.renaming ?? title}
    menu={[...menu, ...(host.taskChoices ?? []).map(choice => ({ ...choice, section: 'Task' as const }))]}
    facts={<>
      {state === 'Queued' ? <StateBadge size="sm" className="bg-warning text-warning-foreground">Queued</StateBadge> : <StateBadge size="sm" state={STATE_BADGES[state]} />}
      {author && <span className="work-fact work-fact--author"><UserAvatar login={author} avatarUrl={detail?.authorAvatarUrl ?? pr.authorAvatarUrl} size={20} showLogin /></span>}
      <RepoCrumb repo={pr.repo} size={16} radius={4} className="work-fact work-fact--repo" workspaceId={workspaceId} />
      {branch !== null && <span className="work-fact work-fact--branches">{base !== null && <><code>{base}</code><ArrowLeft aria-hidden="true" /></>}<BranchName name={branch} /></span>}
      {detail !== null && detail.checkRuns.length > 0 && <CheckCounts checks={checkTotals(detail.checkRuns)} failedFirst />}
      <WorkRelation inputs={inputs} task={task === null ? null : { title: task.title, onOpen: host.onOpenTask }} items={related.items}
        current={{ repo: pr.repo, number: pr.number }} ownRepo={host.ownRepo ?? pr.repo} onPick={host.onPickRelated} onLink={related.link} onUnlink={related.unlink} />
      {host.marks}
    </>} />;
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

type DisplayState = keyof typeof STATE_BADGES | 'Queued';

function displayState(pr: PullRequestDto, detail: PullRequestDetailDto | null): DisplayState {
  // A task's list hears what its agent changed before the page reads it again, and a folded page reads nothing.
  const { state, draft } = detail === null || Date.parse(pr.updatedAt) > Date.parse(detail.updatedAt ?? '') ? pr : detail;
  return state === 'merged' ? 'Merged' : state === 'closed' ? 'Closed' : draft ? 'Draft' : detail !== null && isQueued(detail.recentActivity) ? 'Queued' : 'Open';
}

export type OverviewAction = 'draft' | 'learn' | 'replay';

/** What the menu can do to the pull request itself, in order. */
export function overviewActions(displayState: string, canChange: boolean, contributors: boolean): OverviewAction[] {
  return [
    ...(displayState === 'Draft' || displayState === 'Open') && canChange ? ['draft' as const] : [],
    ...contributors && (displayState === 'Merged' || displayState === 'Closed') ? ['learn' as const] : [],
    ...contributors && displayState === 'Merged' ? ['replay' as const] : [],
  ];
}

/** Marks a draft ready for review, or converts an open pull request back to a draft. */
export function useDraftToggle(detail: PullRequestDetailDto, onDetailUpdate: PullDetailUpdater, onRefresh: () => Promise<void>): { choice: MoreChoice; toast: ReactNode } {
  const bridge = usePullRequestBridge();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<{ id: number; text: string } | null>(null);
  const draft = detail.draft;
  const toggle = async () => {
    setBusy(true);
    try {
      if (draft) await bridge.markPrReadyForReview(detail.repo, detail.number);
      else await bridge.convertPrToDraft(detail.repo, detail.number);
      onDetailUpdate(detail.repo, detail.number, current => ({ ...current, draft: !draft }));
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
    choice: { id: 'draft', label: draft ? 'Ready for review' : 'Convert to draft', icon: draft ? <PullRequestIcon /> : <GitPullRequestDraft aria-hidden="true" />,
      hint: '', disabled: busy, run: () => { void toggle(); } },
    toast: error !== null && <Toast key={error.id} text={error.text} onDismiss={() => setError(null)} />,
  };
}

/** Fixes #12, Closes #3: the issues a description says it closes, as GitHub reads them. */
const CLOSES = /\b(?:close[sd]?|fix(?:e[sd])?|resolve[sd]?)\s+#(\d+)\b/gi;

/** What each linked issue is called and whether it is open, by its link. The description's own links to them share the same reads. */
function useLinkedIssues(hrefs: string[]): Partial<Record<string, ReferenceCardItem>> {
  const [issues, setIssues] = useState<Partial<Record<string, ReferenceCardItem>>>({});
  const key = hrefs.join(' ');
  useEffect(() => {
    let live = true;
    for (const href of key.split(' ')) {
      const reference = parseGitHubReference(href);
      if (reference === null) continue;
      void loadPreview(reference).then(preview => {
        if (live && preview !== null) setIssues(current => ({ ...current, [href]: referenceCardItem(reference, preview) }));
      });
    }
    return () => { live = false; };
  }, [key]);
  return issues;
}

/** The pull request's title and, for whoever may change it, the menu's choice that turns it into an editor. */
function usePullTitle(pr: PullRequestDto, detail: PullRequestDetailDto, onDetailUpdate: PullDetailUpdater): { node: ReactNode; choice: MoreChoice | null } {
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
