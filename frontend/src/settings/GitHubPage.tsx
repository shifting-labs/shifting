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
import { Copy, KeyRound, LogOut } from 'lucide-react';
import { useEffect, useState } from 'react';
import { isClientWindow } from '../clientWindow';
import { ConfirmDialog } from '../ConfirmDialog';
import { say } from '../said';
import type { AppPreferencesDto, GitHubAccountDto } from '../types';
import { useAsyncAction } from '../useAsyncAction';
import { HostMark } from '../RepoAvatar';
import UserAvatar from '../UserAvatar';
import { AccountRow, MoreMenu, SaveButton, SaveState, SelectPill, SettingsCard, SettingsRow } from './primitives';
import { settingsRoute } from './routes';
import type { Loaded } from './saves';
import { Unread } from './Unread';

export default function GitHubPage({ account: { value: account, keep, error, read }, preferences, onPreferences }: {
  account: Loaded<GitHubAccountDto>;
  preferences: AppPreferencesDto;
  onPreferences: (part: Partial<AppPreferencesDto>) => Promise<unknown>;
}) {
  const [login, setLogin] = useState<string | null>(null);
  /** null until the form for another token was opened. Closed again, the keyboard goes back to the button that opened it. */
  const [editing, setEditing] = useState<boolean | null>(null);
  const [asking, setAsking] = useState(false);
  const disconnect = useAsyncAction();
  const configured = account?.configured === true, token = account?.maskedToken;
  // Another token may be another person's.
  useEffect(() => {
    let current = true;
    setLogin(null);
    if (configured) void window.bridge.getUserProfile().then(profile => { if (current) setLogin(profile.login); }, () => {});
    return () => { current = false; };
  }, [configured, token]);
  /** Changes the token, and answers with the account it then is. */
  const change = (write: () => Promise<unknown>) => keep(async () => { await write(); return window.bridge.getGitHubAccount(); });

  return (
    <div className="setw-page">
      <h1>GitHub</h1>

      <div className="setw-section"><span className="setw-section-title">Account</span></div>
      {account === null ? <SettingsCard><Unread what="your GitHub account" error={error} read={read} line /></SettingsCard> : <SettingsCard>
        <AccountRow picture={login === null ? <span className="setw-tile"><HostMark gitlab={false} size={16} /></span> : <UserAvatar login={login} size={32} />}
          name={configured ? login ?? 'GitHub account' : 'No GitHub account yet'}
          whose={!configured ? 'Connect one to see its pull requests, issues and checks here.' : account.source === 'GITHUB_CLI' ? 'Signed in with the GitHub CLI'
            : <>Personal access token{token && <> · <span className="setw-mono">{token}</span></>}</>}>
          {configured && !editing && <MoreMenu label="More for your GitHub account" autoFocus={editing === false} items={[
            ...token && !isClientWindow() ? [{ label: 'Copy token', icon: <Copy aria-hidden="true" />, unsaved: 'Not copied.', run: () => window.bridge.copyGitHubToken().then(() => say('Token copied')) }] : [],
            { label: 'Use another token…', icon: <KeyRound aria-hidden="true" />, run: () => setEditing(true) },
            { label: 'Disconnect…', icon: <LogOut aria-hidden="true" />, destructive: true, run: () => { disconnect.setError(null); setAsking(true); } },
          ]} />}
        </AccountRow>
        {(!configured || editing) && <TokenForm onSave={next => change(() => window.bridge.savePat(next)).then(() => setEditing(false))} onCancel={configured ? () => setEditing(false) : undefined} />}
      </SettingsCard>}

      <div className="setw-section"><span className="setw-section-title">Refresh</span></div>
      <SettingsCard>
        <SettingsRow title="PR details kept ready" subtitle="Per repository; other PRs load when opened">
          <SelectPill quiet ariaLabel="PR details kept ready" value={String(preferences.prWarmCount)} label={`${preferences.prWarmCount} PRs`}
            options={[10, 30].map(count => ({ value: String(count), label: `${count} PRs` }))}
            onSelect={count => onPreferences({ prWarmCount: count === '10' ? 10 : 30 })} />
        </SettingsRow>
      </SettingsCard>
      <div className="setw-footnote">Updates pause during your <a href={settingsRoute('general')}>quiet hours</a>.</div>

      {asking && <ConfirmDialog title="Disconnect GitHub?" confirmLabel="Disconnect" destructive pending={disconnect.busy} error={disconnect.error} onCancel={() => setAsking(false)}
        onConfirm={() => void disconnect.run(async () => { await change(() => window.bridge.deleteGitHubToken()); setAsking(false); })}>
        Pull requests stop updating until you connect again.
      </ConfirmDialog>}
    </div>
  );
}

/** GitHub shows a token only once, so it stays here until GitHub has taken it, and goes as soon as this form does. */
function TokenForm({ onSave, onCancel }: { onSave: (token: string) => Promise<unknown>; onCancel?: () => void }) {
  const [token, setToken] = useState('');
  return <SaveState>{({ failure }) => <form className="setw-row setw-token-row" onSubmit={event => event.preventDefault()}>
    <input type="password" value={token} aria-label="GitHub personal access token" placeholder="github_pat_…" className="setw-input setw-mono" autoFocus={onCancel !== undefined}
      onChange={event => setToken(event.target.value)} />
    <SaveButton type="submit" className="setw-btn-primary" disabled={token.trim() === ''} onClick={() => onSave(token.trim())}>Save</SaveButton>
    {onCancel && <SaveButton variant="outline" className="setw-btn" onClick={onCancel}>Cancel</SaveButton>}
    {failure}
  </form>}</SaveState>;
}
