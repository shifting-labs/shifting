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
import { Pin, PinOff } from 'lucide-react';
import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import PullsScreen, { PullDetailViews } from '../pulls/PullsScreen';
import PullRequestHeader from '../pulls/PullRequestHeader';
import type { HeaderTab } from '../pulls/PullRequestViews';
import AgentReviewTab, { type ReviewNavigationTarget } from '../pulls/agent-review/AgentReviewTab';
import CodeTestsTab from '../pulls/code-tests/CodeTestsTab';
import WorktreeChanges from '../pulls/code-tests/WorktreeChanges';
import TaskPaneDivider, { useTaskPane } from './TaskPaneDivider';
import TaskHeader from './TaskHeader';
import { RelatedPrView, useRelatedPullRequests } from './RelatedPullRequests';
import { ConfirmDialog } from '../ConfirmDialog';
import type { IdeUnsavedChanges } from '../ide/contracts';
import UnsavedChanges from '../ide/UnsavedChanges';
import type { ReviewCardFocus } from './InstructionCard';
import type { AgentReviewDto } from '../pulls/agent-review/contracts';
import { mergeReviewFindings } from '../pulls/agent-review/model';
import { errorMessage } from '../errorMessage';
import { rememberReviewTask } from '../resources/useScreenTimeFocus';
import PinButton from '../home/PinButton';
import { setPinned, usePinnedItems } from '../home/pinned';
import '../css/review-tasks.css';

