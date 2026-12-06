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
import type { IpcRenderer } from 'electron';
import type { GoogleBridge } from './contracts';

export function createGoogleBridge(ipcRenderer: Pick<IpcRenderer, 'invoke'>): GoogleBridge {
  return {
    getGoogleStatus: () => ipcRenderer.invoke('google:status'),
    installGoogleConnector: () => ipcRenderer.invoke('google:install'),
    addGoogleAccount: () => ipcRenderer.invoke('google:accounts:add'),
    reconnectGoogleAccount: profile => ipcRenderer.invoke('google:accounts:reconnect', profile),
    removeGoogleAccount: profile => ipcRenderer.invoke('google:accounts:remove', profile),
    cancelGoogleSignIn: () => ipcRenderer.invoke('google:sign-in:cancel'),
    dismissGoogleSignIn: () => ipcRenderer.invoke('google:sign-in:dismiss'),
  };
}
