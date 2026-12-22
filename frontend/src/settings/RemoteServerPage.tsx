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
import { Dialog } from './primitives';
import { settingsRoute } from './routes';

// A Mac working on its Cloud host is a client of your account: it joined as this computer, by its own name.
export const remoteHost = (): RemoteHost => ({
  bridge: window.bridge,
  macName: () => isClientWindow() ? window.bridge.computerName() : window.bridge.readCompanion().then(view => view.macName),
  openIPhoneAccess: () => { window.location.hash = settingsRoute('remote-access'); },
  openExternal: url => window.bridge.openInAppBrowser(url),
  findGitHubUser: login => window.bridge.findGitHubUser(login),
  Dialog,
  client: isClientWindow(),
});

/** Settings → Remote server: the Mac joins its own Shifting Remote server, which the plugin draws. */
export default function RemoteServerPage() {
  return <RemoteServerSettings host={remoteHost()} />;
}