export default function ReviewTaskScreen({ workspaceId, reviewId, onBack, headerAction, browserOpen }: {
  workspaceId: string;
  reviewId: string;
  onBack: () => void;
  headerAction?: ReactNode;
  browserOpen: boolean;
}): React.JSX.Element {
  const [review, setReview] = useState<AgentReviewDto | null>(null);
  const updateReview = useCallback((value: AgentReviewDto) => setReview(current => mergeReviewFindings(current, value)), []);
  const [error, setError] = useState<string | null>(null);
  const [retry, setRetry] = useState(0);
  const pins = usePinnedItems();
  useEffect(() => {
    let active = true;
    setError(null);
    void window.bridge.getAgentReview(reviewId).then(value => {
      if (value.id !== reviewId || value.workspaceId !== workspaceId) throw new Error('This review does not belong to the selected workspace task.');
      rememberReviewTask(value.id, value.task.id);
      if (active) updateReview(value);
    }).catch(failure => { if (active) setError(errorMessage(failure)); });
    return () => { active = false; };
  }, [reviewId, workspaceId, retry, updateReview]);

  if (review === null) return <section className="agt-screen" aria-label="Review task">
    <TaskHeader title="WorkBench" onBack={onBack} actions={headerAction} />
    <div className="agr-workspace-status" role={error === null ? 'status' : 'alert'}>
      {error === null && <span className="agr-spinner" aria-hidden="true" />}
      <span>{error ?? 'Loading review task…'}</span>
      {error !== null && <Button variant="outline" size="sm" type="button" className="agt-action" onClick={() => setRetry(value => value + 1)}>Retry</Button>}
    </div>
  </section>;
  const pin = {
    key: `review:${review.id}`,
    title: review.pullRequest?.title ?? `${review.repo} ${review.replay !== undefined ? `replay of #${review.replay.number}`
      : review.number === null ? 'local review' : `#${review.number} review`}`,
    reference: 'Review',
    target: { kind: 'review' as const, workspaceId, reviewId: review.id },
  };
  if (review.number === null) return <LocalReviewWorkspace key={review.id} review={review} onReviewChange={updateReview} onBack={onBack}
    headerAction={<><PinButton className="agt-headbtn" item={pin} />{headerAction}</>} />;
  const pinned = pins.some(item => item.key === pin.key);
  return <PullsScreen initialPr={{ repo: review.repo, number: review.number }} initialReviewId={review.id} initialReview={review}
    repositoryScope={{ workspaceId, repository: review.repo }} browserOpen={browserOpen}
    reviewWorkspace={{ actions: headerAction, choices: [{ id: 'pin-review', label: pinned ? 'Unpin this review' : 'Pin this review',
      icon: pinned ? <PinOff aria-hidden="true" /> : <Pin aria-hidden="true" />, hint: '', run: () => setPinned(pin, !pinned) }] }} />;
}


function LocalReviewWorkspace({ review, onReviewChange, onBack, headerAction }: {
  review: AgentReviewDto;
  onReviewChange: (review: AgentReviewDto) => void;
  onBack: () => void;
  headerAction?: ReactNode;
}): React.JSX.Element {
  const pane = useTaskPane();
  // A local review's Changes is its worktree's. A review of a development task's working copy shows that task's pull request
  // once it has one, and opens on it until the person picks another view.
  const related = useRelatedPullRequests(review.sourceTaskId == null ? undefined : review.workspaceId, review.sourceTaskId ?? undefined);
  const taskPr = related.items.find(item => item.relation === 'THIS' && item.pullRequest !== null);
  const [chosenTab, setTab] = useState<HeaderTab | 'agents' | 'discussions' | null>(null);
  const tab = chosenTab ?? (taskPr !== undefined ? 'overview' : 'changes');
  const coveredAgentTab = useRef<HeaderTab>('changes');
  if (tab !== 'agents' && tab !== 'discussions') coveredAgentTab.current = tab;
  const [agentTabTarget, setAgentTabTarget] = useState<HTMLSpanElement | null>(null);
  const [agentBodyTarget, setAgentBodyTarget] = useState<HTMLDivElement | null>(null);
  const [changesToolbar, setChangesToolbar] = useState<HTMLElement | null>(null);
  const [codeVisited, setCodeVisited] = useState(false);
  const [changesVisited, setChangesVisited] = useState(false);
  const [findingFocus, setFindingFocus] = useState<string | null>(null);
  const [reviewFocus, setReviewFocus] = useState<ReviewCardFocus | null>(null);
  const [navigation, setNavigation] = useState<ReviewNavigationTarget | null>(null);
  const unsaved = useRef<IdeUnsavedChanges>({ files: [], drafts: 0 });
  const [discard, setDiscard] = useState<{ changes: IdeUnsavedChanges; act: () => void } | null>(null);
  if (tab === 'code' && !codeVisited) setCodeVisited(true);
  if (tab === 'changes' && !changesVisited) setChangesVisited(true);
  const leave = (act: () => void): void => {
    if (unsaved.current.files.length === 0 && unsaved.current.drafts === 0) act();
    else setDiscard({ changes: unsaved.current, act });
  };
  const navigateToChanges = (target: ReviewNavigationTarget): void => { setNavigation(target); setTab('changes'); };
  return <div className="pulls-page pulls-page--review-workspace">
    <section className="agr-workspace-conversation" aria-label="Review agent conversation">
      <TaskHeader topbar onBack={() => leave(onBack)} actions={headerAction}
        title={`${review.repo} · ${review.replay === undefined ? 'Local review'
          : `Replay of #${review.replay.number} · ${review.replay.memory ? 'with' : 'without'} memory`}`} />
      <AgentReviewTab workspaceId={review.workspaceId} viewer={null} review={review} onReviewChange={onReviewChange}
        mode="conversation" focusFindingId={null} onNavigateToChanges={navigateToChanges}
        conversationPanel={{ tabTarget: agentTabTarget, bodyTarget: agentBodyTarget, active: tab === 'agents' || tab === 'discussions' ? tab : null,
          onSelect: setTab, onClose: closed => { if (tab === closed) setTab(coveredAgentTab.current); } }}
        onOpenReview={target => { setReviewFocus(current => ({ target, token: (current?.token ?? 0) + 1 })); setTab('review'); }} />
    </section>
    <TaskPaneDivider pane={pane} />
    <section className="pull-detail agt-panel" style={{ width: pane.width }} aria-label="WorkBench">
      <PullDetailViews pr={null} tab={tab === 'agents' || tab === 'discussions' ? null : tab} onTab={setTab}
        agentTab={<span className="tb-slot" ref={setAgentTabTarget} />} onChangesToolbar={setChangesToolbar} />
      <div className="agt-panel__scroll" ref={setAgentBodyTarget} hidden={tab !== 'agents' && tab !== 'discussions'} />
      <div className="pull-detail__body pull-detail__review" hidden={tab !== 'review'}>
        <AgentReviewTab workspaceId={review.workspaceId} viewer={null} review={review} onReviewChange={onReviewChange}
          ownStream={false} focusFindingId={findingFocus} focusReviewCard={reviewFocus} onNavigateToChanges={navigateToChanges} />
      </div>
      {changesVisited && <div className="pull-detail__body pull-detail__changes" hidden={tab !== 'changes'}>
        <WorktreeChanges host={{ kind: 'review', reviewId: review.id }} active={tab === 'changes'} toolbarTarget={changesToolbar}
          reviewNavigation={navigation} review={review} onReviewChange={onReviewChange}
          onOpenInReview={findingId => { setReviewFocus(null); setFindingFocus(findingId); setTab('review'); }} />
      </div>}
      {codeVisited && <div className="pull-detail__code" hidden={tab !== 'code'}>
        <CodeTestsTab workspaceId={review.workspaceId} review={review} onReviewChange={onReviewChange}
          active={tab === 'code'} ownReviewStream={false} onUnsavedChange={changes => { unsaved.current = changes; }} />
      </div>}
      {tab === 'overview' && taskPr !== undefined ? <div className="pull-detail__body"><RelatedPrView key={`${taskPr.repo}#${taskPr.pullRequest?.number}`} shown={taskPr}
          renderHeader={({ pr, detail, workspaceId, loading, refresh, update }) => <PullRequestHeader pr={pr} detail={detail} workspaceId={workspaceId} compact task={null}
            related={related} onPickRelated={() => {}} refreshing={loading} onRefresh={refresh} onDetailUpdate={update} />} /></div>
        : (tab === 'overview' || tab === 'files') && <div className="agt-panel__empty">No pull request is linked to this local review.</div>}
    </section>
    {discard !== null && <ConfirmDialog title="Discard unsaved changes?" confirmLabel="Discard"
      onConfirm={() => { setDiscard(null); discard.act(); }} onCancel={() => setDiscard(null)}>
      <UnsavedChanges {...discard.changes} />
    </ConfirmDialog>}
  </div>;
}
