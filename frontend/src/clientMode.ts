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
import { app, type IpcMain } from 'electron';
import path from 'node:path';

// This app with no backend of its own, onto a Cloud host. Either a window the Mac app opens, which forwards its backend calls to the
// host and hands it the address and session to call them with, as SHIFTING_CLIENT_BACKEND and SHIFTING_DESKTOP_SESSION_TOKEN; or a
// client of your account, a device of its own, whose link helper SHIFTING_CLIENT_LINK names. Main imports this first, so its own
// data folder is set before anything reads it.

const address = process.env.SHIFTING_CLIENT_BACKEND ?? '';
/** The forwarder's address on this Mac, when this process is a window onto a Cloud host. */
export const clientBackend: string | null = /^http:\/\/127\.0\.0\.1:\d{1,5}$/.test(address) ? address : null;
/** A client's link helper, when this process is a client of your account: given in development; a client's own build carries one. */
export const clientLink: string | null = clientBackend === null && !app.isPackaged ? process.env.SHIFTING_CLIENT_LINK?.trim() || null : null;
export const isClient = clientBackend !== null || clientLink !== null;
/** Whose window this is, as the Mac app that opened it names the host and its server. */
export const clientHost = clientBackend === null ? null
  : { name: process.env.SHIFTING_CLIENT_NAME?.trim() || 'Cloud host', server: process.env.SHIFTING_CLIENT_SERVER?.trim() ?? '' };

// Beside the Mac app's own, so they never share a lock, a profile or a window's saved state.
if (isClient) app.setPath('userData', path.join(app.getPath('userData'), clientBackend === null ? 'Client' : 'Cloud host'));

/** What a window onto a Cloud host leaves to the Mac app or can't do yet, by the calls the screens make, and why. */
const REFUSED: ReadonlyArray<readonly [RegExp, string]> = [
  [/^companion:/, 'iPhone access stays in the Mac app.'],
  // A client joins your server itself; the Mac's window uses the Mac's.
  clientLink === null ? [/^remote:/, 'The Remote server stays in the Mac app.'] : [/^remote:open-host$/, 'A client opens onto its Cloud host by itself.'],
  [/^lid-closed:/, 'What happens when you close the lid stays in the Mac app.'],
  [/^app:update-/, 'The Mac app keeps itself up to date.'],
  [/^provider:|^settings:(claude|codex|antigravity)-accounts:add$/, 'Agents sign in on the Cloud host: run shifting-host sign-in there.'],
  [/^resources:(show-worktree|trash-worktree|disk|clear-editor-data|close-editor)$|^workspaces:old-folders:trash$/, 'Worktrees live on the Cloud host.'],
  [/^ide:|^terminal:/, 'The editor and the terminal aren’t in a window onto the Cloud host.'],
];

/** Why a window onto a Cloud host can't make this call, or null when it can. */
export function refusal(channel: string): string | null {
  return isClient ? REFUSED.find(([pattern]) => pattern.test(channel))?.[1] ?? null : null;
}

/**
 * In a window onto a Cloud host, each call it can't make answers why in place of what this Mac would do; nothing changes otherwise.
 * Installed before main and its plugins register a call, so every one goes through it.
 */
export function guardClientCalls(ipc: IpcMain): void {
  if (!isClient) return;
  const handle = ipc.handle.bind(ipc);
  const on = ipc.on.bind(ipc);
  ipc.handle = (channel, listener) => {
    const why = refusal(channel);
    handle(channel, why === null ? listener : () => { throw new Error(why); });
  };
  ipc.on = (channel, listener) => on(channel, refusal(channel) === null ? listener : () => undefined);
}
