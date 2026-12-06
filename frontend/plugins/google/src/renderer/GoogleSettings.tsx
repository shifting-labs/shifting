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
import { Ban, Check, ChevronRight, LoaderCircle, Plug, Plus, RefreshCw, TriangleAlert, X, XCircle } from 'lucide-react';
import { useState } from 'react';
import { CONNECTOR_STEPS, type GoogleAccount, type GoogleSignIn } from '../contracts';
import { useGoogleHost } from './host';
import PersonMark from './PersonMark';
import { useGoogle } from './useGoogle';

const FOLDED_LINES = 4;
const ADMIN = /admin_policy|administrator/i;

/** Settings → Integrations → Google Workspace: the connector and the accounts signed in through it. */
export default function GoogleSettings() {
  const { bridge, ConfirmDialog, mcpSettingsUrl } = useGoogleHost();
  const { status, error, loadError, busy, act, reload } = useGoogle(bridge);
  const [removing, setRemoving] = useState<GoogleAccount | null>(null);
  const [allLines, setAllLines] = useState(false);
  if (status === null) {
    return <div className="setw-page gw-settings">
      <h1>Google Workspace</h1>
      {loadError
        ? <div className="setw-error" role="alert">{loadError} <button type="button" className="setw-link" onClick={() => { void reload(); }}>Check again</button></div>
        : <p className="setw-footnote" role="status">Loading…</p>}
    </div>;
  }
  const { connector, accounts, signIn } = status;
  const ready = connector.state === 'READY';
  const signingIn = signIn !== null && (signIn.state === 'CHECKING' || signIn.state === 'WAITING');
  const failureLines = connector.failure?.split('\n') ?? [];
  const cancel = <Button variant="outline" size="sm" type="button" onClick={() => { void act(bridge.cancelGoogleSignIn); }}>Cancel</Button>;
  return <div className="setw-page gw-settings">
    <h1>Google Workspace</h1>
    {error && <div className="setw-error" role="alert">{error}</div>}

    <h2 className="setw-section">Connector</h2>
    <section className="setw-card">
      <div className="setw-row">
        <span className={`gw-tile${connector.state === 'FAILED' ? ' is-bad' : ''}`}>
          {connector.state === 'INSTALLING' ? <LoaderCircle className="gw-spin" aria-hidden="true" />
            : connector.state === 'FAILED' ? <XCircle aria-hidden="true" /> : <Plug aria-hidden="true" />}
        </span>
        <div className="setw-row-main">
          <div className="setw-row-title">Google Workspace connector</div>
          {connector.state === 'MISSING' && <div className="setw-row-sub">Needed for Gmail and Calendar here, and for agents</div>}
          {connector.state === 'FAILED' && <div className="setw-row-sub">Install failed</div>}
          {connector.state === 'INSTALLING' && <div className="gw-progress">
            <span className="gw-bar" role="progressbar" aria-label="Installing" aria-valuemin={0} aria-valuemax={CONNECTOR_STEPS.length} aria-valuenow={connector.step}>
              <span style={{ width: `${Math.round(connector.step / CONNECTOR_STEPS.length * 100)}%` }} />
            </span>
            <span className="gw-cap">{CONNECTOR_STEPS[connector.step - 1] ?? CONNECTOR_STEPS[0]} · {Math.max(connector.step, 1)} of {CONNECTOR_STEPS.length}</span>
          </div>}
        </div>
        {ready && <>
          <span className="gw-installed" title="Installed in ~/.gemini/extensions/google-workspace"><Check aria-hidden="true" />Installed</span>
          <Button variant="ghost" size="sm" type="button" className="gw-quiet" disabled={busy}
            title="Reinstall the connector's packages in place. Accounts stay signed in." onClick={() => { void act(bridge.installGoogleConnector); }}>Repair</Button>
        </>}
        {connector.state === 'MISSING' && <Button size="sm" type="button" disabled={busy} onClick={() => { void act(bridge.installGoogleConnector); }}>Install</Button>}
        {connector.state === 'FAILED' && <Button variant="outline" size="sm" type="button" disabled={busy} onClick={() => { void act(bridge.installGoogleConnector); }}>
          <RefreshCw aria-hidden="true" />Retry
        </Button>}
      </div>
      {connector.state === 'FAILED' && connector.failure && <div className="gw-failure">
        <pre className={allLines ? '' : 'is-folded'}>{connector.failure}</pre>
        {failureLines.length > FOLDED_LINES && <button type="button" className="gw-fold" aria-expanded={allLines} onClick={() => setAllLines(value => !value)}>
          <ChevronRight aria-hidden="true" /><span>{allLines ? 'Show less' : `Show all ${failureLines.length} lines`}</span>
        </button>}
      </div>}
    </section>

    <h2 className="setw-section">Accounts</h2>
    <section className="setw-card">
      {!ready && <div className="setw-row gw-row-tall">
        <span className="gw-muted gw-grow">Install the connector to add an account.</span>
        <Button variant="outline" size="sm" type="button" disabled><Plus aria-hidden="true" />Add account</Button>
      </div>}
      {ready && accounts.length === 0 && !signIn && <div className="setw-row gw-row-tall">
        <span className="gw-muted gw-grow">No account. Add one to see Gmail and Calendar here.</span>
        <Button size="sm" type="button" disabled={busy} onClick={() => { void act(bridge.addGoogleAccount); }}><Plus aria-hidden="true" />Add account</Button>
      </div>}
      {accounts.map(account => {
        const waiting = signingIn && signIn?.profile === account.profile;
        return <div className="setw-row gw-account" key={account.profile}>
          <PersonMark />
          <div className="setw-row-main">
            <div className="gw-cut">{account.name || account.email}</div>
            <div className="setw-row-sub gw-cut">{account.email}</div>
            {account.state === 'BLOCKED' && account.problem && <Refusal words={account.problem} />}
          </div>
          {waiting ? <><span className="gw-cap"><LoaderCircle className="gw-spin" aria-hidden="true" />Waiting for Google in your browser</span>{cancel}</> : <>
            {account.state === 'EXPIRED' && <span className="gw-tag is-warn" title="Google ended this sign-in. Reconnect to read mail and calendars again.">
              <TriangleAlert aria-hidden="true" />Expired</span>}
            {account.state === 'BLOCKED' && <span className="gw-tag is-warn" title="Google refused this account's data by policy."><Ban aria-hidden="true" />Blocked</span>}
            <Button variant={account.state === 'EXPIRED' ? 'outline' : 'ghost'} size="sm" type="button" className={account.state === 'EXPIRED' ? '' : 'gw-quiet'}
              disabled={busy || !ready} onClick={() => { void act(() => bridge.reconnectGoogleAccount(account.profile)); }}>Reconnect</Button>
            <Button variant="ghost" size="sm" type="button" className="gw-quiet" disabled={busy} onClick={() => setRemoving(account)}>Remove</Button>
          </>}
        </div>;
      })}
      {signingIn && signIn?.profile === null && <div className="setw-row">
        <span className="gw-tile"><LoaderCircle className="gw-spin" aria-hidden="true" /></span>
        <div className="setw-row-main">
          <div>{signIn.state === 'WAITING' ? 'Waiting for Google in your browser' : 'Opening Google sign-in'}</div>
          <div className="setw-row-sub">Pick the account there; this row turns into it.</div>
        </div>
        {cancel}
      </div>}
      {signIn && !signingIn && <SignInResult signIn={signIn} accounts={accounts} onDismiss={() => { void act(bridge.dismissGoogleSignIn); }} />}
      {ready && (accounts.length > 0 || signIn !== null) && <div className="setw-row gw-add-row">
        <Button variant="ghost" size="sm" type="button" disabled={busy} onClick={() => { void act(bridge.addGoogleAccount); }}><Plus aria-hidden="true" />Add account</Button>
      </div>}
    </section>

    {ready && accounts.length > 0 && <p className="setw-footnote gw-agents">
      Agents can use Gmail, Calendar, Docs, Drive, Sheets, Slides and Chat through these accounts when you pick Google Workspace for a task.{' '}
      <a className="gw-link" href={mcpSettingsUrl}>MCP servers</a>
    </p>}

    {removing && <ConfirmDialog title={`Remove ${removing.email}?`} confirmLabel="Yes, remove account" destructive busy={busy}
      onCancel={() => setRemoving(null)} onConfirm={() => { const profile = removing.profile; setRemoving(null); void act(() => bridge.removeGoogleAccount(profile)); }}>
      This clears its sign-in on this Mac. Its mail and calendars stay in Google.
    </ConfirmDialog>}
  </div>;
}

