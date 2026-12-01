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
import { useCallback, useRef, useState } from 'react';
import { requestTaskFix } from '../../agents/taskFix';
import { recordAttentionAction, recordPullRequestAttentionAction, type AttentionAction } from '../../home/useAttentionVisit';
import { errorMessage } from '../../errorMessage';
import { findingFixPrompt } from '../local-review/conversation';
import { routedPullRequestBridge } from '../PullRequestWorkspace';
import { draftItemFor, findingReviewText, mergeReviewFindings } from './model';
import type { FindingActions } from './ReviewFindingCard';
import type { AgentReviewDto, ReviewDraftDto, ReviewFindingDto } from './contracts';

/** A review belongs to its pull request and, for local reviews, the source development task. */
export function recordReviewAttentionAction(review: AgentReviewDto, action: AttentionAction): void {
  if (review.number !== null) recordPullRequestAttentionAction(review.repo, review.number, action, review.workspaceId);
  if (review.sourceTaskId != null) recordAttentionAction(`task:${review.sourceTaskId}`, action);
}

/** The last change to each pull request's review draft. */
const changes = new Map<string, Promise<void>>();

/** Changes to one draft take turns: each names the version it read, so one that overlapped another would be refused. */
function inTurn(draft: string, change: () => Promise<void>): Promise<void> {
  const turn = (changes.get(draft) ?? Promise.resolve()).then(change, change);
  changes.set(draft, turn);
  return turn;
}

/**
 * The private and outgoing actions a finding offers, defined once so the Agent review tab and the
 * Changes projection cannot drift.
 *
 * <p>None of these reuses a provider reply, resolve or submit callback: Ask agent and Resolve locally
 * are review-service calls that never reach the provider, and only Post now crosses that line,
 * through the durable draft so a single item can never be sent twice.
 */
