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
import type { AgentReviewDto } from '../pulls/agent-review/contracts';
import type { Bridge } from '../types';

type ReviewListener = (review: AgentReviewDto) => void;
type ReviewFollow = { listeners: Set<ReviewListener>; latest: AgentReviewDto | null; stop: () => void };
const follows = new WeakMap<Bridge['subscribeAgentReview'], Map<string, ReviewFollow>>();

/**
 * Re-reads a review whenever its stream reports a change, one read at a time: a review is often over 100 KB and a running
 * reviewer reports several events a second, so the events during a read cost one more read, not one each.
 */
export function followAgentReview(
  bridge: Pick<Bridge, 'getAgentReview' | 'subscribeAgentReview'>,
  reviewId: string,
  onReview: ReviewListener,
): () => void {
  if (typeof bridge.subscribeAgentReview !== 'function') return () => {};
  let active = follows.get(bridge.subscribeAgentReview);
  if (active === undefined) {
    active = new Map();
    follows.set(bridge.subscribeAgentReview, active);
  }
  let follow = active.get(reviewId);
  if (follow === undefined) {
    const state: ReviewFollow = { listeners: new Set(), latest: null, stop: () => {} };
    state.stop = readReviewStream(bridge, reviewId, value => {
      state.latest = value;
      for (const listener of state.listeners) listener(value);
    });
    active.set(reviewId, state);
    follow = state;
  }
  const { listeners, latest, stop } = follow;
  listeners.add(onReview);
  if (latest !== null) onReview(latest);
  return () => {
    listeners.delete(onReview);
    if (listeners.size === 0) {
      active.delete(reviewId);
      stop();
    }
  };
}

function readReviewStream(
  bridge: Pick<Bridge, 'getAgentReview' | 'subscribeAgentReview'>,
  reviewId: string,
  onReview: ReviewListener,
): () => void {
  let live = true;
  let reading = false;
  let again = false;
  let settling: ReturnType<typeof setTimeout> | undefined;
  const read = async (followUp = false): Promise<void> => {
    if (reading) {
      again = true;
      return;
    }
    reading = true;
    try {
      const next = await bridge.getAgentReview(reviewId);
      if (!live) return;
      onReview(next);
      // The review observer settles after the task event. One follow-up covers a read that reached it first.
      if (!followUp && next.activeTurn === null && next.task.mutationClaim === null && next.runs.at(-1)?.state === 'RUNNING') {
        clearTimeout(settling);
        settling = setTimeout(() => { void read(true).catch(() => {}); }, 200);
      }
    }
    finally {
      reading = false;
      if (again && live) {
        again = false;
        void read().catch(() => {});
      }
    }
  };
  const stream = Promise.resolve().then(() => bridge.subscribeAgentReview(reviewId, 0, message => {
    if (message.kind === 'changed' || message.kind === 'events' || message.state === 'open') void read().catch(() => {});
  }, true));
  // A background follow stays silent; Refresh still reports.
  stream.catch(() => {});
  return () => {
    live = false;
    clearTimeout(settling);
    void stream.then(stop => stop(), () => {});
  };
}

/** A reviewer can belong to the development task before publication, or to its published PR. */
export async function findConversationReview(
  bridge: Pick<Bridge, 'findTaskAgentReview' | 'findAgentReview'>,
  workspaceId: string,
  taskId: string | undefined,
  pullRequest?: { repo: string; number: number },
) {
  if (pullRequest !== undefined) {
    const review = await bridge.findAgentReview(workspaceId, pullRequest.repo, pullRequest.number);
    if (review !== null) return review;
  }
  return taskId === undefined ? null : bridge.findTaskAgentReview(workspaceId, taskId);
}
