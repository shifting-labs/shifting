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

import RemoteServerSettingsView from './renderer/RemoteServerSettings';
import { RemoteHostProvider, type RemoteHost } from './renderer/host';
import './renderer/remote.css';

export type { RemoteHost } from './renderer/host';
export { RemoteHostProvider } from './renderer/host';
export { LostPhone, RemoteServerContents, useRemoteServer, type RemoteActions } from './renderer/RemoteServerSettings';

export function RemoteServerSettings({ host }: { host: RemoteHost }) {
  return <RemoteHostProvider host={host}><RemoteServerSettingsView /></RemoteHostProvider>;
}
