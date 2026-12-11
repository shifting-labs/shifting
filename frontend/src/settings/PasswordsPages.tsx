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
import { ChevronRight, Copy, Eye, EyeOff, LockOpen, Pencil, Repeat, Search, ShieldAlert, Trash2, TriangleAlert } from 'lucide-react';
import { useCallback, useEffect, useState, type ReactNode } from 'react';
import type { PasswordCheckUp, SavedLogin } from '../types';
import { changePasswordAddress } from '../webAddress';
import { Dialog, SettingsCard, SettingsRow, Toggle } from './primitives';
import PasswordImport from './PasswordImport';
import Toast from '../Toast';

export const PASSWORDS_ROUTE = '#/settings/app/browser/passwords';
type Saved = { logins: SavedLogin[]; never: string[]; trusted: string[]; offers: boolean };

function message(cause: unknown): string {
  return cause instanceof Error ? cause.message : 'Unable to update saved passwords.';
}

function useSaved(): [Saved | null, () => void] {
  const [saved, setSaved] = useState<Saved | null>(null);
  const load = useCallback(() => { void window.bridge.listPasswords().then(setSaved, () => setSaved({ logins: [], never: [], trusted: [], offers: true })); }, []);
  useEffect(load, [load]);
  return [saved, load];
}

const site = (origin: string) => origin.replace(/^https?:\/\//, '');

function useCheckUp(): [PasswordCheckUp | null, () => void, (next: PasswordCheckUp) => void] {
  const [checkUp, setCheckUp] = useState<PasswordCheckUp | null>(null);
  const load = useCallback(() => { void window.bridge.getPasswordCheckUp().then(setCheckUp, () => setCheckUp(null)); }, []);
  useEffect(load, [load]);
  return [checkUp, load, setCheckUp];
}

type Mark = 'reused' | 'weak' | 'leaked';
type Marks = PasswordCheckUp['marks'][string];
const MARKS: { mark: Mark; label: string; icon: ReactNode }[] = [
  { mark: 'reused', label: 'Reused', icon: <Repeat size={14} aria-hidden="true" /> },
  { mark: 'weak', label: 'Weak', icon: <TriangleAlert size={14} aria-hidden="true" /> },
  { mark: 'leaked', label: 'Leaked', icon: <ShieldAlert size={14} aria-hidden="true" /> },
];
const has = (marks: Marks | undefined, mark: Mark) => marks !== undefined && (mark === 'reused' ? marks.reusedOn > 0 : marks[mark]);
const counts = (checkUp: PasswordCheckUp | null) => MARKS.map(entry => ({ ...entry, count: Object.values(checkUp?.marks ?? {}).filter(marks => has(marks, entry.mark)).length }))
  .filter(entry => entry.count > 0);
const day = (at: string) => new Date(at).toLocaleDateString(undefined, { month: 'short', day: 'numeric' });

/** Settings → Browser → Passwords and passkeys. */
export function PasswordsCard() {
  const [saved, load] = useSaved();
  const [checkUp] = useCheckUp();
  const [importing, setImporting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  if (saved === null) return null;
  const sites = new Set(saved.logins.map(login => login.origin)).size;
  return <>
    <div className="setw-section"><span className="setw-section-title">Passwords and passkeys</span></div>
    <SettingsCard>
      <SettingsRow title="Saved passwords" subtitle={`${saved.logins.length === 1 ? '1 sign-in' : `${saved.logins.length} sign-ins`} on ${sites === 1 ? '1 site' : `${sites} sites`}, shared by every space. Filled after Touch ID or your Mac password.`}>
        {counts(checkUp).map(({ mark, label, icon, count }) => <span key={mark} className="password-count" title={`${count} ${label.toLowerCase()}`}
          aria-label={`${count} ${label.toLowerCase()}`}>{icon}{count}</span>)}
        <Button variant="outline" type="button" className="setw-btn" onClick={() => { window.location.hash = PASSWORDS_ROUTE; }}>Manage</Button>
      </SettingsRow>
      <SettingsRow title="Offer to save passwords">
        <Toggle on={saved.offers} label="Offer to save passwords" onChange={offers => { void window.bridge.setOfferPasswords(offers).then(load, cause => setError(message(cause))); }} />
      </SettingsRow>
      <SettingsRow title="Import passwords" subtitle="From Chrome, Edge, Brave, Arc, Vivaldi or Safari, or a CSV file from another app.">
        <Button variant="outline" type="button" className="setw-btn" onClick={() => { setError(null); setImporting(true); }}>Import from…</Button>
      </SettingsRow>
      <SettingsRow title="Passkeys" subtitle="Touch ID passkeys are kept in Shifting. Each works only in the space that made it." />
    </SettingsCard>
    {error !== null && <div className="setw-error" role="alert">{error}</div>}
    {importing && <PasswordImport onClose={() => setImporting(false)} onImported={load} />}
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
  const [checkUp, loadCheckUp, setCheckUp] = useCheckUp();
  const [filter, setFilter] = useState<Mark | null>(null);
  const [checking, setChecking] = useState(false);
  const [query, setQuery] = useState('');
  const [shown, setShown] = useState<Record<string, string>>({});
  // After the owner allows one, macOS doesn't ask again for a minute; the line says so until then.
  const [allowedUntil, setAllowedUntil] = useState(0);
  const [, tick] = useState(0);
  useEffect(() => {
    const wait = allowedUntil - Date.now();
    if (wait <= 0) return;
    const timer = window.setTimeout(() => tick(count => count + 1), wait);
    return () => window.clearTimeout(timer);
  }, [allowedUntil]);
  const allowed = allowedUntil > Date.now();
  const [copied, setCopied] = useState<string | null>(null);
  const [editing, setEditing] = useState<SavedLogin | null>(null);
  const [removing, setRemoving] = useState<SavedLogin | null>(null);
  const [error, setError] = useState<string | null>(null);
  const act = (action: Promise<unknown>, after?: () => void) => { setError(null); void action.then(() => after?.(), cause => setError(message(cause))); };
  const words = query.trim().toLowerCase();
  const shownCounts = counts(checkUp);
  const showing = filter !== null && shownCounts.some(entry => entry.mark === filter) ? filter : null;
  const logins = (saved?.logins ?? []).filter(login => (!words || `${login.origin} ${login.username}`.toLowerCase().includes(words))
    && (showing === null || has(checkUp?.marks[login.id], showing)));
  const reload = () => { load(); loadCheckUp(); };
  const checkLeaks = () => {
    setError(null);
    setChecking(true);
    void window.bridge.checkPasswordLeaks().then(setCheckUp, cause => setError(message(cause))).finally(() => setChecking(false));
  };
  return <div className="setw-page">
    <div className="setw-crumbs"><a href="#/settings/app/browser">Browser</a><ChevronRight size={12} aria-hidden="true" /><span>Passwords</span></div>
    <h1>Passwords</h1>
    <label className="setw-search-field"><Search size={14} aria-hidden="true" />
      <input type="search" placeholder="Search sites and usernames" aria-label="Search passwords" value={query} onChange={event => setQuery(event.target.value)} /></label>
    {allowed
      ? <div className="setw-footnote password-allowed"><LockOpen size={14} aria-hidden="true" /><span>Allowed: showing and copying won’t ask again for 1 minute.</span>
        <Button variant="outline" type="button" className="setw-btn" onClick={() => act(window.bridge.lockPasswords(), () => { setAllowedUntil(0); setShown({}); })}>Lock now</Button></div>
      : <div className="setw-footnote">Showing, copying or filling a password asks for Touch ID or your Mac password.</div>}
    {(saved?.logins.length ?? 0) > 0 && <SettingsCard>
      <SettingsRow title="Check-up" subtitle={checking ? 'Checking for leaks…' : checkUp?.leaksCheckedAt ? `Last checked for leaks ${day(checkUp.leaksCheckedAt)}`
        : 'Checking for leaks sends the first 5 characters of each password\'s hash to Have I Been Pwned.'}>
        {shownCounts.length > 0 && <span className="setw-chips">{shownCounts.map(({ mark, label, icon, count }) =>
          <button key={mark} type="button" className={`setw-chip${showing === mark ? ' is-picked' : ''}`} aria-pressed={showing === mark}
            onClick={() => setFilter(showing === mark ? null : mark)}>{icon}{label} {count}</button>)}</span>}
        <Button variant="outline" type="button" className="setw-btn" disabled={checking} onClick={checkLeaks}>{checking ? 'Checking…' : 'Check for leaks'}</Button>
      </SettingsRow>
    </SettingsCard>}
    <SettingsCard>
      {saved !== null && logins.length === 0 && <SettingsRow title={saved.logins.length === 0 ? 'No saved passwords yet' : 'No sign-in matches'} />}
      {logins.map(login => {
        const marks = checkUp?.marks[login.id];
        const notes = [login.username || 'No name', marks?.reusedOn ? `Same password on ${marks.reusedOn} sites` : null, marks?.weak ? 'Weak' : null,
          marks?.leaked ? 'Leaked' : null].filter(note => note !== null).join(' · ');
        return <SettingsRow key={login.id} title={site(login.origin)} subtitle={notes}>
        <span className="setw-mono password-value">{shown[login.id] ?? '••••••••'}</span>
        <Button variant="ghost" size="icon" type="button" aria-label={`${shown[login.id] ? 'Hide' : 'Show'} the password for ${site(login.origin)}`}
          onClick={() => shown[login.id]
            ? setShown(({ [login.id]: _, ...rest }) => rest)
            // A cancel in macOS's box comes back as null: nothing to show and nothing to say.
            : act(window.bridge.revealPassword(login.id).then(result => {
              if (result === null) return;
              setShown(current => ({ ...current, [login.id]: result.password }));
              setAllowedUntil(result.allowedUntil);
            }))}>
          {shown[login.id] ? <EyeOff size={16} /> : <Eye size={16} />}
        </Button>
        <Button variant="ghost" size="icon" type="button" aria-label={`Copy the password for ${site(login.origin)}`} onClick={() => act(window.bridge.copyPassword(login.id).then(result => {
          if (result === null) return;
          setAllowedUntil(result.allowedUntil);
          setCopied(site(login.origin));
        }))}><Copy size={16} /></Button>
        <Button variant="ghost" size="icon" type="button" aria-label={`Edit the sign-in for ${site(login.origin)}`} onClick={() => setEditing(login)}><Pencil size={16} /></Button>
        <Button variant="ghost" size="icon" type="button" aria-label={`Delete the sign-in for ${site(login.origin)}`} onClick={() => setRemoving(login)}><Trash2 size={16} /></Button>
        {MARKS.some(({ mark }) => has(marks, mark)) && <Button variant="outline" type="button" className="setw-btn" aria-label={`Change the password on ${site(login.origin)}`}
          onClick={() => act(window.bridge.openInAppBrowser(changePasswordAddress(login.origin)))}>Change</Button>}
      </SettingsRow>;
      })}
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
    {(saved?.trusted.length ?? 0) > 0 && <>
      <div className="setw-section"><span className="setw-section-title">Allowed a password from another site</span>
        <span className="setw-section-note">No warning when you send these sites a password saved for another one.</span></div>
      <SettingsCard>
        {saved?.trusted.map(origin => <SettingsRow key={origin} title={site(origin)}>
          <Button variant="outline" type="button" className="setw-btn" onClick={() => act(window.bridge.removeTrustedSite(origin), load)}>Remove</Button>
        </SettingsRow>)}
      </SettingsCard>
    </>}
    {copied !== null && <Toast key={copied} text={`Password for ${copied} copied; the clipboard forgets it in 1 minute`} onDismiss={() => setCopied(null)} />}
    {editing && <EditDialog login={editing} onCancel={() => setEditing(null)} onDone={() => { setEditing(null); reload(); }} />}
    {removing && <Dialog title={`Delete the sign-in for ${site(removing.origin)}?`} confirmLabel="Delete" danger onCancel={() => setRemoving(null)}
      onConfirm={() => act(window.bridge.removePassword(removing.id), () => { setRemoving(null); reload(); })}>
      <p>{removing.username || 'This sign-in'} is deleted from Shifting. Your account on the site stays.</p>
    </Dialog>}
  </div>;
}
