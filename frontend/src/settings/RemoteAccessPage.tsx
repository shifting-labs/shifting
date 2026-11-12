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
import { useEffect, useState } from 'react';
import type { CompanionView } from '../companion/contracts';
import { errorMessage } from '../errorMessage';
import { SettingsCard, SettingsRow, Toggle } from './primitives';

export function RemoteAccessContents({ value, busy, name, setName, copied, now, act, copy }: {
  value: CompanionView; busy: boolean; name: string; setName(name: string): void; copied: boolean; now: number;
  act(action: 'enable' | 'disable' | 'check' | 'invite' | 'approve' | 'revoke', id?: string): void; copy(): void;
}) {
  const invitation = value.invitation !== null && value.invitation.expiresAt > now ? value.invitation : null;
  const phone = value.pendingPhone !== null && value.pendingPhone.expiresAt > now ? value.pendingPhone : null;
  const unavailable = value.availability === 'unavailable';
  return <div className="setw-page">
    <h1>iPhone access</h1>
    <p className="setw-section-note">Pair your iPhone to see current tasks on this Mac. Both devices must use the same iCloud account.</p>
    {value.message !== null && <div className={value.availability === 'error' ? 'setw-error' : 'setw-row-empty'} role={value.availability === 'error' ? 'alert' : 'status'}>{value.message}</div>}
    <SettingsCard footer={<div className="setw-foot-row"><span>{unavailable ? 'This build cannot connect to iCloud. Use a signed ByteQuay companion build.'
      : 'ByteQuay must be open and this Mac awake. Task history and tool logs stay on this Mac.'}</span></div>}>
      <SettingsRow title="Allow iPhone access" subtitle="Shares current task summaries through your private iCloud database.">
        <Toggle label="Allow iPhone access" on={value.enabled} disabled={!value.enabled && (busy || unavailable || !name.trim())}
          onChange={enabled => act(enabled ? 'enable' : 'disable')} />
      </SettingsRow>
      <SettingsRow title="Mac name" subtitle="Shown beside this Mac’s tasks on your phone.">
        <input aria-label="Mac name" className="setw-input" value={value.enabled ? value.macName ?? name : name} disabled={busy || value.enabled}
          maxLength={120} onChange={event => setName(event.target.value)} />
      </SettingsRow>
      <SettingsRow title="iCloud connection" subtitle={value.lastSyncedAt === null ? 'No successful sync yet.' : `Last synced ${new Date(value.lastSyncedAt).toLocaleString()}`}>
        <button type="button" className="setw-btn" disabled={busy || unavailable} onClick={() => act('check')}>Check connection</button>
      </SettingsRow>
      {value.contentBytes !== null && <SettingsRow title="Synced storage" subtitle={value.contentBytes > 100_000_000
        ? 'More than 100 MB was found, which points to a problem. ByteQuay removed copies it can rebuild.'
        : 'Measured by the daily cleanup. Normal use takes a few MB of your iCloud storage.'}>
        <span>{(value.contentBytes / 1_000_000).toFixed(1)} MB</span>
      </SettingsRow>}
    </SettingsCard>
    {value.enabled && <>
      <div className="setw-section"><span className="setw-section-title">Pair an iPhone</span></div>
      <SettingsCard footer={<div className="setw-foot-row"><span>Enter the pairing code in the iPhone app, then approve that phone here. Codes expire after five minutes.</span></div>}>
        <SettingsRow title={invitation === null ? 'New pairing code' : 'Pairing code ready'} subtitle={invitation === null ? 'A code can pair one phone.' : `Expires ${new Date(invitation.expiresAt).toLocaleTimeString()}`}>
          <button type="button" className="setw-btn" disabled={busy || unavailable} onClick={() => act('invite')}>{invitation === null ? 'Create code' : 'Replace code'}</button>
        </SettingsRow>
        {invitation !== null && <SettingsRow title="Enter this code on your iPhone">
          <output aria-label="Six-digit pairing code" className="setw-pair-code">{invitation.code}</output>
          <button type="button" className="setw-btn" onClick={copy}>{copied ? 'Copied' : 'Copy code'}</button>
        </SettingsRow>}
        {phone !== null && <SettingsRow title={`Approve ${phone.name}?`} subtitle={<>
          Approve the iPhone you are pairing to connect it to this Mac.
          <details><summary>Connection details</summary>Phone key: {phone.fingerprint}</details>
        </>}>
          <button type="button" className="setw-btn-primary" disabled={busy} onClick={() => act('approve')}>Approve iPhone</button>
        </SettingsRow>}
      </SettingsCard>
    </>}
    <div className="setw-section"><span className="setw-section-title">Paired iPhones</span></div>
    <SettingsCard footer={<div className="setw-foot-row"><span>Removing a phone withdraws its ByteQuay access. Its already downloaded copies are cleared when it reconnects.</span></div>}>
      {value.phones.length === 0 ? <div className="setw-row-empty">No iPhones paired.</div> : value.phones.map(phone => <SettingsRow key={phone.grantID} title={phone.name}>
        <button type="button" className="setw-btn" disabled={busy} onClick={() => act('revoke', phone.grantID)}>Remove</button>
      </SettingsRow>)}
    </SettingsCard>
  </div>;
}

export default function RemoteAccessPage() {
  const [value, setValue] = useState<CompanionView | null>(null);
  const [name, setName] = useState('My Mac');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [copied, setCopied] = useState(false);
  const [now, setNow] = useState(Date.now());
  useEffect(() => {
    let active = true;
    const receive = (next: CompanionView) => { if (active) { setValue(next); if (next.macName !== null) setName(next.macName); } };
    const unsubscribe = window.bridge.onCompanionChanged(receive);
    void window.bridge.readCompanion().then(receive).catch(failure => { if (active) setError(errorMessage(failure)); });
    const timer = setInterval(() => setNow(Date.now()), 1000);
    return () => { active = false; unsubscribe(); clearInterval(timer); };
  }, []);
  const act = (action: 'enable' | 'disable' | 'check' | 'invite' | 'approve' | 'revoke', id?: string) => {
    if (busy && action !== 'disable' || value === null) return;
    const pending = value.pendingPhone;
    if (action === 'approve' && pending === null || action === 'revoke' && id === undefined) return;
    setBusy(true); setError(null); setCopied(false);
    const request = action === 'enable' ? window.bridge.enableCompanion(name.trim())
      : action === 'disable' ? window.bridge.disableCompanion()
        : action === 'check' ? window.bridge.checkCompanion()
          : action === 'invite' ? window.bridge.createCompanionInvitation()
            : action === 'approve' && pending !== null ? window.bridge.approveCompanion(pending.invitationID, pending.claimID)
              : id !== undefined ? window.bridge.revokeCompanion(id) : Promise.resolve(value);
    void request.then(setValue).catch(failure => setError(errorMessage(failure))).finally(() => setBusy(false));
  };
  return <>{error !== null && <div className="setw-error" role="alert">{error}</div>}
    {value === null ? <div className="setw-row-empty">Loading iPhone access…</div> : <RemoteAccessContents value={value} busy={busy} name={name} setName={setName}
      copied={copied} now={now} act={act} copy={() => {
        if (value.invitation !== null) void navigator.clipboard.writeText(value.invitation.code).then(() => setCopied(true)).catch(failure => setError(errorMessage(failure)));
      }} />}
  </>;
}
