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
import type { PullRequestDto } from './types';
import {
  attentionActivityVersion,
  attentionCandidates,
  visibleAttention,
  type AttentionItem,
  type Handled,
} from './home/attention';

export type PrNotificationState = {
  handled: Handled;
  delivered: Record<string, string>;
  pinnedKeys?: string[];
  /** When alerts for review requests and mentions began, so the asks already waiting then stay quiet. */
  asksSince?: number;
};

/**
 * A review request for the viewer, or a mention of them that the app read as needing them, which alerts on any pull request, with or
 * without a bell. A mention not read yet waits; one that asks nothing, such as thanks, never alerts.
 */
function asksViewer(item: AttentionItem): boolean {
  return item.kind === 'review' || (item.pr?.mentioned === true && item.pr.mentionRead?.needsYou === true);
}

export function notificationVersion(item: AttentionItem, handled?: Handled[string]): string {
  const pr = item.pr;
  const snoozed = handled?.kind === 'snooze' ? handled.until : null;
  // ponytail: an ask alerts once per round of review, known by the viewer's last review as the review-requested rule counts it, and once
  // per mentioned pull request; a second mention on the same one stays quiet until the inbox reports when each mention happened.
  return JSON.stringify(pr?.monitoredAt != null ? [pr.monitoredAt, attentionActivityVersion(item), snoozed]
    : ['ask', item.kind === 'review' ? `review:${pr?.reviewedAt ?? ''}` : null, pr?.mentioned === true, snoozed]);
}

/** What the alert says under its title: what a read mention is about, or the pull request's title. */
export function notificationBody(item: AttentionItem): string {
  const read = item.pr?.monitoredAt == null && item.kind !== 'review' ? item.pr?.mentionRead : null;
  return read?.needsYou === true ? read.happening : item.title;
}

/** What the alert says happened: a bell pull request's update, or the ask that alerts on any other one. */
export function notificationTitle(item: AttentionItem): string {
  const what = item.pr?.monitoredAt != null ? 'PR updated' : item.kind === 'review' ? 'Review requested' : 'You were mentioned';
  return `${what} · ${item.repo}#${item.number}`;
}

/**
 * A bell pull request alerts on activity after the bell was set, so enabling it does not announce what was already there. Any other
 * pull request alerts when it asks for the viewer's review or mentions them, after asks began alerting.
 */
export function pendingPrNotifications(prs: PullRequestDto[], state: PrNotificationState, now: number): AttentionItem[] {
  return visibleAttention(attentionCandidates(prs), state.handled, now).filter(item => {
    const pr = item.pr;
    if (pr === null || state.pinnedKeys?.includes(item.key)) return false;
    const due = pr.monitoredAt != null ? Date.parse(pr.activityAt ?? pr.updatedAt) > Date.parse(pr.monitoredAt)
      : asksViewer(item) && Date.parse((item.kind === 'review' ? pr.reviewRequestedAt : null) ?? pr.updatedAt) > (state.asksSince ?? now);
    return due && state.delivered[item.key] !== notificationVersion(item, state.handled[item.key]);
  });
}

export function object(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === 'object' && !Array.isArray(value);
}

/** Validate the small renderer-owned snooze snapshot before persisting it in Electron. */
export function parsePrNotificationState(value: unknown): PrNotificationState {
  const state: PrNotificationState = { handled: {}, delivered: {} };
  if (!object(value)) return state;
  if (typeof value.asksSince === 'number' && Number.isFinite(value.asksSince)) state.asksSince = value.asksSince;
  if (Array.isArray(value.pinnedKeys)) state.pinnedKeys = value.pinnedKeys.filter((key): key is string => typeof key === 'string');
  if (object(value.delivered)) {
    state.delivered = Object.fromEntries(Object.entries(value.delivered).filter((entry): entry is [string, string] =>
      typeof entry[1] === 'string'));
  }
  if (object(value.handled)) {
    for (const [key, entry] of Object.entries(value.handled)) {
      if (!object(entry) || (entry.kind !== 'ack' && entry.kind !== 'snooze')
        || (entry.until !== null && (typeof entry.until !== 'number' || !Number.isFinite(entry.until)))
        || typeof entry.seenUpdatedAt !== 'string' || typeof entry.label !== 'string'
        || (entry.seenActivityVersion !== undefined && typeof entry.seenActivityVersion !== 'string')) continue;
      state.handled[key] = {
        kind: entry.kind,
        until: typeof entry.until === 'number' ? entry.until : null,
        seenUpdatedAt: entry.seenUpdatedAt,
        label: entry.label,
        ...(typeof entry.seenActivityVersion === 'string' ? { seenActivityVersion: entry.seenActivityVersion } : {}),
      };
    }
  }
  return state;
}
