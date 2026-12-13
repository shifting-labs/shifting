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
import { Bell, Camera, Laptop, Lock, MapPin, Minus, Plus, Settings, TriangleAlert } from 'lucide-react';
import { useEffect, useState } from 'react';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import { SpaceTile } from './BrowserTiles';
import WebChoices from './WebChoices';
import type { BrowserSpace, InAppBrowserTab, PermissionChoice, SitePermission } from './types';
import { host, onThisMac } from './webAddress';
import { zoomLabel } from './zoomSteps';

const WANTS: Record<SitePermission, string> = { notifications: 'wants to show notifications', geolocation: 'wants to know your location' };

/** A site's question, as a bar under the toolbar that pushes the page down. */
export function PermissionBar({ tab, run }: { tab: InAppBrowserTab; run: (action: Promise<void>) => void }) {
  if (!tab.ask) return null;
  const answer = (choice: 'allow' | 'once' | 'block' | 'dismiss') => run(window.bridge.answerSitePermission(tab.id, choice));
  return <div className="inapp-browser__bar" role="alertdialog" aria-label={`${host(tab.ask.origin)} ${WANTS[tab.ask.permission]}`}>
    {tab.ask.permission === 'notifications' ? <Bell size={16} aria-hidden="true" /> : <MapPin size={16} aria-hidden="true" />}
    <span className="inapp-browser__bar-text"><span>{host(tab.ask.origin)} {WANTS[tab.ask.permission]}</span>
      <span className="inapp-browser__bar-sub">You can change this later from the site button.</span></span>
    <button type="button" className="sh-button" onClick={() => answer('block')}>Block</button>
    <button type="button" className="sh-button" onClick={() => answer('once')}>Allow this time</button>
    <button type="button" className="sh-button sh-button--primary" onClick={() => answer('allow')}>Allow</button>
  </div>;
}

/** The button at the start of the address: whether the connection is private, and the site's panel. */
export function SiteButton({ tab, open, onToggle }: { tab: InAppBrowserTab; open: boolean; onToggle: () => void }) {
  if (!tab.url) return null;
  if (!tab.url.startsWith('https:') && onThisMac(tab.url)) {
    return <button type="button" className={`web-address__site${open ? ' is-open' : ''}`} aria-expanded={open} aria-label="Site information"
      title="This page is on this Mac" onClick={onToggle}><Laptop size={14} /></button>;
  }
  const secure = tab.url.startsWith('https:') && !tab.certException && !tab.certError;
  return <button type="button" className={`web-address__site${secure ? '' : ' is-bad'}${open ? ' is-open' : ''}`} aria-expanded={open}
    aria-label={secure ? 'Site information' : 'Not secure: site information'} title={secure ? 'Site information' : 'This connection is not private'} onClick={onToggle}>
    {secure ? <Lock size={14} /> : <><TriangleAlert size={14} /><span>Not secure</span></>}
  </button>;
}

/** The site button's panel: the site's space, permissions and zoom. */
export function SitePanel({ tab, spaces, run, onClose, onSettings }: {
  tab: InAppBrowserTab;
  spaces: BrowserSpace[];
  run: (action: Promise<void>) => void;
  onClose: () => void;
  onSettings: () => void;
}) {
  const ref = usePopoverDismiss<HTMLDivElement>(onClose, true);
  const origin = (() => { try { return new URL(tab.url).origin; } catch { return null; } })();
  const [answers, setAnswers] = useState<Record<SitePermission, PermissionChoice> | null>(null);
  useEffect(() => {
    if (origin === null) return;
    let current = true;
    void window.bridge.getSitePermissions(origin).then(next => { if (current) setAnswers(next); }, () => {});
    return () => { current = false; };
  }, [origin]);
  const space = spaces.find(other => other.id === tab.spaceId);
  const others = spaces.filter(other => other.id !== tab.spaceId);
  const choose = (permission: SitePermission, choice: PermissionChoice) => {
    if (origin === null || answers === null) return;
    setAnswers({ ...answers, [permission]: choice });
    run(window.bridge.setSitePermission(origin, permission, choice));
  };
  const options: { value: PermissionChoice; label: string }[] = [{ value: 'ask', label: 'Ask' }, { value: 'allow', label: 'Allow' }, { value: 'block', label: 'Block' }];
  return <div ref={ref} className="site-panel" role="dialog" aria-label="Site information">
    <div className="site-panel__head">
      <span className="site-panel__host">{host(tab.url)}</span>
      <span className="site-panel__sub">{tab.url.startsWith('https:') ? 'Connection is secure' : onThisMac(tab.url) ? 'On this Mac: it never goes over the network'
        : 'Not secure: others on the network can see this page'}</span>
    </div>
    {spaces.length > 1 && space && <div className="site-panel__row">
      <SpaceTile space={space} spaces={spaces} /><span className="site-panel__label">{space.name} space</span>
      {others.map(other => <button key={other.id} type="button" className="site-panel__link" onClick={() => { onClose(); run(window.bridge.openInAppBrowser(tab.url, other.id)); }}>
        Open in {other.name}</button>)}
    </div>}
    <div className="site-panel__section">Permissions</div>
    {answers !== null && <>
      <div className="site-panel__row"><Bell size={14} aria-hidden="true" /><span className="site-panel__label">Notifications</span>
        <WebChoices label="Notifications" value={answers.notifications} options={options} onChange={choice => choose('notifications', choice)} /></div>
      <div className="site-panel__row"><MapPin size={14} aria-hidden="true" /><span className="site-panel__label">Location</span>
        <WebChoices label="Location" value={answers.geolocation} options={options} onChange={choice => choose('geolocation', choice)} /></div>
    </>}
    <div className="site-panel__row"><Camera size={14} aria-hidden="true" /><span className="site-panel__label">Camera and microphone</span>
      <span className="site-panel__sub">Always blocked</span></div>
    <div className="site-panel__row"><span className="site-panel__label">Zoom</span>
      <button type="button" className="page-menu__step" aria-label="Zoom out" onClick={() => run(window.bridge.zoomInAppPage(tab.id, 'out'))}><Minus size={14} /></button>
      <span className="page-menu__level">{zoomLabel(tab.zoom)}</span>
      <button type="button" className="page-menu__step" aria-label="Zoom in" onClick={() => run(window.bridge.zoomInAppPage(tab.id, 'in'))}><Plus size={14} /></button>
    </div>
    <button type="button" className="site-panel__clear" onClick={() => { onClose(); run(window.bridge.clearSiteData(tab.id)); }}>
      <span>Clear this site's data</span>
      <span className="site-panel__sub">Signs you out of {host(tab.url)}{space && spaces.length > 1 ? ` in the ${space.name} space` : ''}.</span>
    </button>
    <button type="button" className="site-panel__settings" onClick={() => { onClose(); onSettings(); }}><Settings size={14} aria-hidden="true" />Site permissions in Settings</button>
  </div>;
}
