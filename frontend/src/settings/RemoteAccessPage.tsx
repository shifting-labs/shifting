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
import { LostPhone } from '@shifting/remote/renderer';
import { Button } from '@shifting/ui/slate';
import { Cloud, LoaderCircle, Server, Smartphone, TriangleAlert, Wifi } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import type { CompanionView } from '../companion/contracts';
import { errorMessage } from '../errorMessage';
import { useLidClosed } from './LidClosedCard';
import { lidClosedStopsPhones, type LidClosedStatus } from './lidClosedModel';
import { Dialog, SettingsCard, SettingsRow, Toggle } from './primitives';
import { settingsRoute } from './routes';

/** "just now", "3 min ago", "2 h ago", or the day after a day. */
export function reachedAgo(at: number, now: number): string {
  const minutes = Math.floor((now - at) / 60_000);
  if (minutes < 1) return 'just now';
  if (minutes < 60) return `${minutes} min ago`;
  if (minutes < 24 * 60) return `${Math.floor(minutes / 60)} h ago`;
  return `on ${new Date(at).toLocaleDateString('en-US', { month: 'short', day: 'numeric' })}`;
}

/** A paired phone's route: on the Wi-Fi link or this Mac's server now, or when it last reached this Mac through iCloud. */
function PhoneRoute({ phone, now }: { phone: CompanionView['phones'][number]; now: number }) {
  const direct = phone.linked || phone.onServer;
  return <div className="setw-route-line">
    <span className={`setw-route${direct ? ' is-link' : ''}`}>
      {phone.linked ? <Wifi size={12} aria-hidden /> : phone.onServer ? <Server size={12} aria-hidden /> : <Cloud size={12} aria-hidden />}
      {phone.linked ? 'Connected over Wi-Fi now' : phone.onServer ? 'Connected through your server now'
        : phone.reachedAt === null ? 'iCloud' : `Last reached ${reachedAgo(phone.reachedAt, now)} · iCloud`}
    </span>
    {phone.pairedAt !== null && <span>Paired {new Date(phone.pairedAt).toLocaleDateString('en-US', { month: 'short', day: 'numeric' })}</span>}
  </div>;
}

/** iOS reports most phones as "iPhone", so the name on the row is the user's to change; it saves on blur or Enter, and an empty one
 * goes back to the saved name. The row remounts when the saved name changes. */
function PhoneName({ phone, busy, rename }: { phone: CompanionView['phones'][number]; busy: boolean; rename(grantID: string, name: string): void }) {
  const [name, setName] = useState(phone.name);
  const save = () => {
    const next = name.trim();
    if (!next) setName(phone.name);
    else if (next !== phone.name) rename(phone.grantID, next);
  };
  return <input aria-label="iPhone name" className="setw-phone-name" value={name} disabled={busy} maxLength={120} onChange={event => setName(event.target.value)}
    onBlur={save} onKeyDown={event => { if (event.key === 'Enter' && !event.nativeEvent.isComposing) save(); }} />;
}

type CompanionAction = 'enable' | 'disable' | 'rename' | 'check' | 'invite' | 'approve' | 'revoke';

