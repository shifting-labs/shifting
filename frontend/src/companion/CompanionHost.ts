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
import { createHash } from 'node:crypto';
import { BackendHttpError } from '../backendHttpError';
import { companionID, companionName, object, parseClaim, parseIdentity, parseInvitation, parseState, type CompanionState, type CompanionView } from './contracts';
import { HelperCooldown, HelperFailure, type HelperClient, type HelperReply } from './HelperClient';
import { publishedReceipts, requestReceipts, signedRequests, type RequestReceipt } from './requestTransport';
import { publishedSources, sameSource, sourceFeed, type SourceRevision } from './sourceTransport';
import { readProjection, readRequests, readRoute, watchedReads, type WatchedRead } from './readTransport';

/** How long after phone work the Mac counts a phone as active, and looks at its inbox more often. */
const QUICK_WINDOW = 120_000;
/** Inbox looks, as [a phone active, none]: slow while pushes announce the phone's work, fast when a look found work no push did. */
const TRUSTED_LOOKS = [30_000, 60_000];
const UNTRUSTED_LOOKS = [5_000, 20_000];
/** While a code waits for a phone, a turn reads the pairing records this often: as often as the phone looks for the Mac's answer.
 * ponytail: a whole turn, at most 5 minutes per code; a helper call that reads only the pairing if a paired Mac's turns cost too much. */
const PAIRING_LOOK = 2_000;
/** How long after the last iCloud check a push may start another. */
const PUSH_GAP = 5_000;
/** A paired Mac's full sync, which renews leases, sweeps, and sends anything a missed hint left behind. Changes and phone work don't
 * wait for it. */
const SAFETY_PASS = 600_000;
/** An agent writing text changes its task many times a second, so a task hint compares status at most this often. */
const STATUS_GAP = 2_000;
/** A watched read runs again at most this often, however fast its task changes. */
const WATCH_GAP = 250;
/** A page followed through a Remote server goes at most this fast, in its own bytes a millisecond: up to 30 MB an hour on the wire,
 * however often it changes. On the same Wi-Fi nothing counts its bytes. */
const SERVER_PACE = 4.7;
/** A watched read: what its last answer showed, whether a run is under way or due again, and when the next may begin. */
type Watch = { read: WatchedRead; until: number; last: string | null; running: boolean; again: boolean; next: number; timer?: ReturnType<typeof setTimeout> };
/** A Live Activity's step count goes at most this often, as Apple budgets updates; a new phase goes at once. */
const ACTIVITY_STEPS_GAP = 30_000;
const ACTIVITY_ENDS = new Set(['done', 'failed', 'stopped']);
/** Each status save in iCloud wakes the phones. A change with no new decision, result or stop waits this long after the last save: the
 * shorter while a phone was active in the last ten minutes. A linked phone gets each change at once. */
const ACTIVE_STATUS_GAP = 10_000;
const QUIET_STATUS_GAP = 120_000;
/** Waits that never keep the app from quitting. */
const delay = (milliseconds: number) => new Promise<void>(resolve => { setTimeout(resolve, milliseconds).unref(); });
/** What a page shows: its answer without the times that move on every read, and a turn's run time to the minute, as the phone says it. */
const shownBy = (data: string) => Buffer.from(data, 'base64').toString().replace(/"(generatedAt|expiresAt|elapsedMilliseconds)":(\d+)/g,
  (_, name: string, value: string) => name === 'elapsedMilliseconds' ? String(Math.floor(Number(value) / 60_000)) : '');
// After these the saved pairing can't be used: access turns off, and the phone pairs again.
const RESET_CODES = new Set(['accountChanged', 'identityChanged']);

/** What Settings shows about this Mac: its model, such as MacBook Pro, when macOS reports one, and the running Shifting version. */
export interface MacFacts { model: string | null; version: string }

/** The model name in `system_profiler SPHardwareDataType -json` output, such as MacBook Pro; null when it isn't there. */
export function hardwareModel(report: string): string | null {
  try {
    const name: unknown = (JSON.parse(report) as { SPHardwareDataType?: { machine_name?: unknown }[] }).SPHardwareDataType?.[0]?.machine_name;
    return typeof name === 'string' && name.trim() && Buffer.byteLength(name) <= 64 ? name.trim() : null;
  }
  catch { return null; }
}

/** A Live Activity a phone follows one of this Mac's tasks with, through its Remote server, as the helper says. */
export interface ActivityFollow { phoneID: string; activityID: string; taskID: string; expiresAt: number }
export type ActivityPhase = 'working' | 'needsYou' | 'done' | 'failed' | 'stopped';
/** What a Live Activity shows, as the phone's widget reads it: plain, never the task's words. */
interface ActivityState { phase: ActivityPhase; steps: number | null; startedAt: number }

export function activityFollows(value: unknown): ActivityFollow[] {
  if (!Array.isArray(value) || value.length > 64) throw new Error('Invalid activity follows.');
  return value.map(item => {
    const row = object(item);
    if (typeof row.taskID !== 'string' || !row.taskID || Buffer.byteLength(row.taskID) > 256 || !Number.isSafeInteger(row.expiresAt)) {
      throw new Error('Invalid activity follow.');
    }
    return { phoneID: companionID(row.phoneID), activityID: companionID(row.activityID), taskID: row.taskID, expiresAt: row.expiresAt as number };
  });
}

/** A task's status as its activity's phase, as the phone reads status: waiting or blocked needs you. */
export function activityPhase(status: string): ActivityPhase {
  switch (status) {
    case 'RUNNING': return 'working';
    case 'COMPLETED': return 'done';
    case 'FAILED': return 'failed';
    case 'STOPPED': return 'stopped';
    default: return 'needsYou';
  }
}

interface Host {
  helper: Pick<HelperClient, 'available' | 'request' | 'stop'>;
  backend(path: string, body?: object): Promise<unknown>;
  changed(view: CompanionView): void;
  mac(): Promise<MacFacts>;
  /** Brings a task up on this Mac's screen, as the phone's Open on Mac asked. */
  openTask(workspaceID: string, taskID: string): void;
}

