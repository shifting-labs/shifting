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
import type { ReactNode } from 'react';
import { Activity, Calendar, Gauge, History, House, LayoutGrid, ListChecks, Mail, Settings, Users } from 'lucide-react';
import { JiraIcon } from '@shifting/jira/renderer';
import type { AppPage } from './AppSidebar';
import { NavRow } from './NavRow';
import { APP_NAVIGATION_SHORTCUTS } from './appNavigation';
import { settingsRoute } from './settings/routes';
import UpdateButton from './updates/UpdateButton';
import { SlackMark } from './slack/SlackMark';
import { useSlackAdded } from './slack/slackWorkspaces';

const icon = (Icon: typeof House) => <Icon size={16} aria-hidden="true" />;

type PlaceProps = {
  /** The place whose page shows; null while a web page covers the app. */
  current: AppPage | null;
  onNavigate: (page: AppPage) => void;
};

function place({ current, onNavigate }: PlaceProps, page: AppPage, label: string, glyph: ReactNode) {
  const shortcut = APP_NAVIGATION_SHORTCUTS.find(item => item.page === page);
  return <NavRow key={page} label={label} icon={glyph} active={current === page}
    title={shortcut ? `${label} (${shortcut.hint})` : label} onClick={() => onNavigate(page)} />;
}

/** Where you can go in the app, at the top of the column beside the sidebar. */
export function RailPlaces(props: PlaceProps & {
  /** Home shows the desktop GitHub sign-in's work, so a GitLab-only setup has no Home. */
  githubConnected: boolean;
  jiraConnected: boolean;
  /** A Google account is signed in, so Gmail is listed; Google calendars show in the Calendar. */
  googleConnected: boolean;
}) {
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
      {props.googleConnected && place(props, 'gmail', 'Gmail', icon(Mail))}
    </nav>
  );
}

/** The app's own tools, at the bottom of the column. */
export function RailTools(props: PlaceProps) {
  return (
    <nav className="app-sidebar__nav browser-rail__tools" aria-label="Tools">
      <UpdateButton />
      <NavRow label="Usage" icon={icon(Gauge)} active={false} onClick={() => { window.location.hash = settingsRoute('usage'); }} />
      <NavRow label="Resources" icon={icon(Activity)} active={false} onClick={() => { window.location.hash = settingsRoute('resources'); }} />
      {place(props, 'settings', 'Settings', icon(Settings))}
    </nav>
  );
}
