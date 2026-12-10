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
import { useState, type ReactNode } from 'react';
import { Activity, Calendar, History, House, LayoutGrid, ListChecks, Mail, Settings, Users } from 'lucide-react';
import { JiraIcon } from '@shifting/jira/renderer';
import { GoogleMark } from '@shifting/google/renderer';
import type { AppPage } from './AppSidebar';
import { NavRow } from './NavRow';
import { APP_NAVIGATION_SHORTCUTS } from './appNavigation';
import UsageMeter from './usage/UsageMeter';
import UpdateButton from './updates/UpdateButton';
import { SlackMark } from './slack/SlackMark';
import { useSlackAdded } from './slack/slackWorkspaces';

const icon = (Icon: typeof House) => <Icon size={16} aria-hidden="true" />;

const GOOGLE_OPEN_KEY = 'shifting.sidebar.google-open';
const readGoogleOpen = () => { try { return localStorage.getItem(GOOGLE_OPEN_KEY) !== 'false'; } catch { return true; } };
const saveGoogleOpen = (open: boolean) => { try { localStorage.setItem(GOOGLE_OPEN_KEY, String(open)); } catch { /* the fold is a preference */ } };

type PlaceProps = {
  /** The place whose page shows; null while a web page covers the app. */
  current: AppPage | null;
  onNavigate: (page: AppPage) => void;
};

function place({ current, onNavigate }: PlaceProps, page: AppPage, label: string, glyph: ReactNode, sub = false) {
  const shortcut = APP_NAVIGATION_SHORTCUTS.find(item => item.page === page);
  return <NavRow key={page} label={label} icon={glyph} sub={sub} active={current === page}
    title={shortcut ? `${label} (${shortcut.hint})` : label} onClick={() => onNavigate(page)} />;
}

/** Where you can go in the app, at the top of the column beside the sidebar. */
export function RailPlaces(props: PlaceProps & {
  /** Home shows the desktop GitHub sign-in's work, so a GitLab-only setup has no Home. */
  githubConnected: boolean;
  jiraConnected: boolean;
  /** A Google account is signed in, so Google Workspace's pages are listed. */
  googleConnected: boolean;
}) {
  const [googleOpen, setGoogleOpen] = useState(readGoogleOpen);
  // Slack shows only for someone who added it in Settings.
  const slack = useSlackAdded();
  return (
    <nav className="app-sidebar__nav browser-rail__places" aria-label="Places">
      {props.githubConnected && place(props, 'home', 'Home', icon(House))}
      {place(props, 'recent', 'Recent', icon(History))}
      {place(props, 'pulls', 'Pull requests', icon(ListChecks))}
      {place(props, 'workspaces', 'Workspaces', icon(LayoutGrid))}
      {place(props, 'teams', 'Circles', icon(Users))}
      {place(props, 'calendar', 'Calendar', icon(Calendar))}
      {slack && place(props, 'slack', 'Slack', <SlackMark size={16} />)}
      {props.jiraConnected && place(props, 'jira', 'Jira', <JiraIcon size={16} />)}
      {props.googleConnected && <>
        <NavRow label="Google Workspace" icon={<GoogleMark size={16} />} active={false} expanded={googleOpen}
          onClick={() => { saveGoogleOpen(!googleOpen); setGoogleOpen(!googleOpen); }} />
        {googleOpen && place(props, 'gmail', 'Gmail', icon(Mail), true)}
      </>}
    </nav>
  );
}

/** The app's own tools, at the bottom of the column. */
export function RailTools(props: PlaceProps) {
  return (
    <nav className="app-sidebar__nav browser-rail__tools" aria-label="Tools">
      <UpdateButton />
      <UsageMeter />
      {place(props, 'resources', 'Resources', icon(Activity))}
      {place(props, 'settings', 'Settings', icon(Settings))}
    </nav>
  );
}