export function taskSnapshot(value: unknown): object {
  const data = object(value);
  if (data.version !== 1 || !Array.isArray(data.tasks) || data.tasks.length > 200 || typeof data.truncated !== 'boolean') throw new Error('Invalid mobile task snapshot.');
  const tasks = data.tasks.map(item => {
    const row = object(item);
    const result: Record<string, unknown> = {};
    for (const key of ['id', 'workspaceID', 'title', 'repository', 'kind', 'targetID', 'status', 'agent']) {
      if (typeof row[key] !== 'string' || (row[key] as string).length > 8192) throw new Error('Invalid mobile task summary.');
      result[key] = row[key];
    }
    for (const key of ['startedAt', 'expiresAt', 'pullRequestNumber']) {
      if (!(key !== 'startedAt' && row[key] === null) && (!Number.isSafeInteger(row[key]) || (row[key] as number) < 0)) throw new Error('Invalid mobile task time.');
      result[key] = row[key];
    }
    return result;
  });
  if (!Array.isArray(data.attention) || data.attention.length > 200 || typeof data.attentionTruncated !== 'boolean') throw new Error('Invalid mobile attention index.');
  const seen = new Set<string>();
  const attention = data.attention.map(item => {
    const row = object(item);
    const id = companionID(row.id).toLowerCase();
    const taskID = companionID(row.taskID).toLowerCase();
    const turnID = row.turnID === null ? null : companionID(row.turnID).toLowerCase();
    const decisionID = row.decisionID === null ? null : companionID(row.decisionID).toLowerCase();
    if (!['result', 'decision'].includes(String(row.kind)) || !['available', 'pending', 'resolved', 'denied', 'cancelled', 'expired'].includes(String(row.status))
      || typeof row.workspaceID !== 'string' || !row.workspaceID.trim() || Buffer.byteLength(row.workspaceID) > 256 || [...row.workspaceID].some(character => character.charCodeAt(0) < 32 || character.charCodeAt(0) === 127)
      || typeof row.title !== 'string' || Buffer.byteLength(row.title) > 256) throw new Error('Invalid mobile attention reference.');
    for (const key of ['occurredAt', 'revision', 'expiresAt']) {
      if (!Number.isSafeInteger(row[key]) || (row[key] as number) < 0) throw new Error('Invalid mobile attention time.');
    }
    const occurredAt = row.occurredAt as number;
    const revision = row.revision as number;
    const expiresAt = row.expiresAt as number;
    if (expiresAt <= occurredAt) throw new Error('Invalid mobile attention expiry.');
    if (row.kind === 'decision') {
      if (row.status === 'available' || decisionID !== id || turnID === null || row.deadline !== occurredAt + 300_000
        || (row.status === 'pending' ? revision !== 0 : revision < occurredAt)
        || expiresAt !== (revision === 0 ? Number(row.deadline) : revision) + 7 * 86_400_000) throw new Error('Invalid mobile decision reference.');
    } else if (row.status !== 'available' || row.deadline !== null || decisionID !== null
      || (turnID !== null ? turnID !== id || revision !== 0 : id !== taskID || revision < occurredAt)) throw new Error('Invalid mobile result reference.');
    // Only a pending decision says whether it asks for an approval or an answer; its alert names that, never the question.
    if (row.kind === 'decision' && row.status === 'pending' ? !['approval', 'question'].includes(String(row.ask)) : row.ask !== null) {
      throw new Error('Invalid mobile decision kind.');
    }
    // A lone pending question's text and option labels let the phone answer before its task read arrives.
    let question: { id: string; text: string; options: string[] } | undefined;
    if (row.question !== undefined && row.question !== null) {
      const value = object(row.question);
      const options = value.options;
      if (row.kind !== 'decision' || row.status !== 'pending' || row.ask !== 'question'
        || typeof value.text !== 'string' || !value.text.trim() || Buffer.byteLength(value.text) > 2048
        || !Array.isArray(options) || options.length > 16 || new Set(options).size !== options.length
        || options.some(option => typeof option !== 'string' || !option.trim() || Buffer.byteLength(option) > 256)) throw new Error('Invalid mobile decision question.');
      question = { id: companionID(value.id).toLowerCase(), text: value.text, options: options as string[] };
    }
    // A pending approval's command and where it runs let the phone answer before its task read arrives.
    let approval: { command: string | null; repository: string | null; hosts: string[] } | undefined;
    if (row.approval !== undefined && row.approval !== null) {
      const value = object(row.approval);
      const hosts = value.hosts;
      const text = (field: unknown, maximum: number) => field === undefined || field === null
        || typeof field === 'string' && field.trim() !== '' && Buffer.byteLength(field) <= maximum;
      if (row.kind !== 'decision' || row.status !== 'pending' || row.ask !== 'approval' || !text(value.command, 2048) || !text(value.repository, 256)
        || !Array.isArray(hosts) || hosts.length > 32 || hosts.some(host => typeof host !== 'string' || !text(host, 256))) throw new Error('Invalid mobile decision approval.');
      approval = { command: (value.command ?? null) as string | null, repository: (value.repository ?? null) as string | null, hosts: hosts as string[] };
    }
    // The sentence its Home card shows, for the unlocked notification banner: a pending decision's or a result's only.
    if (row.verdict !== undefined && row.verdict !== null && (row.kind === 'decision' && row.status !== 'pending' || typeof row.verdict !== 'string'
      || !row.verdict.trim() || Buffer.byteLength(row.verdict) > 400)) throw new Error('Invalid mobile attention verdict.');
    // When Home cleared a result, here or on a phone, so the phone takes its notification away.
    if (row.clearedAt !== undefined && row.clearedAt !== null && (row.kind !== 'result' || !Number.isSafeInteger(row.clearedAt)
      || (row.clearedAt as number) < occurredAt)) throw new Error('Invalid mobile result clear.');
    const key = `${row.kind}:${id}`;
    if (seen.has(key)) throw new Error('Duplicate mobile attention reference.');
    seen.add(key);
    return { id, kind: row.kind, workspaceID: row.workspaceID, taskID, turnID, decisionID, title: row.title,
      occurredAt, revision, status: row.status, expiresAt, deadline: row.deadline, ask: row.ask, ...(question ? { question } : {}),
      ...(approval ? { approval } : {}), ...(typeof row.verdict === 'string' ? { verdict: row.verdict } : {}),
      ...(typeof row.clearedAt === 'number' ? { clearedAt: row.clearedAt } : {}) };
  });
  if (Buffer.byteLength(JSON.stringify(attention)) > 64 * 1024) throw new Error('The mobile attention index is too large.');
  // The reminders ringing on the phones: each alerts with its own words, and leaves once done or snoozed. Left out when none ring.
  const ringing = data.reminders ?? [];
  if (!Array.isArray(ringing) || ringing.length > 20) throw new Error('Invalid mobile reminders.');
  const reminders = ringing.map(item => {
    const row = object(item);
    if (typeof row.title !== 'string' || !row.title.trim() || Buffer.byteLength(row.title) > 256 || [...row.title].some(character => character.charCodeAt(0) < 32 || character.charCodeAt(0) === 127)
      || !Number.isSafeInteger(row.at) || (row.at as number) < 0 || !Number.isSafeInteger(row.ringsAt) || (row.ringsAt as number) < 0) throw new Error('Invalid mobile reminder.');
    return { id: companionID(row.id), title: row.title, at: row.at, ringsAt: row.ringsAt };
  });
  const snapshot = { version: 1, tasks, truncated: data.truncated, attention, attentionTruncated: data.attentionTruncated, ...(reminders.length > 0 ? { reminders } : {}) };
  if (Buffer.byteLength(JSON.stringify(snapshot)) > 240 * 1024) throw new Error('The mobile task snapshot is too large.');
  return snapshot;
}

/** What goes to iCloud at once with its alerts, rather than waiting for the status gap: decisions, results and ringing reminders. */
const urgent = (snapshot: object): string => JSON.stringify([(snapshot as { attention: unknown }).attention, (snapshot as { reminders?: unknown }).reminders ?? []]);

export class CompanionHost {
  private state: CompanionState | null = null;
  private view: CompanionView;
  private generation = 0;
  private stopped = false;
  private suspended = false;
  private suspensionRevoked = false;
  private cleanupPending = false;
  private cooldown: HelperCooldown;
  private timer?: ReturnType<typeof setInterval>;
  private continuation?: ReturnType<typeof setTimeout>;
  private hinted = false;
  private synchronizing: Promise<void> | null = null;
  private linkHinted = false;
  private linking: Promise<void> | null = null;
  /** Phones on the link and on the server now, by phone ID; the name this Mac gave each phone, and when it was paired and last
   * reached this Mac, by grant ID. */
  private linkedPhones = new Set<string>();
  /** Reads phones watch, by their signed interest. */
  private watches = new Map<string, Watch>();
  /** Live Activities phones follow this Mac's tasks with; what each was last sent, and when its task was last looked at. */
  private follows: ActivityFollow[] = [];
  private activities = new Map<string, { sent: ActivityState | null; at: number }>();
  private activityTimer?: ReturnType<typeof setTimeout>;
  private serverPhones = new Set<string>();
  private endingRemoved = false;
  private phones = new Map<string, { name: string | null; pairedAt: number | null; reachedAt: number | null }>();
  private localNetworkDenied = false;
  /** The status iCloud and the link last got, as JSON, and when iCloud last got one. */
  private published: string | null = null;
  private publishedAttention: string | null = null;
  private linked: string | null = null;
  private cloudStatusAt = Number.NEGATIVE_INFINITY;
  /** A task hint compares status once per STATUS_GAP; a change held back from iCloud is sent when its gap is over. */
  private statusTimer?: ReturnType<typeof setTimeout>;
  private trailingStatus?: ReturnType<typeof setTimeout>;
  private statusRunning: Promise<void> | null = null;
  private statusAgain = false;
  private statusCheckedAt = Number.NEGATIVE_INFINITY;
  private statusFailed = false;
  /** Receipts go out when a request changes; one that couldn't go waits for the next 20-second tick. */
  private receipting: Promise<void> | null = null;
  private receiptsAgain = false;
  private receiptsFailed = false;
  /** The last sync showed that iCloud is limiting this Mac; the next call that succeeds clears it. */
  private limitShown = false;
  /** A full sync that failed runs again at the next tick, as what it publishes, such as a deletion lease, may still be waiting. */
  private syncFailed = false;
  private mutations: Promise<unknown> = Promise.resolve();

