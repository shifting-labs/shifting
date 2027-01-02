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
import fs from 'node:fs';
import path from 'node:path';
import { HOST } from '@shifting/remote/contracts';

// Where this computer's work runs, and what that leaves this process. On this Mac, the app runs its own backend. On your Cloud host,
// it's a client of your account: a device of its own, whose link helper reaches the host through your server. And a window the Mac
// app opens onto its host forwards its backend calls through the Mac's helper, with the address in SHIFTING_CLIENT_BACKEND
// and the session it gets on its input. Main imports this first, so each keeps its own data folder before anything reads one.

const address = process.env.SHIFTING_CLIENT_BACKEND ?? '';
/** The forwarder's address on this Mac, when this process is a window onto a Cloud host. */
export const clientBackend: string | null = /^http:\/\/127\.0\.0\.1:\d{1,5}$/.test(address) ? address : null;

declare const __SHIFTING_REMOTE_SIGN_IN__: string;
const builtIn = typeof __SHIFTING_REMOTE_SIGN_IN__ === 'string' ? __SHIFTING_REMOTE_SIGN_IN__ : '';
const named = (builtIn || (process.env.SHIFTING_REMOTE_SIGN_IN ?? '')).trim().toLowerCase();
/**
 * The server of the service people sign in to: the one this app was built with, which nothing on this Mac changes, or else the environment's.
 * Without either, the app knows no service.
 */
export const signInServer: string | null = named.length <= 253 && HOST.test(named) ? named : null;

const base = app.getPath('userData');
/** Where this computer's work runs, since its first start or as chosen in Settings › General; null while that first start still asks about the service. */
export const workFile = path.join(base, 'work.json');

/** Work runs on this Mac unless its person chose a server of their own. None yet on a first start, which asks about the service first, where there is one. */
function chosen(): WorkPlace | null {
  // Linux's app is a client of your account: work on Linux itself comes later.
  if (process.platform === 'linux') return 'host';
  let asked = false;
  try {
    const where = (JSON.parse(fs.readFileSync(workFile, 'utf8')) as { where?: unknown }).where;
    if (where === 'mac' || where === 'host') return where;
    asked = where === null;
  }
  catch { /* the first start, or one from before this was kept */ }
  return signInServer !== null && (asked || !fs.existsSync(path.join(base, 'Local State'))) ? null : 'mac';
}

export type WorkPlace = 'mac' | 'host';
/** Where this computer's work runs; none in a window the Mac app opens onto its host, or until a first start's question is answered. */
export const workRuns: WorkPlace | null = clientBackend === null ? chosen() : null;
export const firstStart = clientBackend === null && workRuns === null;
/** A client's link helper: the app carries one, and development names its own. */
export const clientLink: string | null = workRuns !== 'host' ? null
  : app.isPackaged ? path.join(process.resourcesPath, 'client-link', 'shifting-client-link') : process.env.SHIFTING_CLIENT_LINK?.trim() || null;
export const isClient = clientBackend !== null || workRuns === 'host';
/** Whose window this is, as the Mac app that opened it names the host and its server. */
export const clientHost = clientBackend === null ? null
  : { name: process.env.SHIFTING_CLIENT_NAME?.trim() || 'My server', server: process.env.SHIFTING_CLIENT_SERVER?.trim() ?? '' };

// Beside the Mac app's own, so they never share a lock, a profile or a window's saved state.
if (clientBackend !== null) {
  const profile = process.env.SHIFTING_CLIENT_PROFILE;
  if (!profile || !/^[0-9a-f]{64}$/.test(profile)) throw new Error('Missing Cloud host profile. Open this window from Shifting.');
  app.setPath('userData', path.join(base, 'Cloud host', profile));
}
else if (isClient) app.setPath('userData', path.join(base, 'Client'));

/** Keeps where work runs, for the next start: the app starts again the chosen way, with each way's own data where it was. Null has that start ask too. */
export function chooseWork(where: WorkPlace | null): void {
  fs.writeFileSync(workFile, JSON.stringify({ where }), { mode: 0o600 });
}

/** What a client, or a window the Mac app opens onto its host, can't do here or leaves to the Mac app, by the calls the screens make, and why. */
const REFUSED: ReadonlyArray<readonly [RegExp, string]> = [
  [/^companion:/, 'iPhone access is for work on this Mac: your iPhone reaches your server itself.'],
  // A client joins your server itself and keeps itself up to date; the Mac's window leaves both, and where work runs, to the Mac app.
  ...clientBackend === null ? [[/^remote:open-host$/, 'A client opens onto your server by itself.'] as const]
    : [[/^remote:/, 'The Remote server stays in the Mac app.'] as const, [/^app:update-/, 'The Mac app keeps itself up to date.'] as const,
      [/^work:/, 'Where work runs is for the Mac app to choose.'] as const],
  [/^lid-closed:/, 'What happens when you close the lid matters only for work on this Mac.'],
  [/^parts:/, 'Parts are for work on this Mac: your server has its own.'],
  [/^provider:|^settings:(claude|codex|antigravity)-accounts:add$/, 'Agents sign in on your server: run shifting-host sign-in there.'],
  // The server never gives its saved sign-ins to another computer.
  [/^pat:copy$/, 'The token stays on your server.'],
  // A download reply names a file in the backend's own temporary folder. A remote path has no meaning on this computer.
  [/^google:mail:attachment:(open|save)$/, 'Open or save this attachment in Gmail. Your server can’t save it directly on this computer.'],
  [/^resources:(show-worktree|trash-worktree|disk|clear-editor-data|close-editor)$|^workspaces:old-folders:trash$/, 'Worktrees live on your server.'],
  [/^ide:|^terminal:/, 'The editor and the terminal aren’t in a window onto your server.'],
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