function Refusal({ words }: { words: string }) {
  return <>
    <blockquote className="gw-quote"><span className="gw-muted">Google:</span> {words}</blockquote>
    {ADMIN.test(words) && <div className="setw-row-sub">Only your Google Workspace admin can allow it.</div>}
  </>;
}

function SignInResult({ signIn, accounts, onDismiss }: { signIn: GoogleSignIn; accounts: GoogleAccount[]; onDismiss: () => void }) {
  const email = accounts.find(account => account.profile === signIn.profile)?.email;
  const refused = signIn.state === 'REFUSED';
  return <div className="setw-row gw-result" role="status">
    <span className={`gw-tile ${refused ? 'is-warn' : 'is-bad'}`}>{refused ? <Ban aria-hidden="true" /> : <XCircle aria-hidden="true" />}</span>
    <div className="setw-row-main gw-stack">
      <div>{refused ? `Google refused the sign-in${email ? ` for ${email}` : ''}` : "The sign-in didn't finish"}</div>
      {signIn.message && (refused ? <Refusal words={signIn.message} /> : <div className="setw-row-sub gw-wrap">{signIn.message}</div>)}
    </div>
    <Button variant="ghost" size="icon-sm" type="button" className="gw-quiet" aria-label="Dismiss" title="Dismiss" onClick={onDismiss}><X aria-hidden="true" /></Button>
  </div>;
}