  /** iCloud can hold back its pushes, so for two minutes after the phone last saved something the Mac reads iCloud's change feed
   * every 5 seconds, and runs a turn as soon as it shows phone work. A throttled check ends them until that window is over. Each
   * check is an iCloud request: over ten minutes they found phone work about once in 200 checks, and iCloud slows down an
   * account that asks too often. */
  /** The next timed look at the inbox, and when it's due. */
  private lookTimer?: ReturnType<typeof setTimeout>;
  private lookDue = Number.POSITIVE_INFINITY;
  /** Whether the last phone work found came with a push: then timed looks back off. */
  private pushesTrusted = false;
  /** Phones whose app was open at the last look at the inbox. */
  private sessions = 0;
  private phoneSeenAt = Number.NEGATIVE_INFINITY;
  private quickPausedUntil = Number.NEGATIVE_INFINITY;
  private checking = false;

  /** A push may be about another device, so it starts only that check, which saves nothing: a turn can save this Mac's status,
   * and two Macs would wake each other in turn. One too soon after a check waits, and shares whichever check comes next. */
  private pushed = false;
  private pushTimer?: ReturnType<typeof setTimeout>;
  private checkedAt = Number.NEGATIVE_INFINITY;
  private readonly opened = new Set<string>();
  /** After an hour without phone work or a link, the 20-second iCloud turn runs only once a minute. */
  private phoneActiveAt = Number.NEGATIVE_INFINITY;
  private turnStartedAt = Number.NEGATIVE_INFINITY;

  constructor(private readonly host: Host, private readonly now: () => number = () => performance.now(),
    private readonly random: () => number = Math.random) {
    this.cooldown = new HelperCooldown(now);
    this.view = { enabled: false, availability: host.helper.available ? 'disabled' : 'unavailable', macName: null, invitation: null,
      pendingPhone: null, phones: [], localNetworkDenied: false, lastSyncedAt: null, contentBytes: null, message: null };
  }

  async start(): Promise<void> {
    if (this.timer !== undefined || this.stopped) return;
    this.phoneActiveAt = this.now();
    this.timer = setInterval(() => this.tick(), 20_000);
    this.timer.unref();
    this.scheduleLook();
    await this.read();
    if (this.state?.enabled || this.cleanupPending) await this.synchronize();
    void this.followChanges();
  }

  /** Every 20 seconds. Pairing, cleanup and a Mac with no phone yet run the full sync, which reads pairing records by name. A paired
   * Mac runs it every ten minutes; its looks at iCloud for phone work keep their own time. */
  private tick(): void {
    const now = this.now();
    // After an hour with no phone, once a minute is enough.
    if (now - this.phoneActiveAt > 3_600_000 && now - Math.max(this.turnStartedAt, this.checkedAt) < 50_000) return;
    if (this.fullSyncDue()) {
      void this.synchronize();
      return;
    }
    // What couldn't go out when it changed tries again here.
    if (this.receiptsFailed) this.receiptsHint();
    if (this.statusFailed) this.statusHint();
  }

  /** Pairing, cleanup, a Mac with no phone yet, a failed sync and the ten-minute pass take the full sync instead of a look. */
  private fullSyncDue(): boolean {
    const invitation = this.state?.invitation ?? null;
    return this.activeState(this.generation) === null || this.syncFailed || invitation !== null && invitation.expiresAt > Date.now()
      || this.now() - this.turnStartedAt >= SAFETY_PASS;
  }

  /** A code is open and no phone's claim is here yet. A pairing's records aren't phone work in the change feed: a turn reads them by
   * name. */
  private pairingOpen(): boolean {
    const state = this.state;
    return state !== null && state.invitation !== null && state.invitation.expiresAt > Date.now() && state.pendingClaim === null;
  }

  /** How long until the next look at the inbox. */
  private lookInterval(): number {
    if (this.pairingOpen()) return PAIRING_LOOK;
    const now = this.now();
    const active = now - this.phoneSeenAt <= QUICK_WINDOW && now >= this.quickPausedUntil;
    const interval = (this.pushesTrusted ? TRUSTED_LOOKS : UNTRUSTED_LOOKS)[active ? 0 : 1];
    // After an hour with no phone, once a minute is enough.
    return now - this.phoneActiveAt > 3_600_000 ? Math.max(interval, 60_000) : interval;
  }

  /** The next look, up to a fifth later at random, since many devices looking at once is one of the ways iCloud gets throttled. */
  private scheduleLook(): void {
    clearTimeout(this.lookTimer);
    this.lookTimer = undefined;
    this.lookDue = Number.POSITIVE_INFINITY;
    if (this.stopped || this.timer === undefined) return;
    const wait = this.lookInterval() * (1 + this.random() / 5);
    this.lookDue = this.now() + wait;
    this.lookTimer = setTimeout(() => this.look(), wait);
    this.lookTimer.unref();
  }

  /** After phone activity: the next look moves up if the new pace brings it sooner. */
  private lookSooner(): void {
    if (this.now() + this.lookInterval() < this.lookDue) this.scheduleLook();
  }

  /** A phone on the link or the server sends its work that way and gets each status change at once. */
  private directPhones(): boolean {
    return this.linkedPhones.size > 0 || this.serverPhones.size > 0;
  }

  private look(): void {
    this.lookTimer = undefined;
    this.lookDue = Number.POSITIVE_INFINITY;
    // Looks resume when the last direct phone leaves.
    const looked = this.pairingOpen() ? this.synchronize() : !this.fullSyncDue() && !this.directPhones() ? this.checkCloud() : Promise.resolve();
    void looked.finally(() => { if (this.lookTimer === undefined) this.scheduleLook(); });
  }

  /** Waits for the backend's word that a task or a phone request changed, and sends what changed at once. */
  private async followChanges(): Promise<void> {
    let after = -1;
    let seen: { tasks: number; requests: number } | null = null;
    while (!this.stopped) {
      if (this.activeState(this.generation) === null) {
        // Nothing to send with access off or no phone; checked again shortly, as after pairing.
        seen = null;
        after = -1;
        await delay(20_000);
        continue;
      }
      try {
        const value = object(await this.host.backend(`/changes?after=${after}`));
        const { version, tasks, requests } = value;
        if (![version, tasks, requests].every(item => Number.isSafeInteger(item) && (item as number) >= 0)) throw new Error('Invalid companion changes.');
        if (seen === null || requests !== seen.requests) this.receiptsHint();
        if (seen === null || tasks !== seen.tasks) {
          this.statusHint();
          this.watchHint();
        }
        seen = { tasks: tasks as number, requests: requests as number };
        after = version as number;
      }
      catch { if (!this.stopped) await delay(5_000); }
    }
  }

