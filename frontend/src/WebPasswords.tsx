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
import { ChevronRight, Fingerprint, KeyRound, ShieldAlert } from 'lucide-react';
import { useEffect, useState } from 'react';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import { host } from './webAddress';
import type { InAppBrowserTab, SavedLogin } from './types';

/** After a sign-in, a bar under the toolbar offers to save it: the name can be edited, the password stays hidden. */
export function PasswordBar({ tab, run }: { tab: InAppBrowserTab; run: (action: Promise<void>) => void }) {
  const offer = tab.passwordOffer;
  const [name, setName] = useState(offer?.username ?? '');
  useEffect(() => setName(offer?.username ?? ''), [offer?.origin, offer?.username]);
  if (!offer) return null;
  const answer = (choice: 'save' | 'never' | 'dismiss') => run(window.bridge.answerPasswordOffer(tab.id, choice, name));
  const verb = offer.update ? 'Update' : 'Save';
  return <div className="inapp-browser__bar" role="alertdialog" aria-label={`${verb} your password for ${host(offer.origin)}?`}>
    <KeyRound size={16} aria-hidden="true" />
    <span className="inapp-browser__bar-text"><span>{verb} your password for {host(offer.origin)}?</span>
      <span className="inapp-browser__bar-sub">Next time it fills after Touch ID or your Mac password.</span></span>
    <input className="sh-input inapp-browser__bar-name" aria-label="Name" value={name} onChange={event => setName(event.target.value)} />
    <span className="inapp-browser__bar-secret" role="img" aria-label="Password, hidden">••••••••</span>
    <button type="button" className="sh-button" onClick={() => answer('dismiss')}>Not now</button>
    {!offer.update && <button type="button" className="sh-button" onClick={() => answer('never')}>Never for this site</button>}
    <button type="button" className="sh-button sh-button--primary" onClick={() => answer('save')}>{verb}</button>
  </div>;
}

/** After the page was sent a password saved for another site, a bar says so until it is answered. */
export function PasswordWarningBar({ tab, run }: { tab: InAppBrowserTab; run: (action: Promise<void>) => void }) {
  const warning = tab.passwordWarning;
  if (!warning) return null;
  const answer = (choice: 'trust' | 'change' | 'dismiss') => run(window.bridge.answerPasswordWarning(tab.id, choice));
  const saved = host(warning.savedFor, true);
  const here = host(warning.origin, true);
  return <div className="inapp-browser__bar is-warning" role="alertdialog" aria-label={`You used your ${saved} password on ${here}`}>
    <ShieldAlert size={16} aria-hidden="true" />
    <span className="inapp-browser__bar-text"><span>You used your {saved} password on {here}</span>
      <span className="inapp-browser__bar-sub">If {here} only looked like {saved}, change that password now.</span></span>
    <button type="button" className="sh-button" onClick={() => answer('dismiss')}>Not now</button>
    <button type="button" className="sh-button" onClick={() => answer('trust')}>This site is fine</button>
    <button type="button" className="sh-button sh-button--primary" onClick={() => answer('change')}>Change password on {saved}</button>
  </div>;
}

/** The key in the address: the site's saved names; picking one fills it once macOS allows it. */
export function FillList({ tab, run, onClose, onManage }: {
  tab: InAppBrowserTab;
  run: (action: Promise<void>) => void;
  onClose: () => void;
  onManage: () => void;
}) {
  const ref = usePopoverDismiss<HTMLDivElement>(onClose, true);
  const [logins, setLogins] = useState<SavedLogin[] | null>(null);
  useEffect(() => {
    let current = true;
    void window.bridge.getPageLogins(tab.id).then(list => { if (current) setLogins(list); }, () => setLogins([]));
    return () => { current = false; };
  }, [tab.id]);
  return <div ref={ref} className="fill-list" role="dialog" aria-label={`Sign in to ${host(tab.url)}`}>
    <div className="fill-list__head"><KeyRound size={14} aria-hidden="true" />Sign in to {host(tab.url)}</div>
    {logins?.map(login => <button key={login.id} type="button" className="fill-list__login" onClick={() => { onClose(); run(window.bridge.fillPassword(tab.id, login.id)); }}>
      <span className="fill-list__avatar" aria-hidden="true">{[...login.username || '?'][0].toUpperCase()}</span>
      <span className="fill-list__text"><span>{login.username || 'No name'}</span>
        <span className="fill-list__sub">Saved {new Date(login.savedAt).toLocaleDateString(undefined, { month: 'short', day: 'numeric' })}</span></span>
    </button>)}
    {logins?.length === 0 && <p className="fill-list__empty">No saved sign-in for this site.</p>}
    <div className="fill-list__foot"><Fingerprint size={14} aria-hidden="true" />Touch ID before filling</div>
    <button type="button" className="fill-list__manage" onClick={() => { onClose(); onManage(); }}>Manage passwords<ChevronRight size={14} aria-hidden="true" /></button>
  </div>;
}
