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
import { execFile } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { app, shell } from 'electron';

export type OtherBrowser = { name: string; path: string };

// ponytail: the browsers people use most; one not listed here still opens through "default browser" when it is the default.
const KNOWN: [app: string, name: string][] = [
  ['Google Chrome', 'Chrome'], ['Safari', 'Safari'], ['Firefox', 'Firefox'], ['Arc', 'Arc'], ['Microsoft Edge', 'Edge'], ['Brave Browser', 'Brave'],
];

/** The other browsers installed on this Mac, by the names people call them. */
export function otherBrowsers(): OtherBrowser[] {
  const folders = ['/Applications', path.join(os.homedir(), 'Applications'), '/System/Cryptexes/App/System/Applications'];
  return KNOWN.flatMap(([bundle, name]) => {
    const found = folders.map(folder => path.join(folder, `${bundle}.app`)).find(candidate => fs.existsSync(candidate));
    return found ? [{ name, path: found }] : [];
  });
}

function webAddress(url: unknown): string {
  if (typeof url !== 'string' || !/^https?:\/\//i.test(url)) throw new Error('Only web addresses open in another browser.');
  return url;
}

/** Opens the address in one of the other browsers found, chosen by its path. */
export async function openInOtherBrowser(url: unknown, browserPath: unknown): Promise<void> {
  const address = webAddress(url);
  const browser = otherBrowsers().find(candidate => candidate.path === browserPath);
  if (!browser) throw new Error('That browser is no longer installed.');
  await new Promise<void>((resolve, reject) => execFile('/usr/bin/open', ['-a', browser.path, address], error => error ? reject(error) : resolve()));
}

/** Opens the address outside Shifting: in the default browser, or, when Shifting is it, in the first other browser found. An email address starts an email. */
export async function openOutside(url: unknown): Promise<void> {
  // No `?`, so nothing but who it goes to is filled in.
  if (typeof url === 'string' && /^mailto:[^\s?&]+@[^\s?&]+$/.test(url)) return shell.openExternal(url);
  const address = webAddress(url);
  const other = otherBrowsers()[0];
  if (app.isDefaultProtocolClient('https') && other) return openInOtherBrowser(address, other.path);
  await shell.openExternal(address);
}