  /** A phone request changed on the Mac: its receipt goes out now, by the link and iCloud. */
  private receiptsHint(): void {
    if (this.stopped) return;
    // iCloud asked the Mac to wait: the next tick after that sends them.
    if (this.cooldown.remainingSeconds() !== undefined) {
      this.receiptsFailed = true;
      return;
    }
    if (this.receipting !== null) {
      this.receiptsAgain = true;
      return;
    }
    const generation = this.generation;
    this.receipting = this.exchangeRequests(generation, []).then(() => { this.receiptsFailed = false; },
      () => { this.receiptsFailed = true; }).finally(() => {
      this.receipting = null;
      if (this.receiptsAgain) {
        this.receiptsAgain = false;
        this.receiptsHint();
      }
    });
  }

  /** A task changed on the Mac: status is compared at most every two seconds. */
  private statusHint(): void {
    if (this.stopped || this.statusTimer !== undefined) return;
    if (this.statusRunning !== null) {
      this.statusAgain = true;
      return;
    }
    this.statusTimer = setTimeout(() => {
      this.statusTimer = undefined;
      this.statusRunning = this.sendStatus().then(() => { this.statusFailed = false; }, () => { this.statusFailed = true; }).finally(() => {
        this.statusRunning = null;
        if (this.statusAgain) {
          this.statusAgain = false;
          this.statusHint();
        }
      });
    }, Math.max(0, this.statusCheckedAt + STATUS_GAP - this.now()));
    this.statusTimer.unref();
  }

  /** New decisions, results and stops go to iCloud at once with their alerts; other changes go to a phone on the link or the server
   * at once and to iCloud once their gap is over. */
  private async sendStatus(): Promise<void> {
    this.statusCheckedAt = this.now();
    const generation = this.generation;
    if (this.activeState(generation) === null) return;
    // A running sync read status before this change.
    if (this.synchronizing !== null) {
      this.statusAgain = true;
      return;
    }
    const source = await this.exchangeSources(generation);
    if (source === null) return;
    const snapshot = taskSnapshot(await this.host.backend('/snapshot'));
    if (this.follows.length > 0) await this.updateActivities(generation, snapshot).catch(() => undefined);
    const state = this.activeState(generation);
    const json = JSON.stringify(snapshot);
    if (state === null || json === this.published) return;
    const attention = urgent(snapshot);
    const gap = this.now() - this.phoneActiveAt < 600_000 ? ACTIVE_STATUS_GAP : QUIET_STATUS_GAP;
    const wait = Math.max(this.cloudStatusAt + gap - this.now(), (this.cooldown.remainingSeconds() ?? 0) * 1000);
    if (attention !== this.publishedAttention && this.cooldown.remainingSeconds() === undefined || wait <= 0) {
      const reply = await this.host.helper.request('publishStatus', { state, snapshot, source });
      this.cooldown.defer(reply.retryAfterSeconds);
      if (!this.current(generation)) return;
      this.statusSent(snapshot);
      clearTimeout(this.trailingStatus);
      this.trailingStatus = undefined;
      return;
    }
    if (this.directPhones() && json !== this.linked) {
      await this.host.helper.request('linkStatus', { state, snapshot, source });
      if (this.current(generation)) this.linked = json;
    }
    if (this.trailingStatus === undefined) {
      this.trailingStatus = setTimeout(() => {
        this.trailingStatus = undefined;
        this.statusHint();
      }, Math.min(wait, 600_000));
      this.trailingStatus.unref();
    }
  }

  /** Each followed task's Live Activity gets a new phase at once, and a new step count once ACTIVITY_STEPS_GAP has passed since its task
   * was last looked at; one that ended gets nothing more. A count held back goes when its gap is over. */
  private async updateActivities(generation: number, snapshot: object): Promise<void> {
    const tasks = (snapshot as { tasks: { id: string; workspaceID: string; status: string; startedAt: number }[] }).tasks;
    const now = this.now();
    const looked: string[] = [];
    const updates: { phoneID: string; activityID: string; state: ActivityState; priority: 'high' | 'low' }[] = [];
    let due = Number.POSITIVE_INFINITY;
    for (const follow of this.follows) {
      const task = tasks.find(row => row.id.toLowerCase() === follow.taskID.toLowerCase());
      const known = this.activities.get(follow.activityID) ?? { sent: null, at: Number.NEGATIVE_INFINITY };
      if (task === undefined || follow.expiresAt <= Date.now() || known.sent !== null && ACTIVITY_ENDS.has(known.sent.phase)) continue;
      const phase = activityPhase(task.status);
      const moved = known.sent === null || known.sent.phase !== phase || known.sent.startedAt !== task.startedAt;
      if (!moved && now - known.at < ACTIVITY_STEPS_GAP) {
        due = Math.min(due, known.at + ACTIVITY_STEPS_GAP);
        continue;
      }
      looked.push(follow.activityID);
      const state = { phase, steps: await this.stepCount(task) ?? known.sent?.steps ?? null, startedAt: task.startedAt };
      if (moved || state.steps !== known.sent?.steps) updates.push({ phoneID: follow.phoneID, activityID: follow.activityID, state, priority: moved ? 'high' : 'low' });
    }
    for (const activity of looked) this.activities.set(activity, { sent: this.activities.get(activity)?.sent ?? null, at: now });
    const state = this.activeState(generation);
    if (updates.length > 0 && state !== null) {
      await this.host.helper.request('activityUpdates', { state, updates });
      for (const update of updates) this.activities.set(update.activityID, { sent: update.state, at: now });
    }
    if (due < Number.POSITIVE_INFINITY && this.activityTimer === undefined) {
      this.activityTimer = setTimeout(() => {
        this.activityTimer = undefined;
        this.statusHint();
      }, due - now);
      this.activityTimer.unref();
    }
  }

  /** The newest turn's step count, as the task's page shows it, running or ended; null when there's none or it can't be read. */
  private async stepCount(task: { id: string; workspaceID: string }): Promise<number | null> {
    try {
      const turns = object(await this.host.backend(readRoute({ kind: 'taskTurns', workspaceID: task.workspaceID, taskID: task.id, before: null }))).turns;
      const newest: unknown = Array.isArray(turns) ? turns.at(-1) : undefined;
      const count = newest === undefined ? null : object(newest).stepCount;
      return Number.isSafeInteger(count) && (count as number) >= 0 ? count as number : null;
    }
    catch { return null; }
  }

  /** iCloud has this status, and with it the alerts it names. */
  private statusSent(snapshot: object): void {
    this.published = JSON.stringify(snapshot);
    this.linked = this.published;
    this.publishedAttention = urgent(snapshot);
    this.cloudStatusAt = this.now();
  }

  stop(): void {
    this.stopped = true;
    this.generation += 1;
    clearTimeout(this.statusTimer);
    clearTimeout(this.trailingStatus);
    clearTimeout(this.activityTimer);
    clearTimeout(this.lookTimer);
    clearInterval(this.timer);
    clearTimeout(this.continuation);
    clearTimeout(this.pushTimer);
    this.host.helper.stop();
  }

  private phoneSeen(): void {
    const now = this.now();
    this.phoneActiveAt = now;
    if (this.stopped || now < this.quickPausedUntil) return;
    this.phoneSeenAt = now;
    this.lookSooner();
  }

