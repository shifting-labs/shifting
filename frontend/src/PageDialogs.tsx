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
import { Fingerprint, Lock, TriangleAlert } from 'lucide-react';
import { useState } from 'react';
import type { InAppBrowserTab } from './types';

type Run = (action: Promise<void>) => void;

/** Several Touch ID passkeys for this site in this space: pick one, or sign in another way. */
export function PasskeyPicker({ tab, run }: { tab: InAppBrowserTab; run: Run }) {
  const pick = tab.passkeyPick;
  if (!pick) return null;
  return <div className="page-scrim">
    <div className="page-dialog" role="dialog" aria-modal="false" aria-label={`Sign in to ${pick.site}`}>
      <h2>Sign in to {pick.site}</h2>
      <p>Pick a passkey. Touch ID confirms it.</p>
      {pick.accounts.map(account => <button key={account.id} type="button" className="page-dialog__account" onClick={() => run(window.bridge.answerPasskey(tab.id, account.id))}>
        <span className="fill-list__avatar" aria-hidden="true">{[...account.name][0]?.toUpperCase() ?? '?'}</span>
        <span className="fill-list__text"><span>{account.name}</span><span className="fill-list__sub">{account.detail && account.detail !== account.name ? account.detail : 'Passkey in Shifting'}</span></span>
        <Fingerprint size={16} aria-hidden="true" />
      </button>)}
      <div className="page-dialog__foot">
        <span className="page-dialog__note">{pick.space ? `Passkeys saved in the ${pick.space} space` : 'Passkeys saved in Shifting'}</span>
        <button type="button" className="sh-button" onClick={() => run(window.bridge.answerPasskey(tab.id, null))}>Use another way</button>
      </div>
    </div>
  </div>;
}

/** A site asking for a name and password in a box, as internal tools do. */
export function SiteSignIn({ tab, run }: { tab: InAppBrowserTab; run: Run }) {
  const prompt = tab.loginPrompt;
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [save, setSave] = useState(true);
  if (!prompt) return null;
  const answer = (value: Parameters<typeof window.bridge.answerLogin>[1]) => run(window.bridge.answerLogin(tab.id, value));
  return <div className="page-scrim">
    <form className="page-dialog" role="dialog" aria-modal="false" aria-label={`Sign in to ${prompt.host}`}
      onSubmit={event => { event.preventDefault(); answer({ username, password, save }); }}>
      <h2>Sign in to {prompt.host}</h2>
      <p>{prompt.proxy ? 'The proxy asks for a name and password.' : 'This site asks for a name and password.'}{prompt.realm ? ` It says: “${prompt.realm}”.` : ''}</p>
      {prompt.saved.map(login => <button key={login.id} type="button" className="page-dialog__account" onClick={() => answer({ loginId: login.id })}>
        <span className="fill-list__avatar" aria-hidden="true">{[...login.name || '?'][0].toUpperCase()}</span>
        <span className="fill-list__text"><span>{login.name || 'No name'}</span><span className="fill-list__sub">Saved sign-in · Touch ID</span></span>
      </button>)}
      <label className="page-dialog__field">Name<input className="sh-input" value={username} autoFocus onChange={event => setUsername(event.target.value)} /></label>
      <label className="page-dialog__field">Password<input className="sh-input" type="password" value={password} onChange={event => setPassword(event.target.value)} /></label>
      {prompt.secure && !tab.private && <label className="clear-data__check"><input type="checkbox" checked={save} onChange={event => setSave(event.target.checked)} /><span>Save to Passwords</span></label>}
      <div className="page-dialog__foot">
        <span className={`page-dialog__note${prompt.secure || prompt.proxy ? '' : ' is-bad'}`}>
          {prompt.secure ? <><Lock size={12} aria-hidden="true" />Connection is secure</>
            : !prompt.proxy && <><TriangleAlert size={12} aria-hidden="true" />Not secure: sent without encryption</>}
        </span>
        <button type="button" className="sh-button" onClick={() => answer(null)}>Cancel</button>
        <button type="submit" className="sh-button sh-button--primary">Sign in</button>
      </div>
    </form>
  </div>;
}

const REASONS: Record<string, string> = {
  'net::ERR_CERT_DATE_INVALID': 'its certificate has expired or is not valid yet',
  'net::ERR_CERT_COMMON_NAME_INVALID': 'its certificate is for another site',
  'net::ERR_CERT_AUTHORITY_INVALID': 'its certificate comes from an issuer this Mac does not trust',
};

/** A page stopped at a certificate this Mac doesn't trust; continuing hides under Details. */
export function CertificateWarning({ tab, run, onBack }: { tab: InAppBrowserTab; run: Run; onBack: () => void }) {
  const warning = tab.certError;
  const [details, setDetails] = useState(false);
  if (!warning) return null;
  const until = new Date(warning.validUntil);
  return <div className="cert-warning" role="alert">
    <span className="cert-warning__tile"><TriangleAlert size={20} aria-hidden="true" /></span>
    <h1>This site's certificate isn't trusted</h1>
    <p>{warning.host} sent a certificate Shifting can't trust: {REASONS[warning.error] ?? 'something about it is wrong'}. Someone could be pretending to be this site, so Shifting stopped before sending it anything.</p>
    <div className="cert-warning__actions">
      <button type="button" className="sh-button sh-button--primary" onClick={() => tab.canGoBack ? run(window.bridge.inAppGoBack(tab.id)) : onBack()}>Go back</button>
      <button type="button" className="sh-button sh-button--ghost" aria-expanded={details} onClick={() => setDetails(open => !open)}>{details ? 'Hide details' : 'Details'}</button>
    </div>
    {details && <div className="cert-warning__details">
      <dl><dt>Site</dt><dd>{warning.host}</dd><dt>Issued by</dt><dd>{warning.issuer || 'Unknown'}</dd>
        <dt>Valid until</dt><dd>{until.toLocaleDateString(undefined, { year: 'numeric', month: 'short', day: 'numeric' })}{until.getTime() < Date.now() ? ' (expired)' : ''}</dd></dl>
      <p>Continue only if you know this site and why its certificate is wrong. Shifting trusts it until you quit.</p>
      <button type="button" className="sh-button" onClick={() => run(window.bridge.continueWithCertificate(tab.id))}>Continue to {warning.host}</button>
    </div>}
  </div>;
}
