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
import type { ReviewDraftDto, ReviewDraftItemDto } from './agent-review/contracts';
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
  const initial = () => {
    const draft = cachedReviewDraft(rawBridge, key);
    return { key, openedId: draft?.id ?? null, draft };
  };
  const [loaded, setLoaded] = useState(initial);
  if (loaded.key !== key) setLoaded(initial());
  const [error, setError] = useState<string | null>(null);
  const request = useRef(0);
  const invalidate = useCallback(() => { request.current++; }, []);
  const show = useCallback((draft: ReviewDraftDto) => {
    const saved = rememberReviewDraft(rawBridge, key, draft);
    setLoaded(current => current.key === key && current.draft === saved ? current : {
      key, openedId: (current.key === key ? current.openedId : null) ?? draft.id, draft: saved,
    });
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
  return { draft: loaded.draft, error, refresh, read, bridge, openedId: loaded.openedId };
}

function isPendingManualComment(item: ReviewDraftItemDto): boolean {
  return item.source === 'MANUAL' && item.included && !item.published && item.publication === null;
}

/** A view edits just the items the user acted on, even when another surface has since staged more. */
export function usePendingReviewComments(target: { repo: string; number: number } | null, workspaceId?: string) {
  const { draft, error, refresh, read, bridge, openedId } = useReviewDraft(target, workspaceId);
  const saving = useRef(false);
  const comments = useMemo(() => draft?.items
    .filter(isPendingManualComment)
    .map(item => ({ ...item, draftItemId: item.id, startSide: item.startLine === null ? null : item.side })) ?? [], [draft]);

  const onChange: PendingReviewCommentChange = async change => {
    if (target === null || draft === null || openedId === null) throw new Error('Wait for the saved review draft to load, then try again.');
    if (saving.current) throw new Error('Wait for the pending comment to finish saving.');
    saving.current = true;
    const { repo, number } = target;
    try {
      const saved = await read();
      if (saved.id !== draft.id || saved.id !== openedId) throw new Error('This draft belongs to a different repository. Reopen the review before saving.');
      if (change.kind === 'add') {
        await bridge.addReviewDraftComment(repo, number, saved.version, { ...change.comment, expectedDraftId: draft.id });
      }
      else {
        const item = saved.items.find(item => item.id === change.id);
        if (!item || !isPendingManualComment(item) || item.body !== change.expectedBody) {
          throw new Error('This pending comment changed. Reopen it before editing.');
        }
        if (change.kind === 'edit') await bridge.editReviewDraftComment(repo, number, saved.version, item.id, change.body, true);
        else await bridge.removeReviewDraftComment(repo, number, saved.version, item.id);
      }
    }
    finally {
      saving.current = false;
    }
  };
  return { draft, comments, onChange, error, refresh };
}