  /** Reads iCloud's change feed and brings back the phone work it finds, which the Mac admits and answers at once; it saves nothing
   * else. */
  private async checkCloud(): Promise<void> {
    const generation = this.generation;
    const state = this.activeState(generation);
    if (state === null || this.checking || this.synchronizing !== null || this.cooldown.remainingSeconds() !== undefined) return;
    this.checking = true;
    // Whether a push asked for this look, so work it finds says whether pushes are arriving.
    const announced = this.pushed;
    this.pushed = false;
    let reply: HelperReply | null = null;
    try {
      reply = await this.host.helper.request('cloudCheck', { state });
      if (reply.retryAfterSeconds !== undefined) throw new HelperFailure('iCloud asked the Mac to slow down.', 'cloudUnavailable', reply.retryAfterSeconds);
    }
    catch (failure) {
      reply = null;
      // The rest of the iCloud path must not be limited again: no fast checks until this window is over.
      if (failure instanceof HelperFailure) this.cooldown.defer(failure.retryAfterSeconds);
      this.quickPausedUntil = this.phoneSeenAt + QUICK_WINDOW;
    }
    finally {
      this.checking = false;
      this.checkedAt = this.now();
    }
    if (reply !== null && this.current(generation)) {
      this.presence(reply);
      this.noteSessions(reply);
      if (this.limitShown) {
        this.limitShown = false;
        this.publish({ message: null });
      }
      if (reply.changed === true) {
        this.pushesTrusted = announced;
        this.phoneSeen();
        try {
          await this.exchangeRequests(generation, reply.requests);
          await this.exchangeReads(generation, reply.readRequests);
        }
        // A full sync reads them again.
        catch { this.refreshHint(); }
      }
      // More phone work waited than one check takes: the next one runs now.
      if (reply.changed === true && reply.moreChanges === true && this.current(generation)) {
        void this.checkCloud();
        return;
      }
    }
    this.scheduleLook();
    this.takePush();
  }

  /** iCloud told the helper that something changed. */
  cloudHint(): void {
    this.pushed = true;
    this.takePush();
  }

  private takePush(): void {
    clearTimeout(this.pushTimer);
    this.pushTimer = undefined;
    if (!this.pushed || this.timer === undefined || this.stopped || this.suspended || !this.state?.enabled
      || this.checking || this.synchronizing !== null) return;
    const now = this.now();
    const wait = Math.max(this.checkedAt + PUSH_GAP - now, this.quickPausedUntil - now, (this.cooldown.remainingSeconds() ?? 0) * 1000);
    if (wait > 0) {
      // In steps, worked out again each time: Node fires a timer past its 24-day limit at once.
      this.pushTimer = setTimeout(() => this.takePush(), Math.min(wait, 60_000));
      this.pushTimer.unref();
      return;
    }
    // A pairing is read by the looks, every 2 seconds while its code is open.
    void this.checkCloud();
  }

  refreshHint(): void {
    if (this.timer === undefined || this.stopped || this.suspended || !this.state?.enabled && !this.cleanupPending) return;
    this.phoneActiveAt = this.now();
    this.lookSooner();
    this.hinted = true;
    if (this.synchronizing === null) this.scheduleRefresh(this.generation);
  }

  /** The link brought a request or read: taken at once, beside any iCloud turn, without calling iCloud. */
  linkHint(): void {
    if (this.timer === undefined || this.stopped || this.suspended || !this.state?.enabled) return;
    this.phoneActiveAt = this.now();
    this.lookSooner();
    this.linkHinted = true;
    if (this.linking === null) void this.exchangeLink();
  }

  private exchangeLink(): Promise<void> {
    this.linkHinted = false;
    const generation = this.generation;
    const run = async () => {
      const state = parseState(await this.host.backend('/state'));
      if (!this.current(generation)) return;
      this.receive(state);
      if (this.activeState(generation) === null) return;
      const reply = await this.host.helper.request('linkInbox', { state });
      if (!this.current(generation)) return;
      this.presence(reply);
      // The helper hands over one turn's worth of a burst at a time; the rest is taken right after this.
      if (reply.moreChanges === true) this.linkHinted = true;
      const admitted = signedRequests(reply.requests).length > 0;
      await this.exchangeRequests(generation, reply.requests, true);
      await this.exchangeLinkReads(generation, reply.readRequests);
      // Receipts go to iCloud too, which keeps them for a phone that leaves the link.
      if (admitted) this.receiptsHint();
    };
    // A failed link turn changes nothing on screen: the phone falls back to iCloud, which the next turn reads.
    this.linking = run().catch(() => undefined).finally(() => {
      this.linking = null;
      if (this.linkHinted && this.current(generation)) void this.exchangeLink();
    });
    return this.linking;
  }

  /** The helper's word on which phones are on the link and which it heard from: each is reached now, and so is one just off the link. */
  /** A phone's app is open: the Mac looks more often while it stays, and an app that just opened gets fresh status at once. */
  private noteSessions(reply: HelperReply): void {
    const sessions = reply.sessions ?? 0;
    if (sessions > this.sessions) {
      this.cloudStatusAt = Number.NEGATIVE_INFINITY;
      this.statusHint();
    }
    this.sessions = sessions;
    if (sessions > 0) this.phoneSeen();
  }

  /**
   * Phones someone took off this Mac's server account from another device, as one does with a lost phone: each loses this Mac too, on
   * every path, but for one that was paired again since, which the server then lets back in.
   */
  private async endRemoved(removed: { phoneID: string; removedAt: number }[]): Promise<void> {
    if (this.endingRemoved) return;
    this.endingRemoved = true;
    try {
      // Read anew, so a pairing this window hasn't seen yet doesn't count as an old one.
      const phones = await this.host.backend('/phones');
      const pairedAt = new Map((Array.isArray(phones) ? phones : []).map(phone => [companionID(object(phone).grantID), Number(object(phone).pairedAt)]));
      for (const { phoneID, removedAt } of removed) {
        const grants = (this.state?.grants ?? []).filter(grant => grant.status === 'active' && grant.phoneID.toLowerCase() === phoneID);
        const newer = grants.filter(grant => (pairedAt.get(grant.grantID.toLowerCase()) ?? 0) > removedAt);
        for (const grant of grants) if (!newer.includes(grant)) await this.revoke(grant.grantID);
        if (newer.length > 0) await this.host.helper.request('serverDecide', { deviceID: phoneID, choice: 'readmit' });
      }
    }
    catch { /* the helper says it again with its next answer */ }
    finally { this.endingRemoved = false; }
  }

  private presence(reply: { linkedPhones?: unknown; reachedPhones?: unknown; serverPhones?: unknown; removedPhones?: unknown; watchedReads?: unknown;
    activityFollows?: unknown; localNetworkDenied?: unknown }): void {
    if (Array.isArray(reply.removedPhones) && reply.removedPhones.length > 0) {
      void this.endRemoved(reply.removedPhones.slice(0, 64).map(object).map(phone => ({ phoneID: companionID(phone.phoneID), removedAt: Number(phone.removedAt) })));
    }
    if (reply.watchedReads !== undefined) {
      try { this.watching(watchedReads(reply.watchedReads)); }
      catch { /* the watches stand until a reply that reads */ }
    }
    if (reply.activityFollows !== undefined) {
      try { this.following(activityFollows(reply.activityFollows)); }
      catch { /* the follows stand until a reply that reads */ }
    }
    const ids = (value: unknown) => Array.isArray(value) ? value.slice(0, 64).map(companionID) : [];
    const linked = new Set(ids(reply.linkedPhones));
    const onServer = new Set(ids(reply.serverPhones));
    const reached = new Set([...ids(reply.reachedPhones), ...linked, ...onServer, ...[...this.linkedPhones].filter(phone => !linked.has(phone))]);
    this.linkedPhones = linked;
    this.serverPhones = onServer;
    if (reached.size > 0) {
      this.phoneActiveAt = this.now();
      this.lookSooner();
    }
    this.localNetworkDenied = reply.localNetworkDenied === true;
    const now = Date.now();
    for (const grant of this.state?.grants ?? []) {
      if (grant.status !== 'active' || !reached.has(grant.phoneID.toLowerCase())) continue;
      const saved = this.phones.get(grant.grantID) ?? { name: null, pairedAt: null, reachedAt: null };
      this.phones.set(grant.grantID, { ...saved, reachedAt: now });
      // Kept to the minute: a phone on the link is reached every few seconds.
      if (saved.reachedAt === null || now - saved.reachedAt >= 60_000) {
        void this.host.backend('/phones/reached', { grantID: grant.grantID, reachedAt: now }).catch(() => undefined);
      }
    }
    this.publish({ phones: this.phoneRows(), localNetworkDenied: this.localNetworkDenied });
  }

