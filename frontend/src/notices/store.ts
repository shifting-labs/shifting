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
import { APPROVAL_NUDGE_MS, REPLIES_NOTICE, announces, interrupts, needsAction, type AppNotice, type NoticeSnapshot } from './contracts';

/** Delivery state for the notices the backend lists, which clears, ages and merges them for the Mac and its phones alike. Resolving a notice
 * never changes its task or Home attention. */
export class NoticeStore {
  private initialized = false;
  private readonly seen = new Map<string, AppNotice['delivery']>();
  // Cleared here and not yet gone from the backend's list.
  private readonly removed = new Set<string>();
  private readonly notices = new Map<string, AppNotice>();
  private readonly popups = new Set<string>();
  private readonly viewed = new Set<string>();
  private readonly settling = new Map<string, { since: number; popup: boolean }>();
  private readonly nudged = new Set<string>();

  /** Returns the approvals whose alert came back because the agent stops waiting within a minute. */
  update(incoming: AppNotice[], now = Date.now()): string[] {
    const current = new Set(incoming.map(notice => notice.id));
    for (const id of this.notices.keys()) if (!current.has(id)) { this.notices.delete(id); this.popups.delete(id); }
    for (const key of this.removed) if (!current.has(key.startsWith(PASSIVE) ? key.slice(PASSIVE.length) : key)) this.removed.delete(key);
    for (const id of this.settling.keys()) if (!current.has(id)) this.settling.delete(id);
    for (const id of this.nudged) if (!current.has(id)) this.nudged.delete(id);
    const nudges: string[] = [];
    for (const notice of incoming) {
      if (this.removed.has(notice.id) || !interrupts(notice) && this.removed.has(`${PASSIVE}${notice.id}`)) continue;
      const known = this.seen.has(notice.id);
      const promoted = this.seen.get(notice.id) === 'PASSIVE' && announces(notice);
      // Let ordinary turn finalization release its worktree before calling it blocked.
      if (notice.kind === 'RECOVERY' && !known) {
        const pending = this.settling.get(notice.id);
        if (pending === undefined) { this.settling.set(notice.id, { since: now, popup: this.initialized }); continue; }
        if (now - pending.since < 10_000) continue;
      }
      this.notices.set(notice.id, notice);
      // A reminder that rang while Shifting was closed still alerts when it opens.
      const alerts = this.initialized || notice.kind === 'REMINDER';
      if (announces(notice) && (!known || promoted) && alerts && (this.settling.get(notice.id)?.popup ?? true)) this.popups.add(notice.id);
      if (promoted) this.viewed.delete(notice.id);
      // Passive results and notices already waiting at startup do not demand attention. Delivered work alerts once, then waits to be
      // read like any result; it never counts as waiting on the user.
      if (!announces(notice)) this.popups.delete(notice.id);
      if (!announces(notice) || !known && !alerts) this.viewed.add(notice.id);
      const left = notice.expiresAt === undefined ? Number.NaN : Date.parse(notice.expiresAt) - now;
      // Once, even after the alert was closed: in real use, one approval in five expired unanswered. A deadline already past
      // still counts while the approval is listed: the backend's wait does not count time the Mac sleeps.
      if (interrupts(notice) && left <= APPROVAL_NUDGE_MS && !this.nudged.has(notice.id) && !notice.id.startsWith(REPLIES_NOTICE)) {
        this.nudged.add(notice.id); this.popups.add(notice.id); this.viewed.delete(notice.id); nudges.push(notice.id);
      }
      this.remember(notice);
    }
    this.initialized = true;
    for (const id of this.viewed) if (!this.notices.has(id)) this.viewed.delete(id);
    return nudges;
  }

  dismiss(id: string): void { this.popups.delete(id); }

  /** A poll started before the answer may still deliver its first snapshot of this request. */
  resolved(id: string): void {
    this.remove(id);
    this.removed.add(id);
  }

  /** Takes a notice off while the backend clears it; false when it isn't listed. */
  remove(id: string): boolean {
    const notice = this.notices.get(id);
    if (notice === undefined) return false;
    // Reading a pending/passive source must not suppress a later serious finding on that same source.
    const key = interrupts(notice) ? id : `${PASSIVE}${id}`;
    this.notices.delete(id);
    this.removed.add(key); this.popups.delete(id); this.viewed.delete(id); this.settling.delete(id);
    return true;
  }

  /** The backend didn't take the clear: the notice shows again at the next read. */
  keep(id: string): void { this.removed.delete(id); this.removed.delete(`${PASSIVE}${id}`); }

  markViewed(id: string): void { this.viewed.add(id); this.dismiss(id); }

  snapshot(active: boolean, maxHeight = 600): NoticeSnapshot {
    const notices = [...this.notices.values()].sort((a, b) => Number(needsAction(b)) - Number(needsAction(a)) || newest(a, b));
    return { notices, popupIds: notices.filter(notice => this.popups.has(notice.id)).map(notice => notice.id),
      viewedIds: notices.filter(notice => this.viewed.has(notice.id)).map(notice => notice.id), active, maxHeight };
  }

  private remember(notice: AppNotice): void {
    this.seen.set(notice.id, notice.delivery);
    if (this.seen.size > 4096) {
      const removable = [...this.seen.keys()].find(key => !this.notices.has(key));
      if (removable !== undefined) this.seen.delete(removable);
    }
  }
}
const PASSIVE = 'passive:';
const newest = (a: AppNotice, b: AppNotice): number => Date.parse(b.occurredAt) - Date.parse(a.occurredAt) || a.id.localeCompare(b.id);
