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
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { errorMessage } from '../errorMessage';
import type { ReviewDraftDto } from './agent-review/contracts';
import { routedPullRequestBridge, usePullRequestRoute } from './PullRequestWorkspace';
import { cachedReviewDraft, onReviewDraftChanged, rememberReviewDraft, reviewDraftKey, reviewDraftRouteKey } from './reviewDraftUpdates';
import type { PendingReviewCommentChange } from './ReviewDrafts';

/** Every surface observes the same saved draft. Reads through another route verify its own repository identity. */
export function useReviewDraft(target: { repo: string; number: number } | null, workspaceId?: string) {
  const inheritedRoute = usePullRequestRoute();
  const route = workspaceId ?? inheritedRoute;
  const rawBridge = globalThis.window?.bridge;
  const bridge = useMemo(() => routedPullRequestBridge(rawBridge, route), [rawBridge, route]);
  const repo = target?.repo ?? null;
  const number = target?.number ?? null;
  const key = reviewDraftKey(route, repo, number);
  const [loaded, setLoaded] = useState<{ key: string; draft: ReviewDraftDto } | null>(null);
  const [error, setError] = useState<string | null>(null);
  const request = useRef(0);
  const invalidate = useCallback(() => { request.current++; }, []);
  const show = useCallback((draft: ReviewDraftDto) => {
    const saved = rememberReviewDraft(rawBridge, key, draft);
    setLoaded(current => current?.key === key && current.draft === saved ? current : { key, draft: saved });
    setError(null);
  }, [key, rawBridge]);
  const read = useCallback(async () => {
    if (repo === null || number === null) throw new Error('There is no pull request selected.');
    const ticket = ++request.current;
    try {
      const draft = await bridge.getReviewDraft(repo, number);
      if (ticket === request.current) show(draft);
      return draft;
    }
    catch (failure) {
      if (ticket === request.current) setError(`Could not load pending review comments. ${errorMessage(failure)}`);
      throw failure;
    }
  }, [bridge, number, repo, show]);
  const refresh = useCallback(async () => {
    if (repo === null || number === null) return;
    await read().catch(() => {});
  }, [read, repo, number]);
  useEffect(() => {
    setError(null);
    if (repo === null || number === null) return;
    void refresh();
    const stop = onReviewDraftChanged(update => {
      if (update.number !== number || update.repo.toLowerCase() !== repo.toLowerCase()) return;
      if (update.draft !== undefined && reviewDraftRouteKey(update.route) === reviewDraftRouteKey(route)) {
        invalidate();
        show(update.draft);
      }
      else void refresh();
    });
    return () => { invalidate(); stop(); };
  }, [invalidate, number, refresh, repo, route, show]);
  const draft = loaded?.key === key ? loaded.draft : cachedReviewDraft(rawBridge, key);
  return { draft, error, refresh, read, bridge };
}

/** A view edits just the items the user acted on, even when another surface has since staged more. */
export function usePendingReviewComments(target: { repo: string; number: number } | null, workspaceId?: string) {
  const { draft, error, refresh, read, bridge } = useReviewDraft(target, workspaceId);
  const saving = useRef(false);
  const comments = useMemo(() => draft?.items
    .filter(item => item.source === 'MANUAL' && item.included && !item.published && item.publication === null)
    .map(item => ({ ...item, draftItemId: item.id, startSide: item.startLine === null ? null : item.side })) ?? [], [draft]);

  const onChange: PendingReviewCommentChange = async (next, previous = comments) => {
    if (target === null) throw new Error('There is no pull request selected.');
    if (saving.current) throw new Error('Wait for the pending comment to finish saving.');
    saving.current = true;
    const { repo, number } = target;
    try {
      let saved = await read();
      for (const comment of previous) {
        if (comment.draftItemId === undefined) continue;
        const replacement = next.find(item => item.draftItemId === comment.draftItemId);
        if (replacement?.body === comment.body) continue;
        const current = saved.items.find(item => item.id === comment.draftItemId && item.source === 'MANUAL');
        if (current === undefined && replacement === undefined) continue;
        if (current?.body !== comment.body) throw new Error('This pending comment changed. Reopen it before editing.');
        if (replacement === undefined) saved = await bridge.removeReviewDraftComment(repo, number, saved.version, comment.draftItemId);
        else saved = await bridge.editReviewDraftComment(repo, number, saved.version, comment.draftItemId, replacement.body, current.included);
      }
      for (const comment of next.filter(item => item.draftItemId === undefined)) {
        saved = await bridge.addReviewDraftComment(repo, number, saved.version, comment);
      }
    }
    finally {
      saving.current = false;
    }
  };
  return { draft, comments, onChange, error, refresh };
}
