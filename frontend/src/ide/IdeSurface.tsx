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
import { pendingCommentScope } from '../pulls/pendingReviewComment';
import { findingInResults } from '../pulls/agent-review/model';
import { noteBlock } from '../agents/pageBlocks';
import { prepareAgentInput } from '../agents/preparedInput';
import { useEffect, useRef, useState } from 'react';
import LogoLoading from '../LogoLoading';
import IdeCostNotice from './IdeCostNotice';
import { useFindingActions } from '../pulls/agent-review/useFindingActions';
import { PLACEHOLDER_REVIEW } from '../pulls/PullChanges';
import type { AgentReviewDto } from '../pulls/agent-review/contracts';
import type { CodeHostRef } from '../pulls/code-tests/contracts';
import type { CodeCommentsOptions } from '../pulls/code-tests/useCodeComments';
import type { GitHubCodeSnippetRequest, AgentTaskDto, HostingServerDto, InlineReviewCommentDto, PartProgress, PullReactionContent, PullRequestDetailDto } from '../types';
import type { IdeContext, IdeRequest, IdeUnsavedChanges } from './contracts';
import { routedPullRequestBridge, useHostingPresentation } from '../pulls/PullRequestWorkspace';
import { useFocusBreakSurface } from '../focus/background';
import { errorMessage } from '../errorMessage';
import { placeCovered } from '../placeCovered';
import { bytes } from '../resources/model';

export type IdeSurfaceProps = {
  host: CodeHostRef;
  active: boolean;
  review: AgentReviewDto | null;
  task: AgentTaskDto | null;
  detail?: PullRequestDetailDto | null;
  comments?: CodeCommentsOptions;
  onReviewChange: (review: AgentReviewDto) => void;
  onUnsavedChange?: (changes: IdeUnsavedChanges) => void;
  /** Brings the conversation holding a prepared draft into view; false when this page does not show that conversation. */
  onAgentDraft?: (taskId: string) => boolean;
  startRequested?: boolean;
};

function contextOf(props: IdeSurfaceProps, findings: ReturnType<typeof useFindingActions>, server: HostingServerDto | undefined): IdeContext {
  const { comments } = props;
  return {
    host: props.host, review: props.review, task: props.task, detail: props.detail ?? null, server, findingBusy: findings.busy, findingError: findings.error,
    comments: comments === undefined ? undefined : {
      repo: comments.repo, number: comments.number, workspaceId: comments.workspaceId, accountId: comments.accountId, canReview: comments.canReview,
      viewer: comments.viewer, pending: comments.pending, askAgent: comments.onAskAgent !== undefined, openFinding: comments.onOpenFindingInReview !== undefined,
      threads: { activities: comments.threads.activities, pr: comments.threads.pr, workspaceId: comments.threads.workspaceId, unavailable: comments.threads.unavailable },
      localReview: { threads: comments.localReview.threads, disabledReason: comments.localReview.disabledReason, learningDisabledReason: comments.localReview.learningDisabledReason },
    },
  };
}

