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
import type { RemoteBridge } from '../contracts';

/** An open row menu: what it's for, its choices, and the button it hangs from. */
export type RemoteRowMenu = { label: string; items: { label: string; icon: ReactNode; run: () => void; destructive?: boolean }[]; anchor: HTMLElement };

export type RemoteHost = {
  bridge: RemoteBridge;
  /** This Mac's name as iPhone access keeps it; the server shows it to the account's other devices and its admins. */
  macName: () => Promise<string | null>;
  openExternal: (url: string) => Promise<void>;
  /** A GitHub person by username, with their account's ID, through this Mac's own GitHub sign-in; null when GitHub has none. */
  findGitHubUser: (login: string) => Promise<{ id: number; login: string } | null>;
  /** Opens Chats, at the chat with this person when one is named. */
  openChats: (githubID?: number) => void;
  /** A client of the account, which runs no work and has no iPhone access: the page says this computer, never this Mac or iCloud. */
  client?: boolean;
  /** The app's menu for a row, held under the … that opens it. */
  RowMenu: ComponentType<{ menu: RemoteRowMenu | null; onClose: () => void }>;
  /** The settings window's dialog, so removing asks first the way other settings do. */
  Dialog: ComponentType<{ title: string; children: ReactNode; confirmLabel: string; confirmDisabled?: boolean; danger?: boolean; onConfirm: () => void; onCancel: () => void }>;
};

const Host = createContext<RemoteHost | null>(null);

export function RemoteHostProvider({ host, children }: { host: RemoteHost; children: ReactNode }) {
  return <Host.Provider value={host}>{children}</Host.Provider>;
}

export function useRemoteHost(): RemoteHost {
  const host = useContext(Host);
  if (host === null) throw new Error('Remote server settings require their desktop host.');
  return host;
}
