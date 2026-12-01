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
import { HelperCooldown, HelperFailure, type HelperClient } from './HelperClient';
import { publishedReceipts, requestReceipts, signedRequests, type RequestReceipt } from './requestTransport';
import { publishedSources, sameSource, sourceFeed, type SourceRevision } from './sourceTransport';
import { readProjection, readRequests, readRoute } from './readTransport';

/** How long after phone work the Mac keeps checking iCloud every 5 seconds. */
const QUICK_WINDOW = 120_000;
/** How long after the last iCloud check a push may start another. */
const PUSH_GAP = 5_000;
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
    const key = `${row.kind}:${id}`;
    if (seen.has(key)) throw new Error('Duplicate mobile attention reference.');
    seen.add(key);
    return { id, kind: row.kind, workspaceID: row.workspaceID, taskID, turnID, decisionID, title: row.title,
      occurredAt, revision, status: row.status, expiresAt, deadline: row.deadline, ask: row.ask, ...(question ? { question } : {}),
      ...(approval ? { approval } : {}), ...(typeof row.verdict === 'string' ? { verdict: row.verdict } : {}) };
  });
  if (Buffer.byteLength(JSON.stringify(attention)) > 64 * 1024) throw new Error('The mobile attention index is too large.');
  const snapshot = { version: 1, tasks, truncated: data.truncated, attention, attentionTruncated: data.attentionTruncated };
  if (Buffer.byteLength(JSON.stringify(snapshot)) > 240 * 1024) throw new Error('The mobile task snapshot is too large.');
  return snapshot;
}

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
  /** Phones on the link now, by phone ID; the name this Mac gave each phone, and when it was paired and last reached this Mac, by grant ID. */
  private linkedPhones = new Set<string>();
  private phones = new Map<string, { name: string | null; pairedAt: number | null; reachedAt: number | null }>();
  private localNetworkDenied = false;
  /** While a phone is linked, the task snapshot is compared every few seconds, so a change reaches it without waiting for iCloud. */
  private watch?: ReturnType<typeof setInterval>;
  private published: string | null = null;
  private mutations: Promise<unknown> = Promise.resolve();

  /** iCloud can hold back its pushes, so for two minutes after the phone last saved something the Mac reads iCloud's change feed
   * every 5 seconds, and runs a turn as soon as it shows phone work. A throttled check ends them until that window is over. Each
   * check is an iCloud request: over ten minutes they found phone work about once in 200 checks, and iCloud slows down an
   * account that asks too often. */
  private quick?: ReturnType<typeof setInterval>;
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

  constructor(private readonly host: Host, private readonly now: () => number = () => performance.now()) {
    this.cooldown = new HelperCooldown(now);
    this.view = { enabled: false, availability: host.helper.available ? 'disabled' : 'unavailable', macName: null, invitation: null,
      pendingPhone: null, phones: [], localNetworkDenied: false, lastSyncedAt: null, contentBytes: null, message: null };
  }

  async start(): Promise<void> {
    if (this.timer !== undefined || this.stopped) return;
    this.phoneActiveAt = this.now();
    this.timer = setInterval(() => {
      const now = this.now();
      if (now - this.phoneActiveAt > 3_600_000 && now - this.turnStartedAt < 50_000) return;
      void this.synchronize();
    }, 20_000);
    this.timer.unref();
    await this.read();
    if (this.state?.enabled || this.cleanupPending) await this.synchronize();
  }

  stop(): void {
    this.stopped = true;
    this.generation += 1;
    this.watchLink(false);
    clearInterval(this.quick);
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
    if (this.quick !== undefined) return;
    this.quick = setInterval(() => { void this.quickCheck(); }, 5_000);
    this.quick.unref();
  }

  private async quickCheck(): Promise<void> {
    if (this.activeState(this.generation) === null || this.now() - this.phoneSeenAt > QUICK_WINDOW) {
      clearInterval(this.quick);
      this.quick = undefined;
      return;
    }
    // A linked phone sends its work by the link, so iCloud has nothing new for these checks; they resume if the link drops.
    if (this.watch === undefined) await this.checkCloud();
  }

  /** Only reads iCloud's change feed; phone work there starts a turn. */
  private async checkCloud(): Promise<void> {
    const generation = this.generation;
    const state = this.activeState(generation);
    if (state === null || this.checking || this.synchronizing !== null || this.cooldown.remainingSeconds() !== undefined) return;
    this.checking = true;
    this.pushed = false;
    try {
      const reply = await this.host.helper.request('cloudCheck', { state });
      if (reply.retryAfterSeconds !== undefined) throw new HelperFailure('iCloud asked the Mac to slow down.', 'cloudUnavailable', reply.retryAfterSeconds);
      if (reply.changed === true && this.current(generation)) {
        this.phoneSeen();
        this.refreshHint();
      }
    }
    catch (failure) {
      // The rest of the iCloud path must not be limited again: no fast checks until this window is over.
      if (failure instanceof HelperFailure) this.cooldown.defer(failure.retryAfterSeconds);
      this.quickPausedUntil = this.phoneSeenAt + QUICK_WINDOW;
      clearInterval(this.quick);
      this.quick = undefined;
    }
    finally {
      this.checking = false;
      this.checkedAt = this.now();
      this.takePush();
    }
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
    const { invitation, pendingClaim } = this.state;
    // A pairing's records aren't phone work in the change feed; a turn reads them by name until a phone's claim is here.
    if (invitation !== null && invitation.expiresAt > Date.now() && pendingClaim === null) void this.synchronize();
    else void this.checkCloud();
  }

  refreshHint(): void {
    if (this.timer === undefined || this.stopped || this.suspended || !this.state?.enabled && !this.cleanupPending) return;
    this.phoneActiveAt = this.now();
    this.hinted = true;
    if (this.synchronizing === null) this.scheduleRefresh(this.generation);
  }

  /** The link brought a request or read: taken at once, beside any iCloud turn, without calling iCloud. */
  linkHint(): void {
    if (this.timer === undefined || this.stopped || this.suspended || !this.state?.enabled) return;
    this.phoneActiveAt = this.now();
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
      // Receipts still go to iCloud, the record, on the turn this starts.
      if (admitted) this.refreshHint();
    };
    // A failed link turn changes nothing on screen: the phone falls back to iCloud, which the next turn reads.
    this.linking = run().catch(() => undefined).finally(() => {
      this.linking = null;
      if (this.linkHinted && this.current(generation)) void this.exchangeLink();
    });
    return this.linking;
  }

  /** The helper's word on which phones are on the link and which it heard from: each is reached now, and so is one just off the link. */
  private presence(reply: { linkedPhones?: unknown; reachedPhones?: unknown; localNetworkDenied?: unknown }): void {
    const ids = (value: unknown) => Array.isArray(value) ? value.slice(0, 64).map(companionID) : [];
    const linked = new Set(ids(reply.linkedPhones));
    const reached = new Set([...ids(reply.reachedPhones), ...linked, ...[...this.linkedPhones].filter(phone => !linked.has(phone))]);
    this.linkedPhones = linked;
    if (reached.size > 0) this.phoneActiveAt = this.now();
    this.localNetworkDenied = reply.localNetworkDenied === true;
    this.watchLink(linked.size > 0);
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
      linked: this.linkedPhones.has(grant.phoneID.toLowerCase()) }));
  }

  private watchLink(value: boolean): void {
    if (!value || this.stopped) {
      clearInterval(this.watch);
      this.watch = undefined;
      return;
    }
    if (this.watch !== undefined) return;
    this.watch = setInterval(() => {
      if (this.synchronizing !== null || this.published === null) return;
      // Local only: a sync, which pushes to the linked phone before iCloud, runs only when the snapshot changed.
      this.host.backend('/snapshot').then(value => {
        if (JSON.stringify(taskSnapshot(value)) !== this.published) this.refreshHint();
      }).catch(() => undefined);
    }, 3_000);
    this.watch.unref();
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
        if (snapshot !== undefined) this.published = JSON.stringify(snapshot);
        this.presence(reply);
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
        this.publish({ availability: state.enabled ? 'ready' : 'disabled', lastSyncedAt: Date.now(), contentBytes: reply.contentBytes ?? null,
          message: requestMessage ?? limited ?? statusMessage ?? reply.message ?? null });
        // A drained cloud cursor can still leave reads waiting in the helper's bounded inbox.
        // Another turn at once only after a clean one: a request the Mac couldn't accept waits, rather than retrying in a loop.
        moreChanges = reply.moreChanges === true && requestMessage === null || readHandled;
        completed = true;
      }
      catch (failure) { if (this.current(generation)) await this.failed(failure); }
    };
    this.synchronizing = run().finally(() => {
      this.synchronizing = null;
      if (completed && (moreChanges && this.activeState(generation) !== null || this.hinted)) {
        this.scheduleRefresh(generation);
      }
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
