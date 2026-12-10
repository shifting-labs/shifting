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
import { createContext, useContext, type ComponentType, type ReactNode } from 'react';
import type { GoogleBridge } from '../contracts';

/** What "Ask about this" names when it opens the task composer. */
export type GoogleSubject = { kind: 'mail' | 'event'; profile: string; id: string; title: string; detail: string };

export type GoogleHost = {
  bridge: GoogleBridge;
  /** Settings → Integrations → Google Workspace. */
  settingsUrl: string;
  /** Settings → Agents → MCP servers, where each account's server is listed. */
  mcpSettingsUrl: string;
  openExternal: (url: string) => Promise<void>;
  /** Opens the task composer with the email or event named and Google Workspace picked; absent where no task can start. */
  askAbout?: (subject: GoogleSubject) => void;
  /** Why "Ask about this" cannot start a task now, such as no workspace to run it in; the button stays, disabled, with this on hover. */
  askBlocked?: string;
  /** The app's day and time fields, so an event's date and times are chosen as everywhere else in Shifting; the time field reports only whole `HH:MM` times. */
  DayField: ComponentType<{ id: string; value: string; onChange: (day: string) => void }>;
  TimeField: ComponentType<{ id: string; value: string; onChange: (time: string) => void }>;
  /** The app's star for ⌘L, beside the Gmail title; it names the account shown. Absent where pages can't be starred. */
  StarButton?: ComponentType<{ account: string }>;
  /** The app's confirm dialog, so a destructive step looks like every other one in Shifting. */
  ConfirmDialog: ComponentType<{
    title: string; children: ReactNode; confirmLabel: string; destructive?: boolean; busy?: boolean; onConfirm: () => void; onCancel: () => void;
  }>;
};

const Host = createContext<GoogleHost | null>(null);

export function GoogleHostProvider({ host, children }: { host: GoogleHost; children: ReactNode }) {
  return <Host.Provider value={host}>{children}</Host.Provider>;
}

export function useGoogleHost(): GoogleHost {
  const host = useContext(Host);
  if (host === null) throw new Error('Google Workspace requires its desktop host.');
  return host;
}
