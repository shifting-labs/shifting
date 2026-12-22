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
import { Calendar, CircleDot, FolderGit2, GitPullRequest, History, House, ListTodo, Mail, MessageSquare, Users } from 'lucide-react';
import type { AppPage } from './AppSidebar';
import { NavRow } from './NavRow';
import { AccountButton } from './AccountMenu';
import { useChat } from './chat/chatStore';
import { waitingCount } from './chat/model';
import { useWorkCount } from './home/workCount';
import UpdateButton from './updates/UpdateButton';
import { ClientHostContext, isClientWindow, isMacHostWindow } from './clientWindow';
import { CloudMark } from './CloudMark';
import { usePoll } from './resources/live';

const icon = (Icon: typeof House) => <Icon size={18} aria-hidden="true" />;

type PlaceProps = {
  /** The place whose page shows; null while a web page covers the app. */
  current: AppPage | null;
  onNavigate: (page: AppPage) => void;
};

type PlaceFlags = {
  /** Home shows the desktop GitHub sign-in's work, so a GitLab-only setup has no Home. */
  githubConnected: boolean;
  /** My work lists Jira tickets too, so it shows with Jira alone. */
  jiraConnected: boolean;
  /** A Google account is signed in, so Gmail is listed; Google calendars show in the Calendar. */
  googleConnected: boolean;
};

type Place = { page: AppPage; label: string; glyph: ReactNode };

/** The places in the column, top to bottom; ⌘1–⌘9 open the first nine. */
export function railPlaces(flags: PlaceFlags): Place[] {
  const places: (Place | false)[] = [
    flags.githubConnected && { page: 'home', label: 'Home', glyph: icon(House) },
    (flags.githubConnected || flags.jiraConnected) && { page: 'work', label: 'My work', glyph: icon(ListTodo) },
    { page: 'workspaces', label: 'Workspaces', glyph: icon(FolderGit2) },
    { page: 'recent', label: 'Recent', glyph: icon(History) },
    { page: 'pulls', label: 'Pull requests', glyph: icon(GitPullRequest) },
    { page: 'work-items', label: 'Work items', glyph: icon(CircleDot) },
    { page: 'teams', label: 'Circles', glyph: icon(Users) },
    { page: 'calendar', label: 'Calendar', glyph: icon(Calendar) },
    flags.googleConnected && { page: 'gmail', label: 'Gmail', glyph: icon(Mail) },
    // Last, so the places above keep their shortcuts. The Mac app keeps the chat, so its window onto a Cloud host has none.
    flags.githubConnected && !isMacHostWindow() && { page: 'chats', label: 'Chats', glyph: icon(MessageSquare) },
  ];
  return places.filter(place => place !== false);
}

/** The place a page belongs to, as its rail entry names it, for the way back from a web page; a page with none is Shifting. */
export function placeLabel(page: AppPage, flags: PlaceFlags): string {
  return railPlaces(flags).find(place => place.page === page)?.label ?? 'Shifting';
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
export function RailPlaces(props: PlaceProps & PlaceFlags) {
  const host = useCloudHost();
  const waiting = useChat(waitingCount);
  const needed = useWorkCount();
  const badgeOf = (page: AppPage) => page === 'chats' && waiting > 0 ? { count: waiting, label: `${waiting} waiting` }
    : page === 'work' && needed > 0 ? { count: needed, label: `${needed} need you` } : undefined;
  return (
    <nav className="app-sidebar__nav browser-rail__places" aria-label="Places">
      {isClientWindow() && <HostCard />}
      {railPlaces(props).map(({ page, label, glyph }, index) =>
        <NavRow key={page} label={label} icon={glyph} active={props.current === page} badge={badgeOf(page)}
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
