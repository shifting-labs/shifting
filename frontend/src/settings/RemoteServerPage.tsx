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

import { RemoteServerSettings, type RemoteHost } from '@shifting/remote/renderer';
import { isClientWindow } from '../clientWindow';
import { RowMenu } from '../WorkRowMenu';
import { Dialog } from './primitives';

export const openChats = (githubID?: number): void => { window.location.hash = githubID === undefined ? '#/chats' : `#/chats/${githubID}`; };

// A Mac joins by the name it has for iPhone access. One without it, or working on its Cloud host as a client, goes by this computer's own.
export const remoteHost = (): RemoteHost => ({
  bridge: window.bridge,
  macName: async () => (isClientWindow() ? null : (await window.bridge.readCompanion()).macName) ?? window.bridge.computerName(),
  openExternal: url => window.bridge.openInAppBrowser(url),
  findGitHubUser: login => window.bridge.findGitHubUser(login),
  openChats,
  Dialog,
  RowMenu,
  client: isClientWindow(),
});

/** Settings → Remote server: the Mac joins its own Shifting Remote server, which the plugin draws. */
export default function RemoteServerPage() {
  return <RemoteServerSettings host={remoteHost()} />;
}