/** Only actions already validated by main's closed task/context policy reach these existing callbacks. */
async function handleRequest(props: IdeSurfaceProps, request: IdeRequest, findings: ReturnType<typeof useFindingActions>): Promise<unknown> {
  const { comments, host, review } = props;
  const args = request.args;
  if (request.method.startsWith('finding.')) {
    const finding = review?.findings.find(item => item.id === args[0] && findingInResults(review, item));
    if (!finding) throw new Error('The finding is no longer available');
    switch (request.method) {
      case 'finding.ask': return findings.actions.onAsk(finding, args[1] as string);
      case 'finding.resolve': return findings.actions.onResolve(finding, args[1] as string, args[2] as boolean | undefined);
      case 'finding.reopen': return findings.actions.onReopen(finding);
      case 'finding.add': return findings.actions.onAddToReview(finding);
      case 'finding.post': return findings.actions.onPostNow(finding, args[1] as string);
      case 'finding.editDraft': return findings.actions.onEditDraft(finding, args[1] as string, args[2] as number);
      case 'finding.remove': return findings.actions.onRemoveFromReview(finding);
      case 'finding.fix': return findings.actions.onRequestFix?.(finding, args[1] as string);
    }
  }
  if (request.method.startsWith('github.')) {
    if (!comments) throw new Error('Review actions are no longer available');
    switch (request.method) {
      case 'github.post': return routedPullRequestBridge(window.bridge, comments.workspaceId)
        .postPrReviewComment(comments.repo, comments.number, args[2] as InlineReviewCommentDto, args[3] as string);
      case 'github.reply': return window.bridge.replyToReviewComment(comments.repo, comments.number, args[2] as number, args[3] as string, comments.workspaceId);
      case 'github.resolve': return window.bridge.setReviewThreadResolved(comments.repo, comments.number, args[2] as number, args[3] as boolean, comments.workspaceId);
      case 'github.edit': return window.bridge.editPrComment(comments.repo, comments.number, 'review_comment', args[3] as number, args[4] as string, comments.workspaceId);
      case 'github.refresh': return window.bridge.refreshAllPullRequestDetailByRef(comments.repo, comments.number, comments.workspaceId);
      case 'github.react': return window.bridge.setPrReaction(comments.repo, comments.number, 'review_comment', args[3] as number, args[4] as PullReactionContent, args[5] as boolean | null, comments.workspaceId);
    }
  }
  switch (request.method) {
    case 'getGitHubUserProfile': return window.bridge.getGitHubUserProfile(args[0] as string);
    case 'fetchGitHubCodeSnippet': return window.bridge.fetchGitHubCodeSnippet(args[0] as GitHubCodeSnippetRequest);
    case 'openInAppBrowser': return window.bridge.openInAppBrowser(args[0] as string);
    case 'run.ask': {
      const run = (await window.bridge.listCodeRuns(host)).find(run => run.id === args[0]);
      const taskId = host.kind === 'task' ? host.taskId : review?.task.id;
      if (!run || !taskId) throw new Error('The run or task is no longer available');
      const facts = `Run: ${run.id} (${run.scope}, ${run.status})\nTask: ${taskId}\nSource: ${run.sourceHeadSha ?? 'unknown'}\nWorking-copy fingerprint: ${run.sourceFingerprint ?? 'unknown'}\nSelector: ${run.command}\n${run.path ? `File: ${run.path}\n` : ''}`;
      prepareAgentInput(taskId, `Please investigate and fix this result from Tears of time.\n\n${noteBlock('The run and its log', `${facts}\nSelected log:\n${args[1] as string}`)}`);
      return props.onAgentDraft?.(taskId) ?? false;
    }
    case 'run.agent': {
      const run = (await window.bridge.listCodeRuns(host)).find(run => run.id === args[0]);
      if (!run || review === null) throw new Error('The run or review is no longer available');
      const tests = (args[1] as string[]).map(name => `\`${name}\``).join(', ') || 'the tests';
      const file = run.path !== null && !/[`\n]/.test(run.path) ? ` in \`${run.path}\`` : '';
      // Maven's output in the command result is what the Run tab copies from the agent's run.
      // No `#<ordinal>`: the conversation links that form to the repository's issue of that number.
      const message = `Please run ${tests}${file} with Maven in your working copy, the same tests my editor just ran. `
        + 'Build the modules they depend on in the same command (for example with `-am`), so nothing comes from stale jars in `~/.m2`. '
        + 'Keep Maven\'s output in the command result rather than a file, so its log shows in my Run tab. If a test fails, find out why and tell me.';
      props.onReviewChange(await window.bridge.messageAgentReview(review.id, message, review.activeTurn === null ? 'TURN' : 'QUEUE', `run-agent:${crypto.randomUUID()}`));
      return;
    }
    case 'stopCodeRun': return window.bridge.stopCodeRun(host, args[1] as string);
    case 'getAgentTask': {
      const workspaceId = typeof args[1] === 'string' ? args[1] : host.kind === 'task' ? host.workspaceId : review?.workspaceId;
      if (!workspaceId) throw new Error('The task workspace is no longer available');
      return window.bridge.getAgentTask(args[0] as string, workspaceId);
    }
    case 'getAgentReview': case 'askAgentReview': case 'resolveAgentReviewFinding': case 'reopenAgentReviewFinding': case 'review.changed': {
      if (!review) throw new Error('The review is no longer available');
      switch (request.method) {
        case 'getAgentReview': return window.bridge.getAgentReview(review.id);
        case 'askAgentReview': return window.bridge.askAgentReview(review.id, args[1] as string, args[2] as number, args[3] as string, args[4] as string);
        case 'resolveAgentReviewFinding': return window.bridge.resolveAgentReviewFinding(review.id, args[1] as string, args[2] as number, args[3] as string, args[4] === true);
        case 'reopenAgentReviewFinding': return window.bridge.reopenAgentReviewFinding(review.id, args[1] as string, args[2] as number);
        case 'review.changed': return props.onReviewChange(await window.bridge.getAgentReview(review.id));
      }
      break;
    }
    case 'betterWords': return window.bridge.betterWords(args[0] as string, comments?.repo, comments?.workspaceId);
    case 'comments.pending': {
      if (!comments || args[0] !== pendingCommentScope(comments)) throw new Error('The editor switched to a different pull request.');
      return comments.onPendingChange(args[1] as Parameters<CodeCommentsOptions['onPendingChange']>[0]);
    }
    case 'comments.detail': case 'comments.refresh': return comments?.threads.onRefresh();
    case 'comments.ask': return comments?.onAskAgent?.(args[0] as Parameters<NonNullable<CodeCommentsOptions['onAskAgent']>>[0]);
    case 'comments.finding': return comments?.onOpenFindingInReview?.(args[0] as string);
    case 'comments.reply': return comments?.localReview.onReply(args[0] as string, args[1] as string);
    case 'comments.resolve': return comments?.localReview.onResolve(args[0] as string, args[1] as boolean);
    case 'comments.retry': return comments?.localReview.onRetry(args[0] as string, args[1] as string);
    default: throw new Error('This action is unavailable in Tears of time');
  }
}

/** The app retains review state and callbacks; a dedicated native view owns the modular IDE. */
export default function IdeSurface(props: IdeSurfaceProps) {
  const findingActions = useFindingActions({ review: props.review ?? PLACEHOLDER_REVIEW, onReviewChange: props.onReviewChange,
    onNavigate: finding => props.comments?.onOpenFindingInReview?.(finding.id) });
  const findingActionsRef = useRef(findingActions);
  findingActionsRef.current = findingActions;
  const element = useRef<HTMLDivElement>(null);
  const current = useRef(props);
  const { server } = useHostingPresentation();
  const serverRef = useRef(server);
  serverRef.current = server;
  current.current = props;
  const idRef = useRef<string | null>(null);
  const resumeId = useRef<string | null>(null);
  const windowVisible = useRef(false);
  const [id, setId] = useState<string | null>(null);
  const [attempt, setAttempt] = useState(0);
  const [error, setError] = useState<string | null>(null);
  const [startRequested, setStartRequested] = useState(props.startRequested ?? false);
  const [needsStart, setNeedsStart] = useState(false);
  // The editor downloads the first time work on this Mac opens code; until then, starting it waits for that.
  const [editorPart, setEditorPart] = useState<PartProgress | null>(null);
  useEffect(() => window.bridge?.parts?.onChanged(next => {
    if (next.name === 'editor') setEditorPart(next.state === 'downloading' || next.state === 'checking' ? next : null);
  }), []);
  const [visibilityVersion, setVisibilityVersion] = useState(0);
  useFocusBreakSurface(props.active && error === null ? id : null);

  useEffect(() => {
    // Activity hides effects while preserving state; reconcile any editor closed during that interval.
    if (idRef.current) { resumeId.current = idRef.current; idRef.current = null; setId(null); }
    windowVisible.current = false;
    const stopVisibility = window.ide.onVisibility(visible => { windowVisible.current = visible; setVisibilityVersion(value => value + 1); });
    const stopRequest = window.ide.onRequest(request => {
      if (request.id !== idRef.current) return;
      void handleRequest(current.current, request, findingActionsRef.current).then(value => window.ide.reply({ requestId: request.requestId, value }), failure => {
        window.ide.reply({ requestId: request.requestId, error: errorMessage(failure) });
      });
    });
    const stopEvent = window.ide.onEvent(event => {
      if (event.id !== idRef.current) return;
      current.current.onUnsavedChange?.(event.unsaved);
      if (event.closed) {
        resumeId.current = event.suspended ? event.id : null;
        idRef.current = null; setId(null); setStartRequested(false); setNeedsStart(event.suspended !== true);
      }
      if (event.error) setError(event.error);
    });
    // A hidden task page runs this cleanup and later subscribes again with its editor still open, so the id stays.
    return () => {
      windowVisible.current = false;
      stopVisibility(); stopRequest(); stopEvent();
      if (idRef.current) void window.ide.present(idRef.current, null).catch(() => {});
    };
  }, []);

  useEffect(() => {
    if (!props.active || !windowVisible.current || id !== null || error !== null) return;
    let live = true;
    const opening = startRequested ? window.ide.open(current.current.host) : window.ide.resume(current.current.host, resumeId.current ?? undefined);
    void opening.then(opened => {
      if (opened === null) { if (live) setNeedsStart(true); return; }
      if (!live) { void window.ide.present(opened, null); return; }
      idRef.current = opened;
      resumeId.current = null;
      setId(opened);
      setStartRequested(false);
      setNeedsStart(false);
      void window.ide.update(opened, contextOf(current.current, findingActionsRef.current, serverRef.current)).catch(failure => { if (idRef.current === opened) setError(errorMessage(failure)); });
    }).catch(failure => { if (live) setError(errorMessage(failure)); });
    return () => { live = false; };
  }, [attempt, props.active, visibilityVersion, id, error, startRequested]);

  useEffect(() => {
    if (id && idRef.current === id) void window.ide.update(id, contextOf(props, findingActions, server)).catch(failure => { if (idRef.current === id) setError(errorMessage(failure)); });
  }, [id, props, findingActions, server]);

  useEffect(() => {
    const target = element.current;
    if (!id || idRef.current !== id || !target) return;
    const present = (allowFocusRestore = true) => {
      const obscured = placeCovered(target);
      const bounds = target.getBoundingClientRect();
      const active = current.current.active && !error && bounds.width > 0 && bounds.height > 0;
      const visible = active && !obscured;
      void window.ide.present(id, visible ? { x: bounds.x, y: bounds.y, width: bounds.width, height: bounds.height } : null, active && obscured, allowFocusRestore)
        .catch(failure => { if (idRef.current === id) setError(errorMessage(failure)); });
    };
    const layout = () => present();
    const focus = (event: FocusEvent) => {
      const focused = event.target;
      const entrance = document.querySelector('[data-focus-break-entrance]');
      if (event.isTrusted && focused instanceof HTMLElement && focused !== document.body && focused !== document.documentElement
        && entrance?.checkVisibility() && !entrance.contains(focused)) present(false);
    };
    const resize = new ResizeObserver(layout);
    resize.observe(target);
    const dialogs = new MutationObserver(layout);
    dialogs.observe(document.body, { childList: true, subtree: true, attributes: true, attributeFilter: ['class', 'hidden', 'open', 'data-focus-break-entrance'] });
    window.addEventListener('resize', layout);
    window.addEventListener('scroll', layout, true);
    document.addEventListener('focusin', focus);
    layout();
    return () => {
      resize.disconnect(); dialogs.disconnect(); window.removeEventListener('resize', layout); window.removeEventListener('scroll', layout, true);
      document.removeEventListener('focusin', focus);
    };
  }, [id, props.active, error]);

  return <div className="ct-ide-surface" data-native-view="" ref={element} style={{ flex: 1, minHeight: 0, position: 'relative' }}>
    {error ? <div className="ct-empty agr-empty"><div role="alert">{error}</div><IdeCostNotice /><Button size="sm" type="button" className="agr-action is-primary" onClick={() => {
      const currentId = idRef.current;
      void (currentId ? window.ide.close(currentId) : Promise.resolve()).then(() => {
        idRef.current = null; setId(null); setError(null); setStartRequested(true); setNeedsStart(false); setAttempt(value => value + 1);
      }).catch(failure => setError(errorMessage(failure)));
    }}>Reconnect editor</Button></div> : needsStart ? <div className="ct-empty agr-empty">
      <Tombstone />
      <div className="agr-empty__title">The tears of time</div>
      <p>Read and edit files, run tests, and use a terminal in The tears of time.{props.review !== null && ' It builds this pull request’s code on your Mac with your access, so open it only for code you trust.'}</p>
      <IdeCostNotice />
      <div className="agr-empty__actions"><Button size="sm" type="button" title="Start Tears of time" className="agr-action is-primary" onClick={() => {
        setStartRequested(true); setNeedsStart(false);
      }}>Start editor</Button></div>
    </div> : id === null && <div className="ct-tools-loading" role="status">
      <span aria-hidden="true"><LogoLoading size={56} /></span>
      <span>{editorPart?.state === 'checking' ? 'Checking the editor…'
        : editorPart !== null ? `Getting the editor${editorPart.total > 0 ? ` · ${bytes(editorPart.received) || '0 MB'} of ${bytes(editorPart.total)}` : '…'}`
        : startRequested ? 'Starting code tools…' : 'Checking code tools…'}</span>
    </div>}
  </div>;
}

function Tombstone() {
  return <svg className="ct-tombstone" role="img" aria-label="R.I.P. IDE" width="72" height="72" viewBox="0 0 72 72" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" strokeLinejoin="round">
    <path d="M15 63V30a21 21 0 0 1 42 0v33M5 63h62M9 63l-2-5M11 63v-7M61 63v-7M63 63l2-5" />
    <g fill="currentColor" stroke="none" textAnchor="middle" fontWeight="600" letterSpacing="0.5"><text x="36" y="36" fontSize="11">R.I.P.</text><text x="36" y="51" fontSize="13">IDE</text></g>
  </svg>;
}