  private async loadPhones(generation: number): Promise<void> {
    const value = await this.host.backend('/phones');
    if (!this.current(generation) || !Array.isArray(value)) return;
    const time = (at: unknown) => Number.isSafeInteger(at) && (at as number) > 0 ? at as number : null;
    for (const item of value.slice(0, 64)) {
      const phone = object(item);
      const saved = this.phones.get(companionID(phone.grantID));
      const reachedAt = Math.max(time(phone.reachedAt) ?? 0, saved?.reachedAt ?? 0);
      this.phones.set(companionID(phone.grantID), { name: phone.name === null || phone.name === undefined ? null : companionName(phone.name),
        pairedAt: time(phone.pairedAt), reachedAt: reachedAt > 0 ? reachedAt : null });
    }
    this.publish({ phones: this.phoneRows() });
  }

  private phoneRows(): CompanionView['phones'] {
    return (this.state?.grants ?? []).filter(grant => grant.status === 'active').map(grant => ({ grantID: grant.grantID,
      name: this.phones.get(grant.grantID)?.name ?? grant.phoneName,
      pairedAt: this.phones.get(grant.grantID)?.pairedAt ?? null, reachedAt: this.phones.get(grant.grantID)?.reachedAt ?? null,
      linked: this.linkedPhones.has(grant.phoneID.toLowerCase()), onServer: this.serverPhones.has(grant.phoneID.toLowerCase()) }));
  }

  private scheduleRefresh(generation: number): void {
    if (this.continuation !== undefined || !this.current(generation) || this.cooldown.remainingSeconds() !== undefined) return;
    this.continuation = setTimeout(() => {
      this.continuation = undefined;
      if (this.current(generation)) void this.synchronize();
    }, 0);
    this.continuation.unref();
  }

  async read(): Promise<CompanionView> {
    const generation = this.generation;
    try {
      const state = parseState(await this.host.backend('/state'));
      if (!this.current(generation)) return this.view;
      this.receive(state);
      await this.loadPhones(generation);
    }
    catch { if (this.current(generation)) this.publish({ message: 'Could not read iPhone access settings. Try again.', availability: 'error' }); }
    return this.view;
  }

  check(): Promise<CompanionView> {
    return this.mutate(async generation => {
      this.publish({ availability: 'connecting', message: null });
      await this.host.helper.request('checkConnection');
      if (this.current(generation)) this.publish({ availability: this.state?.enabled ? 'ready' : 'disabled', message: 'iCloud connection verified.' });
    });
  }

  enable(name: unknown): Promise<CompanionView> {
    const macName = companionName(name);
    this.generation += 1;
    this.host.helper.stop();
    return this.mutate(async generation => {
      await this.synchronizing;
      if (!this.current(generation)) return;
      this.publish({ availability: 'connecting', message: null });
      const reply = await this.host.helper.request('identity', { macName });
      if (!this.current(generation)) return;
      const state = parseState(await this.host.backend('/enable', parseIdentity(reply.identity)));
      if (this.current(generation)) { this.suspended = false; this.receive(state); }
    }, true);
  }

  /** Saved with re-issued grants, then synced, so the helper signs and publishes them and a snapshot under the new name. */
  rename(name: unknown): Promise<CompanionView> {
    return this.saveState('/rename', { macName: companionName(name) });
  }

  disable(): Promise<CompanionView> {
    // Invalidate a pending cloud reply before waiting for the durable local revocation.
    this.generation += 1;
    this.host.helper.stop();
    this.publish({ invitation: null, pendingPhone: null });
    return this.saveState('/disable', {});
  }

  invite(): Promise<CompanionView> {
    return this.mutate(async generation => {
      const state = parseState(await this.host.backend('/state'));
      if (!state.enabled || !this.current(generation)) throw new Error('Enable iPhone access first.');
      this.publish({ invitation: null });
      const reply = await this.host.helper.request('createInvitation', { state });
      const value = object(reply.invitation);
      const invitation = parseInvitation(value);
      if (typeof value.code !== 'string' || !/^[0-9]{6}$/.test(value.code)) throw new Error('Invalid pairing code.');
      if (!this.current(generation)) return;
      const saved = parseState(await this.host.backend('/invitation', invitation));
      if (this.current(generation)) {
        this.receive(saved);
        this.publish({ invitation: { ...invitation, code: value.code } });
      }
    }, true);
  }

  approve(invitationID: unknown, claimID: unknown): Promise<CompanionView> {
    const approval = { invitationID: companionID(invitationID), claimID: companionID(claimID) };
    return this.mutate(async generation => {
      const state = parseState(await this.host.backend('/approve', approval));
      if (!this.current(generation)) return;
      this.receive(state);
      await this.loadPhones(generation);
    }, true);
  }

  /**
   * A task host's phones: the phones of its owner's account, as its link helper checked that account's list. The backend gives each a
   * grant, as a Mac gives one to a phone it paired with, and revokes any other.
   */
  async accountPhones(phones: unknown): Promise<CompanionView> {
    if (!Array.isArray(phones) || phones.length > 32) throw new Error('Invalid account phones.');
    const listed = phones.map(phone => {
      const value = object(phone);
      if (typeof value.phoneName !== 'string' || typeof value.phonePublicKey !== 'string') throw new Error('Invalid account phone.');
      return { phoneID: companionID(value.phoneID), phoneName: value.phoneName, phonePublicKey: value.phonePublicKey };
    });
    return this.saveState('/account-phones', { phones: listed });
  }

  revoke(grantID: unknown): Promise<CompanionView> {
    const revocation = { grantID: companionID(grantID) };
    this.generation += 1;
    this.host.helper.stop();
    this.publish({ invitation: null });
    return this.saveState('/revoke', revocation);
  }

  /** iOS reports most phones as "iPhone", so the user names them here; the signed grant keeps the phone's own name. */
  renamePhone(grantID: unknown, name: unknown): Promise<CompanionView> {
    const change = { grantID: companionID(grantID), name: companionName(name, 'an iPhone name') };
    return this.mutate(async generation => {
      await this.host.backend('/phones/name', change);
      await this.loadPhones(generation);
    });
  }

  private current(generation: number): boolean { return !this.stopped && generation === this.generation; }

  /** Saves one change and shows the state the backend answers with, unless something newer started meanwhile. */
  private saveState(path: string, body: object): Promise<CompanionView> {
    return this.mutate(async generation => {
      const state = parseState(await this.host.backend(path, body));
      if (this.current(generation)) this.receive(state);
    }, true);
  }

  private mutate(operation: (generation: number) => Promise<void>, sync = false): Promise<CompanionView> {
    const generation = this.generation;
    const next = this.mutations.then(async () => {
      if (!this.current(generation)) return this.view;
      try {
        await operation(generation);
        if (sync && this.current(generation)) {
          // A pre-mutation sync may still be settling after the helper was stopped.
          await this.synchronizing;
          await this.synchronize(true);
        }
      }
      catch (failure) { if (this.current(generation)) await this.failed(failure); }
      return this.view;
    });
    this.mutations = next;
    return next;
  }