export function RemoteAccessContents({ value, busy, name, setName, copied, now, act, renamePhone, copy, openLocalNetwork, lidClosed = null }: {
  value: CompanionView; busy: boolean; name: string; setName(name: string): void; copied: boolean; now: number;
  act(action: CompanionAction, id?: string): void; renamePhone(grantID: string, name: string): void; copy(): void; openLocalNetwork(): void;
  /** The Lid closed setting, read with the page; its row shows only while it keeps phones from reaching this Mac. */
  lidClosed?: LidClosedStatus | null;
}) {
  // Remove takes effect on the iPhone at once and only a new code brings it back, so it asks first.
  const [removing, setRemoving] = useState<CompanionView['phones'][number] | null>(null);
  const invitation = value.invitation !== null && value.invitation.expiresAt > now ? value.invitation : null;
  const phone = value.pendingPhone !== null && value.pendingPhone.expiresAt > now ? value.pendingPhone : null;
  const unavailable = value.availability === 'unavailable';
  // Turning access on waits for a whole iCloud sync, which can run for minutes and keeps the buttons off until it ends.
  const connecting = value.availability === 'connecting';
  // With access off, the name waits for the switch; with it on, a changed name saves and an emptied one goes back to the saved name.
  const rename = () => {
    if (!value.enabled) return;
    if (!name.trim()) setName(value.macName ?? '');
    else if (name.trim() !== value.macName) act('rename');
  };
  return <div className="setw-page">
    <h1>iPhone access</h1>
    {value.message !== null && <div className={value.availability === 'error' ? 'setw-error' : 'setw-row-empty'} role={value.availability === 'error' ? 'alert' : 'status'}>{value.message}</div>}
    <SettingsCard footer={unavailable ? <div className="setw-foot-row"><span>This build cannot connect to iCloud. Use a signed Shifting companion build.</span></div> : undefined}>
      <SettingsRow title="Allow iPhone access" subtitle="Paired iPhones can see and answer this Mac’s work. The work still runs on this Mac. Off also stops the Wi-Fi link.">
        <Toggle label="Allow iPhone access" on={value.enabled} disabled={!value.enabled && (busy || unavailable || !name.trim())}
          onChange={enabled => act(enabled ? 'enable' : 'disable')} />
      </SettingsRow>
      <SettingsRow title="Mac name">
        <input aria-label="Mac name" className="setw-input" value={name} disabled={busy} maxLength={120} onChange={event => setName(event.target.value)}
          onBlur={rename} onKeyDown={event => { if (event.key === 'Enter' && !event.nativeEvent.isComposing) rename(); }} />
      </SettingsRow>
      <SettingsRow title="iCloud connection" subtitle={connecting ? <span className="setw-link-note">
        <span className="sh-spinner is-spinning"><LoaderCircle size={14} aria-hidden /></span>
        {value.lastSyncedAt === null ? 'Connecting to iCloud. The first sync can take a while.' : 'Connecting to iCloud…'}
      </span> : value.lastSyncedAt === null ? 'No successful sync yet.'
        : <span className="setw-link-note"><span className="setw-dot is-ok" />Connected · last sync {new Date(value.lastSyncedAt).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' })}</span>}>
        <Button variant="outline" type="button" className="setw-btn" disabled={busy || unavailable} onClick={() => act('check')}>Check connection</Button>
      </SettingsRow>
      {value.contentBytes !== null && <SettingsRow title="Synced storage" subtitle={value.contentBytes > 100_000_000
        ? 'More than 100 MB was found, which points to a problem. Shifting removed copies it can rebuild.' : undefined}>
        <span className="setw-row-value">{Math.round(value.contentBytes / 1_000_000)} MB in iCloud</span>
      </SettingsRow>}
      {value.enabled && <SettingsRow title="Wi-Fi link" subtitle={value.localNetworkDenied
        ? <span className="setw-link-note is-warn"><TriangleAlert size={14} aria-hidden />Local Network is off for Shifting, so iPhones reach this Mac only through iCloud</span>
        : 'iPhones on the same Wi-Fi connect directly; elsewhere they use iCloud'}>
        {value.localNetworkDenied && <Button variant="outline" type="button" className="setw-btn" onClick={openLocalNetwork}>Open Privacy Settings…</Button>}
      </SettingsRow>}
      {value.enabled && lidClosed !== null && lidClosedStopsPhones(lidClosed) && <SettingsRow title="Lid closed"
        subtitle="This Mac sleeps when you close the lid, so iPhones can’t reach it then.">
        <Button variant="outline" type="button" className="setw-btn" onClick={() => { window.location.hash = settingsRoute('general'); }}>Change…</Button>
      </SettingsRow>}
    </SettingsCard>
    {value.enabled && <>
      <div className="setw-section"><span className="setw-section-title">Pair an iPhone</span></div>
      <SettingsCard footer={<div className="setw-foot-row"><span>Enter the pairing code in the iPhone app, then approve that phone here. Codes expire after five minutes.</span></div>}>
        <SettingsRow title={invitation === null ? 'New pairing code' : 'Pairing code ready'} subtitle={invitation === null ? busy && connecting ? 'You can create a code once iCloud connects.' : 'A code can pair one phone.' : `Expires ${new Date(invitation.expiresAt).toLocaleTimeString()}`}>
          <Button variant="outline" type="button" className="setw-btn" disabled={busy || unavailable} onClick={() => act('invite')}>{invitation === null ? 'Create code' : 'Replace code'}</Button>
        </SettingsRow>
        {invitation !== null && <SettingsRow title="Enter this code on your iPhone">
          <output aria-label="Six-digit pairing code" className="setw-pair-code">{invitation.code}</output>
          <Button variant="outline" type="button" className="setw-btn" onClick={copy}>{copied ? 'Copied' : 'Copy code'}</Button>
        </SettingsRow>}
        {phone !== null && <SettingsRow title={`Approve ${phone.name}?`} subtitle={<>
          Approve the iPhone you are pairing to connect it to this Mac.
          <details><summary>Connection details</summary>Phone key: {phone.fingerprint}</details>
        </>}>
          <Button type="button" className="setw-btn-primary" disabled={busy} onClick={() => act('approve')}>Approve iPhone</Button>
        </SettingsRow>}
      </SettingsCard>
    </>}
    <div className="setw-section"><span className="setw-section-title">Paired iPhones</span></div>
    <SettingsCard>
      {value.phones.length === 0 ? <div className="setw-row-empty">No iPhones paired.</div> : value.phones.map(phone => <div key={phone.grantID} className="setw-row setw-phone">
        <span className="setw-phone-tile"><Smartphone size={16} aria-hidden /></span>
        <div className="setw-row-main">
          <div className="setw-row-title"><PhoneName key={phone.name} phone={phone} busy={busy} rename={renamePhone} /></div>
          <div className="setw-row-sub"><PhoneRoute phone={phone} now={now} /></div>
        </div>
        <div className="setw-row-controls">
          <Button variant="destructive" type="button" className="setw-btn is-danger" disabled={busy} onClick={() => setRemoving(phone)}>Remove</Button>
        </div>
      </div>)}
    </SettingsCard>
    {removing !== null && <Dialog title={`Remove ${removing.name}?`} confirmLabel="Remove iPhone" danger confirmDisabled={busy}
      onCancel={() => setRemoving(null)} onConfirm={() => {
        act('revoke', removing.grantID);
        setRemoving(null);
      }}>
      <p className="remote-text">It stops seeing and answering this Mac’s work at once. To use it again, pair it with a new code.</p>
      <LostPhone />
    </Dialog>}
  </div>;
}

export default function RemoteAccessPage() {
  const [value, setValue] = useState<CompanionView | null>(null);
  const [name, setName] = useState('My Mac');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [copied, setCopied] = useState(false);
  const [now, setNow] = useState(Date.now());
  const [lidClosed] = useLidClosed();
  // Every sync publishes the view; only a saved name that changed replaces what is in the field, so typing is never overwritten.
  const savedName = useRef<string | null>(null);
  useEffect(() => {
    let active = true;
    const receive = (next: CompanionView) => {
      if (!active) return;
      setValue(next);
      if (next.macName !== null && next.macName !== savedName.current) { savedName.current = next.macName; setName(next.macName); }
    };
    const unsubscribe = window.bridge.onCompanionChanged(receive);
    void window.bridge.readCompanion().then(receive).catch(failure => { if (active) setError(errorMessage(failure)); });
    const timer = setInterval(() => setNow(Date.now()), 1000);
    return () => { active = false; unsubscribe(); clearInterval(timer); };
  }, []);
  const act = (action: CompanionAction, id?: string) => {
    if (busy && action !== 'disable' || value === null) return;
    const pending = value.pendingPhone;
    if (action === 'approve' && pending === null || action === 'revoke' && id === undefined) return;
    setBusy(true); setError(null); setCopied(false);
    const request = action === 'enable' ? window.bridge.enableCompanion(name.trim())
      : action === 'rename' ? window.bridge.renameCompanion(name.trim())
      : action === 'disable' ? window.bridge.disableCompanion()
        : action === 'check' ? window.bridge.checkCompanion()
          : action === 'invite' ? window.bridge.createCompanionInvitation()
            : action === 'approve' && pending !== null ? window.bridge.approveCompanion(pending.invitationID, pending.claimID)
              : id !== undefined ? window.bridge.revokeCompanion(id) : Promise.resolve(value);
    void request.then(setValue).catch(failure => setError(errorMessage(failure))).finally(() => setBusy(false));
  };
  const renamePhone = (grantID: string, phoneName: string) => {
    if (busy) return;
    setBusy(true); setError(null);
    void window.bridge.renameCompanionPhone(grantID, phoneName).then(setValue).catch(failure => setError(errorMessage(failure))).finally(() => setBusy(false));
  };
  return <>{error !== null && <div className="setw-error" role="alert">{error}</div>}
    {value === null ? <div className="setw-row-empty">Loading iPhone access…</div> : <RemoteAccessContents value={value} busy={busy} name={name} setName={setName}
      copied={copied} now={now} act={act} renamePhone={renamePhone} lidClosed={lidClosed} openLocalNetwork={() => void window.bridge.openLocalNetworkPrivacy().catch(failure => setError(errorMessage(failure)))} copy={() => {
        if (value.invitation !== null) void navigator.clipboard.writeText(value.invitation.code).then(() => setCopied(true)).catch(failure => setError(errorMessage(failure)));
      }} />}
  </>;
}
