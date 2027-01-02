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
import path from 'node:path';
import { pathToFileURL } from 'node:url';
import type { IpcMainEvent, IpcMainInvokeEvent, WebContents } from 'electron';

/** The address of one of the app's own pages, such as `notices.html`: the development server's, or the built file's. */
export function appPage(name: string): string {
  return MAIN_WINDOW_VITE_DEV_SERVER_URL
    ? new URL(name, MAIN_WINDOW_VITE_DEV_SERVER_URL.replace('://localhost', '://127.0.0.1')).href
    : pathToFileURL(path.join(__dirname, `../renderer/${MAIN_WINDOW_VITE_NAME}/${name}`)).href;
}

type Surface = 'main' | 'notices' | 'editor';
const pages = new WeakMap<WebContents, { address: string; surface: Surface }>();
const childCalls = {
  notices: new Set(['notices:read', 'notices:dismiss', 'notices:open', 'notices:resize']),
  editor: new Set(['ide:bootstrap', 'ide:save', 'ide:execution', 'ide:request', 'ide:query-ready', 'ide:query-reply', 'ide:report',
    'ide:terminal-open', 'terminal:write', 'terminal:resize']),
};

/** Only the document for which main installed a preload may use its bridge. Screen changes use the hash. */
export function registerAppPage(contents: WebContents, address: string, surface: Surface, openLink?: (url: string) => void): void {
  const page = new URL(address).href.split('#', 1)[0];
  pages.set(contents, { address: page, surface });
  contents.on('will-redirect', event => { if (event.isMainFrame) event.preventDefault(); });
  // A mail's frame shows what it was given. A link in it that names its own frame would put a page of the sender's in its place, or open another app unasked.
  contents.on('will-frame-navigate', event => {
    if (surface !== 'main' || event.isMainFrame || event.url === 'about:srcdoc') return;
    event.preventDefault();
    if (/^https?:/i.test(event.url)) openLink?.(event.url);
  });
  contents.on('will-navigate', event => {
    if (surface === 'main' && event.url.split('#', 1)[0] === page) return;
    event.preventDefault();
    if (/^https?:/i.test(event.url)) openLink?.(event.url);
  });
}

export function allowsAppCall(event: IpcMainEvent | IpcMainInvokeEvent, channel: string): boolean {
  const page = pages.get(event.sender);
  const frame = event.senderFrame;
  if (!page || !frame || frame !== event.sender.mainFrame || frame.url.split('#', 1)[0] !== page.address) return false;
  return page.surface === 'main' || childCalls[page.surface].has(channel);
}