  private synchronize(force = false): Promise<void> {
    if (this.synchronizing !== null) return this.synchronizing;
    if (!this.suspended && this.cooldown.remainingSeconds() !== undefined) return Promise.resolve();
    if (this.stopped || this.suspended && this.suspensionRevoked || !this.host.helper.available
      || !this.suspended && !force && !this.state?.enabled && !this.cleanupPending) return Promise.resolve();
    clearTimeout(this.continuation);
    this.continuation = undefined;
    this.hinted = false;
    this.pushed = false;
    this.turnStartedAt = this.now();
    const generation = this.generation;
    let moreChanges = false;
    let completed = false;
    const run = async () => {
      try {
        if (this.suspended) {
          const disabled = parseState(await this.host.backend('/disable', {}));
          if (this.current(generation)) { this.receive(disabled); this.suspensionRevoked = true; }
          return;
        }
        const state = parseState(await this.host.backend('/state'));
        if (!this.current(generation) || state.macID === null) return;
        this.receive(state);
        let source: SourceRevision | null = null;
        let snapshot: ReturnType<typeof taskSnapshot> | undefined;
        let statusMessage: string | null = null;
        try {
          source = await this.exchangeSources(generation);
          if (!this.current(generation)) return;
          snapshot = source === null ? undefined : taskSnapshot(await this.host.backend('/snapshot'));
        }
        catch (failure) {
          if (failure instanceof HelperFailure && RESET_CODES.has(failure.code ?? '')) throw failure;
          // Status can wait for the next sync; phone requests must still be read.
          source = null;
          snapshot = undefined;
          statusMessage = 'Task status could not be published. It will retry.';
        }
        if (!this.current(generation)) return;
        const reply = await this.host.helper.request('synchronize', { state, ...(snapshot === undefined ? {} : { snapshot, source }) })
          .finally(() => { this.checkedAt = this.now(); });
        if (!this.current(generation)) return;
        if (snapshot !== undefined) this.statusSent(snapshot);
        this.presence(reply);
        this.noteSessions(reply);
        if (state.enabled && (Array.isArray(reply.requests) && reply.requests.length > 0 || Array.isArray(reply.readRequests) && reply.readRequests.length > 0)) {
          this.phoneSeen();
        }
        this.cooldown.defer(reply.retryAfterSeconds);
        if (state.enabled && reply.claim !== undefined && reply.claim !== null) {
          const saved = parseState(await this.host.backend('/claim', parseClaim(reply.claim)));
          if (!this.current(generation)) return;
          this.receive(saved);
        }
        const requestMessage = await this.exchangeRequests(generation, reply.requests);
        if (!this.current(generation)) return;
        const readHandled = await this.exchangeReads(generation, reply.readRequests);
        if (!this.current(generation)) return;
        if (reply.contentBytes !== undefined && (!Number.isSafeInteger(reply.contentBytes) || reply.contentBytes < 0)) throw new Error('Invalid companion storage usage.');
        if (!state.enabled) this.cleanupPending = reply.message !== undefined;
        // Without this, a long iCloud cooldown looks like a Mac that stopped answering.
        const wait = this.cooldown.remainingSeconds();
        const limited = wait === undefined ? null : `iCloud is limiting requests from this Mac. Sync resumes in about ${Math.ceil(wait / 60)} min.`;
        this.limitShown = limited !== null;
        this.publish({ availability: state.enabled ? 'ready' : 'disabled', lastSyncedAt: Date.now(), contentBytes: reply.contentBytes ?? null,
          message: requestMessage ?? limited ?? statusMessage ?? reply.message ?? null });
        // A drained cloud cursor can still leave reads waiting in the helper's bounded inbox.
        // Another turn at once only after a clean one: a request the Mac couldn't accept waits, rather than retrying in a loop.
        moreChanges = reply.moreChanges === true && requestMessage === null || readHandled;
        completed = true;
        // Status or deletion markers that couldn't go out go with the next tick's full sync.
        this.syncFailed = statusMessage !== null;
      }
      catch (failure) {
        this.syncFailed = true;
        if (this.current(generation)) await this.failed(failure);
      }
    };
    this.synchronizing = run().finally(() => {
      this.synchronizing = null;
      if (completed && (moreChanges && this.activeState(generation) !== null || this.hinted)) {
        this.scheduleRefresh(generation);
      }
      // A full sync read the inbox too, so the next look counts from it.
      this.scheduleLook();
      this.takePush();
    });
    return this.synchronizing;
  }

  private activeState(generation: number): CompanionState | null {
    return this.current(generation) && !this.suspended && this.state?.enabled && this.state.grants.some(grant => grant.status === 'active') ? this.state : null;
  }

  /** With `linkOnly`, receipts go only to the linked phone; the iCloud turn publishes and acknowledges them. */
  private async exchangeRequests(generation: number, requests: unknown, linkOnly = false): Promise<string | null> {
    if (this.activeState(generation) === null) return null;
    let message: string | null = null;
    for (const request of signedRequests(requests)) {
      if (this.activeState(generation) === null) return null;
      try { await this.host.backend('/requests', request); }
      catch { message = 'Some iPhone requests could not be accepted. They will retry.'; }
    }
    if (this.activeState(generation) === null) return null;
    const feed = await this.host.backend('/receipts');
    const state = this.activeState(generation);
    if (state === null) return null;
    const receipts = requestReceipts(feed, state);
    this.openRequested(receipts);
    if (receipts.length > 0) {
      // First to a phone on the link, which shows them at once; that lane is best effort, and iCloud below stays the record.
      try { await this.host.helper.request('linkReceipts', { state, receipts: receipts.slice(0, 32) }); }
      catch { /* iCloud carries them */ }
    }
    if (linkOnly) return message;
    // Small batches stay well inside the helper timeout; a timeout would otherwise discard every finished receipt in the call.
    for (let start = 0; start < receipts.length; start += 4) {
      const batch = receipts.slice(start, start + 4);
      const reply = await this.host.helper.request('publishReceipts', { state, receipts: batch });
      if (this.activeState(generation) === null) return null;
      const acknowledgements = publishedReceipts(reply.publishedReceipts, batch);
      if (acknowledgements.length > 0) await this.host.backend('/receipts/ack', { acknowledgements });
    }
    return message;
  }

  /** An Open on Mac the Mac accepted moments ago opens its task once; the same receipt read again, or after a restart, opens nothing. */
  private openRequested(receipts: RequestReceipt[]): void {
    for (const receipt of receipts) {
      const result = receipt.result;
      if (result?.kind !== 'openTask' || result.workspaceID === null || receipt.status !== 'completed' || this.opened.has(receipt.requestID)
        || Date.now() - receipt.updatedAt > 60_000) continue;
      if (this.opened.size > 64) this.opened.clear();
      this.opened.add(receipt.requestID);
      this.host.openTask(result.workspaceID, result.id);
    }
  }

  private async exchangeSources(generation: number): Promise<SourceRevision | null> {
    let state = this.activeState(generation);
    if (state === null) return null;
    let sources = sourceFeed(await this.host.backend('/sources'), state);
    if (this.activeState(generation) === null) return null;
    if (sources.pending.length > 0) {
      const reply = await this.host.helper.request('publishSources', { state, sources: { ...sources, checkpoint: null } });
      if (this.activeState(generation) === null) return null;
      this.cooldown.defer(reply.retryAfterSeconds);
      const publications = publishedSources(reply.publishedSources, sources.pending);
      await this.host.backend('/sources/ack', { macID: sources.macID, accountScope: sources.accountScope, publications });
      state = this.activeState(generation);
      if (state === null) return null;
      sources = sourceFeed(await this.host.backend('/sources'), state);
      if (this.activeState(generation) === null) return null;
    }
    if (sources.pending.length > 0 || sources.checkpoint === null || !sameSource(sources.current, sources.checkpoint.source)) return null;
    const reply = await this.host.helper.request('publishSources', { state, sources });
    if (this.activeState(generation) === null) return null;
    this.cooldown.defer(reply.retryAfterSeconds);
    publishedSources(reply.publishedSources, []);
    return sources.current;
  }

  /** One sync's reads, up to four, answered side by side against one source check. */
  private async exchangeReads(generation: number, requests: unknown): Promise<boolean> {
    const reads = readRequests(requests);
    if (reads.length === 0 || this.activeState(generation) === null) return false;
    const source = await this.exchangeSources(generation);
    if (source === null || this.activeState(generation) === null) return false;
    const answered = await Promise.allSettled(reads.map(async read => {
      const result = await this.answer(read);
      const state = this.activeState(generation);
      if (state === null) return false;
      const reply = await this.host.helper.request('publishReadResult', { state, request: read.request, ...result, source });
      this.cooldown.defer(reply.retryAfterSeconds);
      return true;
    }));
    const failure = answered.find(outcome => outcome.status === 'rejected');
    if (failure !== undefined) throw failure.reason;
    return answered.some(outcome => outcome.status === 'fulfilled' && outcome.value);
  }