export function useFindingActions({
  review,
  onReviewChange,
  onNavigate,
}: {
  review: AgentReviewDto;
  onReviewChange: (review: AgentReviewDto) => void;
  onNavigate: (finding: ReviewFindingDto) => void;
}): { actions: FindingActions; busy: boolean; error: string | null; clearError: () => void } {
  const bridge = routedPullRequestBridge(globalThis.window?.bridge, review.workspaceId);
  const currentReview = useRef(review);
  currentReview.current = review;
  const fixKeys = useRef(new Map<string, string>());
  const askKeys = useRef(new Map<string, string>());
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const guard = useCallback(async (action: () => Promise<void>, propagate = false) => {
    setBusy(true);
    setError(null);
    try {
      await action();
    }
    catch (failure) {
      // A propagated failure is the caller's to show where the user acted; showing it here too would repeat it.
      if (propagate) throw failure;
      setError(errorMessage(failure));
    }
    finally {
      setBusy(false);
    }
  }, []);

  const change = (action: () => Promise<void>) => guard(() => inTurn(`${review.workspaceId}:${review.repo}#${review.number}`, action), true);

  const draftVersion = () => review.draft?.version ?? 0;
  const number = () => {
    if (review.number === null) throw new Error('This local review has no pull request');
    return review.number;
  };
  const readDraft = () => bridge.getReviewDraft(review.repo, number());
  const matchingReview = () => {
    const current = currentReview.current;
    return current.id === review.id && current.workspaceId === review.workspaceId
      && current.number === review.number && current.repo.toLowerCase() === review.repo.toLowerCase() ? current : null;
  };
  const showDraft = (draft: ReviewDraftDto) => {
    const current = matchingReview();
    if (current !== null && draft.version >= (current.draft?.version ?? -1)) onReviewChange({ ...current, draft });
  };
  const refreshDraft = async () => showDraft(await readDraft());

  const ask = (call: 'askAgentReview' | 'askFindingDeveloper', finding: ReviewFindingDto, message: string) => guard(async () => {
    // A retry keeps the question's key, so an answer lost on the way back cannot ask an agent twice.
    const identity = `${call}:${finding.id}:${finding.revision}:${message}`;
    const idempotencyKey = askKeys.current.get(identity) ?? `review-ask:${crypto.randomUUID()}`;
    askKeys.current.set(identity, idempotencyKey);
    onReviewChange(await window.bridge[call](review.id, finding.id, finding.revision, message, idempotencyKey));
    askKeys.current.delete(identity);
    recordReviewAttentionAction(review, 'prompt');
  }, true);

  const actions: FindingActions = {
    onRequestFix: review.sourceTaskId == null ? undefined : (finding, instruction) => guard(async () => {
      const sourceTaskId = review.sourceTaskId;
      if (sourceTaskId == null) return;
      const message = findingFixPrompt(review, finding, instruction);
      await requestTaskFix(window.bridge, fixKeys.current, `${finding.id}:${finding.revision}:${message}`, sourceTaskId, review.workspaceId, message);
      recordReviewAttentionAction(review, 'prompt');
    }, true),
    onAsk: (finding, message) => ask('askAgentReview', finding, message),
    onAskDeveloper: (finding, message) => ask('askFindingDeveloper', finding, message),
    onResolve: (finding, reason, remember = false) => guard(async () => {
      onReviewChange(await window.bridge.resolveAgentReviewFinding(review.id, finding.id, finding.version, reason, remember));
      recordReviewAttentionAction(review, 'update');
    }, true),
    onReopen: finding => guard(async () => {
      onReviewChange(await window.bridge.reopenAgentReviewFinding(review.id, finding.id, finding.version));
      recordReviewAttentionAction(review, 'update');
    }),
    onAddToReview: (finding, body) => change(async () => {
      let draft = await readDraft();
      // The preview may have already staged this finding while the button was still on screen.
      if (draftItemFor(draft, finding.id) !== null) {
        showDraft(draft);
        return;
      }
      try {
        draft = await bridge.addReviewDraftFinding(review.repo, number(), draft.version, review.id, finding.id);
        const item = draftItemFor(draft, finding.id);
        // Text the user edited first replaces the finding's own; a finding about the whole change joins the summary as written.
        if (body !== undefined && item !== null && body !== item.body) draft = await bridge.editReviewDraftComment(review.repo, number(), draft.version, item.id, body, true);
        showDraft(draft);
      }
      catch (failure) {
        await refreshDraft().catch(() => {});
        throw failure;
      }
    }),
    onPostNow: (finding, body) => change(async () => {
      // One item, one reservation: the finding is promoted first, so Post now and Submit review
      // consume the same draft item and cannot both send it.
      let draft = await readDraft();
      let published: ReviewDraftDto;
      let added = false;
      try {
        const existing = draftItemFor(draft, finding.id);
        const shownBody = draftItemFor(review.draft, finding.id)?.body ?? findingReviewText(finding);
        if (existing !== null && existing.body !== body && existing.body !== shownBody) {
          throw new Error('The saved comment changed. Review the saved text before posting.');
        }
        if (existing === null) {
          draft = await bridge.addReviewDraftFinding(review.repo, number(), draft.version, review.id, finding.id);
          added = true;
        }
        const item = draftItemFor(draft, finding.id);
        if (item === null) throw new Error('The comment could not be prepared for sending');
        if (body !== item.body) {
          draft = await bridge.editReviewDraftComment(review.repo, number(), draft.version, item.id, body, true);
        }
        published = await bridge.publishReviewDraftComment(review.repo, number(), draft.version, item.id);
      }
      catch (failure) {
        // A failed request can still save an uncertain delivery; preserve the send error if reloading also fails.
        const left = await readDraft().catch(() => draft);
        const item = draftItemFor(left, finding.id);
        // It joined the review only to be posted. Left there, it would go out with the review, which the user never asked for. One whose
        // delivery is unsure stays for the user to settle, and a change made meanwhile refuses this one.
        const out = added && item !== null && !item.published && item.publication == null;
        showDraft(out ? await bridge.removeReviewDraftComment(review.repo, number(), left.version, item.id).catch(() => left) : left);
        throw failure;
      }
      showDraft(published);
      recordPullRequestAttentionAction(review.repo, number(), 'comment', review.workspaceId);
      const updated = await window.bridge.getAgentReview(review.id).catch(() => null);
      const current = matchingReview();
      if (current !== null && updated !== null) {
        onReviewChange(mergeReviewFindings((current.draft?.version ?? -1) > published.version ? current : { ...current, draft: published }, updated));
      }
    }),
    onEditDraft: (finding, body, expectedVersion) => change(async () => {
      const item = draftItemFor(review.draft, finding.id);
      if (item !== null) {
        showDraft(await bridge.editReviewDraftComment(review.repo, number(), expectedVersion, item.id, body, item.included));
      }
      else if (finding.path === null && review.draft !== null) {
        showDraft(await bridge.saveReviewDraft(review.repo, number(), expectedVersion, body, review.draft.event));
      }
    }),
    onRemoveFromReview: finding => change(async () => {
      const item = draftItemFor(review.draft, finding.id);
      if (item !== null) {
        showDraft(await bridge.removeReviewDraftComment(review.repo, number(), draftVersion(), item.id));
      }
      else if (finding.path === null && review.draft !== null) {
        const text = findingReviewText(finding);
        const body = review.draft.body.replace(review.draft.body.includes(text) ? text : finding.body.trim(), '').trim();
        showDraft(await bridge.saveReviewDraft(review.repo, number(), draftVersion(), body, review.draft.event));
      }
    }),
    onNavigate,
  };

  return { actions, busy, error, clearError: () => setError(null) };
}
