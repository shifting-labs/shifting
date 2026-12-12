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
import { useContext, useState, type ReactNode } from 'react';
import { Calendar, History, House, LayoutGrid, ListChecks, Mail, NotebookPen, Users } from 'lucide-react';
import { JiraIcon } from '@shifting/jira/renderer';
import type { AppPage } from './AppSidebar';
import { NavRow } from './NavRow';
import { AccountButton } from './AccountMenu';
import UpdateButton from './updates/UpdateButton';
import { SlackMark } from './slack/SlackMark';
import { useSlackAdded } from './slack/slackWorkspaces';
import { ClientHostContext, isClientWindow, isMacHostWindow } from './clientWindow';
import { CloudMark } from './CloudMark';
import { usePoll } from './resources/live';

const icon = (Icon: typeof House) => <Icon size={16} aria-hidden="true" />;

type PlaceProps = {
  /** The place whose page shows; null while a web page covers the app. */
  current: AppPage | null;
  onNavigate: (page: AppPage) => void;
};

type PlaceFlags = {
  /** Home shows the desktop GitHub sign-in's work, so a GitLab-only setup has no Home. */
  githubConnected: boolean;
  jiraConnected: boolean;
  /** A Google account is signed in, so Gmail is listed; Google calendars show in the Calendar. */
  googleConnected: boolean;
  /** Slack shows only for someone who added it in Settings. */
  slackAdded: boolean;
};

type Place = { page: AppPage; label: string; glyph: ReactNode };

/** The places in the column, top to bottom; ⌘1–⌘9 open the first nine. */
export function railPlaces(flags: PlaceFlags): Place[] {
  const places: (Place | false)[] = [
    flags.githubConnected && { page: 'home', label: 'Home', glyph: icon(House) },
    { page: 'workspaces', label: 'Workspaces', glyph: icon(LayoutGrid) },
    { page: 'recent', label: 'Recent', glyph: icon(History) },
    { page: 'pulls', label: 'Pull requests', glyph: icon(ListChecks) },
    { page: 'work-items', label: 'Work items', glyph: icon(NotebookPen) },
    { page: 'teams', label: 'Circles', glyph: icon(Users) },
    { page: 'calendar', label: 'Calendar', glyph: icon(Calendar) },
    flags.slackAdded && { page: 'slack', label: 'Slack', glyph: <SlackMark size={16} /> },
    flags.jiraConnected && { page: 'jira', label: 'Jira', glyph: <JiraIcon size={16} /> },
    flags.googleConnected && { page: 'gmail', label: 'Gmail', glyph: icon(Mail) },
  ];
  return places.filter(place => place !== false);
}

type CloudHost = { deviceID: string; name: string; online: boolean };

/** The task host of this Mac's account, while this Mac is on its server: checked while the window shows, as this Mac's helper knows it. */
function useCloudHost(): CloudHost | null {
  const [host, setHost] = useState<CloudHost | null>(null);
  // A window whose bridge has no Remote server (a test's, say) shows no host.
  usePoll(() => Promise.resolve().then(() => window.bridge.getRemoteServer()), isClientWindow() ? null : 15_000, status => {
    const found = status?.state === 'connected' ? status.account?.devices.find(device => device.kind === 'host') : undefined;
    setHost(current => found === undefined ? null
      : current?.deviceID === found.deviceID && current.name === found.name && current.online === found.online ? current
      : { deviceID: found.deviceID, name: found.name, online: found.online });
  });
  return host;
}

/** At the top of a Cloud host's window: whose window this is, and the server it's on; a client's says when the host is away. */
function HostCard() {
  const joined = useContext(ClientHostContext);
  const host = joined ?? window.bridge.clientHost;
  if (host === null) return null;
  const server = joined?.online === false ? `${host.server} · offline` : host.server;
  return <div className="cloud-host-card" title={host.server === '' ? host.name : `${host.name} on ${server}`}>
    <CloudMark size={32} />
    <span className="cloud-host-card__text"><span className="cloud-host-card__name">{host.name}</span><span className="cloud-host-card__server">{server}</span></span>
  </div>;
}

/** Where you can go in the app, at the top of the column beside the sidebar. */
export function RailPlaces(props: PlaceProps & Omit<PlaceFlags, 'slackAdded'>) {
  const slackAdded = useSlackAdded();
  const host = useCloudHost();
  return (
    <nav className="app-sidebar__nav browser-rail__places" aria-label="Places">
      {isClientWindow() && <HostCard />}
      {railPlaces({ ...props, slackAdded }).map(({ page, label, glyph }, index) =>
        <NavRow key={page} label={label} icon={glyph} active={props.current === page}
          title={index < 9 ? `${label} (⌘${index + 1})` : label} onClick={() => props.onNavigate(page)} />)}
      {host !== null && <>
        <div className="browser-rail__label">On your server</div>
        <NavRow label={host.name} icon={<CloudMark />} meta={host.online ? 'Online' : 'Offline'} active={false} disabled={!host.online}
          title={host.online ? `Opens ${host.name}’s own window` : `${host.name} isn’t on your server now`}
          onClick={() => void window.bridge.openRemoteHost(host.deviceID).catch(failure => console.warn('Unable to open the Cloud host’s window', failure))} />
      </>}
    </nav>
  );
}

/** The foot of the column: an update when there is one, then you, whose menu holds Usage, Resources and Settings. */
export function RailTools({ onNavigate, githubConnected }: PlaceProps & { githubConnected: boolean }) {
  return (
    <nav className="app-sidebar__nav browser-rail__tools" aria-label="Tools">
      {!isMacHostWindow() && <UpdateButton />}
      <AccountButton github={githubConnected} onSettings={() => onNavigate('settings')} />
    </nav>
  );
}
