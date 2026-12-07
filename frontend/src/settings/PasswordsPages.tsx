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
import { Button } from '@shifting/ui/slate';
import { ChevronRight, Copy, Eye, EyeOff, Pencil, Search, Trash2 } from 'lucide-react';
import { useCallback, useEffect, useState } from 'react';
import type { SavedLogin } from '../types';
import { Dialog, SettingsCard, SettingsRow, Toggle } from './primitives';

export const PASSWORDS_ROUTE = '#/settings/personal/browser/passwords';
type Saved = { logins: SavedLogin[]; never: string[]; offers: boolean };

function message(cause: unknown): string {
  return cause instanceof Error ? cause.message : 'Unable to update saved passwords.';
}

function useSaved(): [Saved | null, () => void] {
  const [saved, setSaved] = useState<Saved | null>(null);
  const load = useCallback(() => { void window.bridge.listPasswords().then(setSaved, () => setSaved({ logins: [], never: [], offers: true })); }, []);
  useEffect(load, [load]);
  return [saved, load];
}

const site = (origin: string) => origin.replace(/^https:\/\//, '');

/** Settings → Browser → Passwords and passkeys. */
export function PasswordsCard() {
  const [saved, load] = useSaved();
  const [note, setNote] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  if (saved === null) return null;
  const sites = new Set(saved.logins.map(login => login.origin)).size;
  return <>
    <div className="setw-section"><span className="setw-section-title">Passwords and passkeys</span></div>
    <SettingsCard>
      <SettingsRow title="Saved passwords" subtitle={`${saved.logins.length === 1 ? '1 sign-in' : `${saved.logins.length} sign-ins`} on ${sites === 1 ? '1 site' : `${sites} sites`}, shared by every space. Filled after Touch ID.`}>
        <Button variant="outline" type="button" className="setw-btn" onClick={() => { window.location.hash = PASSWORDS_ROUTE; }}>Manage</Button>
      </SettingsRow>
      <SettingsRow title="Offer to save passwords">
        <Toggle on={saved.offers} label="Offer to save passwords" onChange={offers => { void window.bridge.setOfferPasswords(offers).then(load, cause => setError(message(cause))); }} />
      </SettingsRow>
      <SettingsRow title="Import passwords" subtitle={note ?? 'From a CSV file exported by Chrome or Apple Passwords. Delete the file afterwards.'}>
        <Button variant="outline" type="button" className="setw-btn" onClick={() => {
          setError(null);
          void window.bridge.importPasswords().then(result => {
            if (result === null) return;
            setNote(`Imported ${result.added === 1 ? '1 sign-in' : `${result.added} sign-ins`}${result.skipped ? `; ${result.skipped} skipped` : ''}. Delete the file now.`);
            load();
          }, cause => setError(message(cause)));
        }}>Import CSV…</Button>
      </SettingsRow>
      <SettingsRow title="Passkeys" subtitle="Touch ID passkeys are kept in Shifting. Each works only in the space that made it." />
    </SettingsCard>
    {error !== null && <div className="setw-error" role="alert">{error}</div>}
  </>;
}

function EditDialog({ login, onDone, onCancel }: { login: SavedLogin; onDone: () => void; onCancel: () => void }) {
  const [username, setUsername] = useState(login.username);
  const [password, setPassword] = useState('');
  const [error, setError] = useState<string | null>(null);
  return <Dialog title={`Edit sign-in for ${site(login.origin)}`} confirmLabel="Save" onCancel={onCancel}
    onConfirm={() => { void window.bridge.editPassword(login.id, username, password).then(onDone, cause => setError(message(cause))); }}>
    <label className="setw-field-label" htmlFor="password-name">Name</label>
    <input id="password-name" value={username} onChange={event => setUsername(event.target.value)} />
    <label className="setw-field-label" htmlFor="password-value">New password</label>
    <input id="password-value" type="password" placeholder="Leave empty to keep it" value={password} onChange={event => setPassword(event.target.value)} />
    {error !== null && <div className="setw-error" role="alert">{error}</div>}
  </Dialog>;
}

/** Settings → Browser → Passwords: every saved sign-in. Showing or copying a password asks for Touch ID. */
export function PasswordsPage() {
  const [saved, load] = useSaved();
  const [query, setQuery] = useState('');
  const [shown, setShown] = useState<Record<string, string>>({});
  const [editing, setEditing] = useState<SavedLogin | null>(null);
  const [removing, setRemoving] = useState<SavedLogin | null>(null);
  const [error, setError] = useState<string | null>(null);
  const act = (action: Promise<unknown>, after?: () => void) => { setError(null); void action.then(() => after?.(), cause => setError(message(cause))); };
  const words = query.trim().toLowerCase();
  const logins = (saved?.logins ?? []).filter(login => !words || `${login.origin} ${login.username}`.toLowerCase().includes(words));
  return <div className="setw-page">
    <div className="setw-crumbs"><a href="#/settings/personal/browser">Browser</a><ChevronRight size={12} aria-hidden="true" /><span>Passwords</span></div>
    <h1>Passwords</h1>
    <label className="setw-search-field"><Search size={14} aria-hidden="true" />
      <input type="search" placeholder="Search sites and usernames" aria-label="Search passwords" value={query} onChange={event => setQuery(event.target.value)} /></label>
    <div className="setw-footnote">Showing or copying a password asks for Touch ID.</div>
    <SettingsCard>
      {saved !== null && logins.length === 0 && <SettingsRow title={saved.logins.length === 0 ? 'No saved passwords yet' : 'No sign-in matches'} />}
      {logins.map(login => <SettingsRow key={login.id} title={site(login.origin)} subtitle={login.username || 'No name'}>
        <span className="setw-mono password-value">{shown[login.id] ?? '••••••••'}</span>
        <Button variant="ghost" size="icon" type="button" aria-label={`${shown[login.id] ? 'Hide' : 'Show'} the password for ${site(login.origin)}`}
          onClick={() => shown[login.id]
            ? setShown(({ [login.id]: _, ...rest }) => rest)
            : act(window.bridge.revealPassword(login.id).then(password => setShown(current => ({ ...current, [login.id]: password }))))}>
          {shown[login.id] ? <EyeOff size={15} /> : <Eye size={15} />}
        </Button>
        <Button variant="ghost" size="icon" type="button" aria-label={`Copy the password for ${site(login.origin)}`} onClick={() => act(window.bridge.copyPassword(login.id))}><Copy size={15} /></Button>
        <Button variant="ghost" size="icon" type="button" aria-label={`Edit the sign-in for ${site(login.origin)}`} onClick={() => setEditing(login)}><Pencil size={15} /></Button>
        <Button variant="ghost" size="icon" type="button" aria-label={`Delete the sign-in for ${site(login.origin)}`} onClick={() => setRemoving(login)}><Trash2 size={15} /></Button>
      </SettingsRow>)}
    </SettingsCard>
    {error !== null && <div className="setw-error" role="alert">{error}</div>}
    {(saved?.never.length ?? 0) > 0 && <>
      <div className="setw-section"><span className="setw-section-title">Never saved</span><span className="setw-section-note">Shifting won't offer to save passwords on these sites.</span></div>
      <SettingsCard>
        {saved?.never.map(origin => <SettingsRow key={origin} title={site(origin)}>
          <Button variant="outline" type="button" className="setw-btn" onClick={() => act(window.bridge.removeNeverSite(origin), load)}>Remove</Button>
        </SettingsRow>)}
      </SettingsCard>
    </>}
    {editing && <EditDialog login={editing} onCancel={() => setEditing(null)} onDone={() => { setEditing(null); load(); }} />}
    {removing && <Dialog title={`Delete the sign-in for ${site(removing.origin)}?`} confirmLabel="Delete" danger onCancel={() => setRemoving(null)}
      onConfirm={() => act(window.bridge.removePassword(removing.id), () => { setRemoving(null); load(); })}>
      <p>{removing.username || 'This sign-in'} is deleted from Shifting. Your account on the site stays.</p>
    </Dialog>}
  </div>;
}