  /** The link's reads, answered against the source iCloud already holds; a newer one waits for the iCloud turn. */
  private async exchangeLinkReads(generation: number, requests: unknown): Promise<void> {
    const reads = readRequests(requests);
    let state = this.activeState(generation);
    if (reads.length === 0 || state === null) return;
    const sources = sourceFeed(await this.host.backend('/sources'), state);
    if (sources.pending.length > 0 || sources.checkpoint === null || !sameSource(sources.current, sources.checkpoint.source)) {
      this.refreshHint();
      return;
    }
    await Promise.allSettled(reads.map(async read => {
      const result = await this.answer(read);
      state = this.activeState(generation);
      if (state !== null) await this.host.helper.request('linkReadResult', { state, request: read.request, ...result, source: sources.current });
    }));
  }

  /** The helper's follows as they stand: a new one gets its first state at once; what gone ones were sent is forgotten. */
  private following(follows: ActivityFollow[]): void {
    const fresh = follows.some(follow => !this.follows.some(known => known.activityID === follow.activityID));
    this.follows = follows;
    for (const activity of this.activities.keys()) {
      if (!follows.some(follow => follow.activityID === activity)) this.activities.delete(activity);
    }
    if (fresh) this.statusHint();
  }

  /** The helper's watches as they stand: a new one runs at once, which tells its phone this Mac answers watches; gone ones stop. */
  private watching(reads: WatchedRead[]): void {
    const keys = new Set<string>();
    for (const read of reads) {
      const key = read.request.payload;
      keys.add(key);
      const known = this.watches.get(key);
      if (known !== undefined) {
        known.until = read.until;
        continue;
      }
      this.watches.set(key, { read, until: read.until, last: null, running: false, again: false, next: Number.NEGATIVE_INFINITY });
      this.rerun(key);
    }
    for (const [key, watch] of this.watches) {
      if (!keys.has(key)) this.unwatch(key, watch);
    }
  }

  /** A task changed: each watched read runs again. */
  private watchHint(): void {
    for (const key of [...this.watches.keys()]) this.rerun(key);
  }

  /** At most one run per WATCH_GAP for each watch, one at a time; changes meanwhile make one more run after it. */
  private rerun(key: string): void {
    const watch = this.watches.get(key);
    if (watch === undefined) return;
    if (watch.until <= Date.now()) return this.unwatch(key, watch);
    if (watch.running) {
      watch.again = true;
      return;
    }
    const wait = watch.next - this.now();
    if (wait > 0) {
      if (watch.timer === undefined) {
        watch.timer = setTimeout(() => {
          watch.timer = undefined;
          this.rerun(key);
        }, wait);
        watch.timer.unref();
      }
      return;
    }
    watch.running = true;
    watch.next = this.now() + WATCH_GAP;
    void this.runWatch(watch).catch(() => undefined).finally(() => {
      watch.running = false;
      if (watch.again) {
        watch.again = false;
        this.rerun(key);
      }
    });
  }

  private unwatch(key: string, watch: Watch): void {
    clearTimeout(watch.timer);
    this.watches.delete(key);
  }

  /** Answers a watched read again, and sends the answer only when it shows something new, by the link or the server, never iCloud. */
  private async runWatch(watch: Watch): Promise<void> {
    const generation = this.generation;
    let state = this.activeState(generation);
    if (state === null) return;
    const sources = sourceFeed(await this.host.backend('/sources'), state);
    if (sources.pending.length > 0 || sources.checkpoint === null || !sameSource(sources.current, sources.checkpoint.source)) return;
    const result = await this.answer(watch.read);
    const shown = result.status === 'ok' ? shownBy(result.data) : result.message;
    state = this.activeState(generation);
    if (shown === watch.last || state === null) return;
    await this.host.helper.request('linkReadResult', { state, request: watch.read.request, ...result, source: sources.current });
    watch.last = shown;
    if (result.status === 'ok' && !this.linkedPhones.has(watch.read.phoneID)) watch.next = Math.max(watch.next, this.now() + result.data.length / SERVER_PACE);
  }

  private async answer(read: ReturnType<typeof readRequests>[number]): Promise<{ status: 'ok'; data: string } | { status: 'unavailable' | 'failed'; message: string }> {
    try {
      const data = await this.host.backend(readRoute(read.query));
      const shown = read.query.kind === 'catalog' ? { ...object(data), mac: await this.host.mac() } : data;
      return { status: 'ok', data: readProjection(read.query, shown) };
    }
    catch (failure) {
      return failure instanceof BackendHttpError && [404, 409].includes(failure.status) && failure.code === 'COMPANION_READ_UNAVAILABLE'
        ? { status: 'unavailable', message: 'This view is unavailable in its current Mac and repository scope.' }
        : { status: 'failed', message: 'This view could not be refreshed. The last received data may still be available.' };
    }
  }

  private async failed(failure: unknown): Promise<void> {
    if (failure instanceof HelperFailure) this.cooldown.defer(failure.retryAfterSeconds);
    if (failure instanceof HelperFailure && RESET_CODES.has(failure.code ?? '')) {
      this.generation += 1;
      this.suspended = true;
      this.suspensionRevoked = false;
      this.host.helper.stop();
      // Local authority is withdrawn even when the old iCloud account is no longer reachable for cleanup.
      try { this.receive(parseState(await this.host.backend('/disable', {}))); this.suspensionRevoked = true; }
      catch { this.publish({ enabled: false, invitation: null, pendingPhone: null, phones: [], localNetworkDenied: false }); }
      this.publish({ availability: 'error', message: failure.code === 'accountChanged'
        ? 'The iCloud account changed. Enable iPhone access again and pair your phone.'
        : 'This Mac\'s iPhone connection changed. Enable iPhone access again and pair your phone.' });
      return;
    }
    this.publish({ availability: failure instanceof HelperFailure && failure.code === 'unavailable' ? 'unavailable' : 'error',
      invitation: null,
      message: failure instanceof Error ? failure.message : 'The iPhone connection failed. Try again.' });
  }

  private receive(state: CompanionState): void {
    if (this.state !== null && state.revision < this.state.revision) return;
    if (state.enabled) this.cleanupPending = false;
    else if (state.macID !== null && (this.state === null || this.state.revision !== state.revision || this.state.enabled)) this.cleanupPending = true;
    this.state = state;
    let pendingPhone: CompanionView['pendingPhone'] = null;
    if (state.pendingClaim !== null && state.invitation !== null) {
      const claim = object(JSON.parse(Buffer.from(state.pendingClaim.payload, 'base64').toString('utf8')));
      const claimID = companionID(claim.claimID);
      const name = companionName(claim.phoneName);
      if (typeof claim.phonePublicKey !== 'string') throw new Error('Invalid pairing phone key.');
      pendingPhone = { invitationID: state.invitation.invitationID, claimID, name, expiresAt: state.invitation.expiresAt,
        fingerprint: createHash('sha256').update(Buffer.from(claim.phonePublicKey, 'base64')).digest('hex').slice(0, 16).replace(/(.{4})(?=.)/g, '$1 ') };
    }
    this.publish({ enabled: state.enabled, macName: state.macName, pendingPhone,
      phones: this.phoneRows(),
      invitation: state.invitation?.invitationID === this.view.invitation?.invitationID && state.invitation !== null ? this.view.invitation : null,
      availability: !this.host.helper.available ? 'unavailable' : state.enabled ? this.view.availability === 'disabled' ? 'connecting' : this.view.availability : 'disabled' });
  }

  private publish(change: Partial<CompanionView>): void { this.view = { ...this.view, ...change }; this.host.changed(this.view); }
}
