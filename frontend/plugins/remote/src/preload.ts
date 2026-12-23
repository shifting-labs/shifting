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
import type { RemoteBridge } from './contracts';

/** `subscribe` hears what the main process sends on a channel, and returns how to stop. */
export function createRemoteBridge(ipcRenderer: Pick<IpcRenderer, 'invoke'> & { subscribe: <T>(channel: string, callback: (payload: T) => void) => () => void }): RemoteBridge {
  return {
    remoteInviteWaiting: () => ipcRenderer.invoke('remote:invite-waiting'),
    takeRemoteInvite: () => ipcRenderer.invoke('remote:invite-take'),
    onRemoteInvite: callback => ipcRenderer.subscribe('remote:invite', callback),
    getRemoteServer: () => ipcRenderer.invoke('remote:status'),
    setRemoteServer: join => ipcRenderer.invoke('remote:set', join),
    retryRemoteServer: () => ipcRenderer.invoke('remote:retry'),
    checkRemoteCode: code => ipcRenderer.invoke('remote:check', code),
    compareRemoteDevice: deviceID => ipcRenderer.invoke('remote:compare', deviceID),
    confirmRemoteDigits: digits => ipcRenderer.invoke('remote:confirm', digits),
    decideRemoteDevice: (deviceID, choice) => ipcRenderer.invoke('remote:decide', deviceID, choice),
    manageRemotePerson: (action, email, github) => ipcRenderer.invoke('remote:manage', action, email, github),
    changeRemoteInviteCodes: change => ipcRenderer.invoke('remote:invite-codes', change),
    openRemoteHost: deviceID => ipcRenderer.invoke('remote:open-host', deviceID),
    remoteSignInServer: () => ipcRenderer.invoke('remote:sign-in-server'),
    signInToRemote: (host, inviteCode) => ipcRenderer.invoke('remote:sign-in', host, inviteCode),
    connectGitHub: () => ipcRenderer.invoke('remote:connect-github'),
    cancelGitHub: () => ipcRenderer.invoke('remote:cancel-github'),
    startRemoteAccountOver: () => ipcRenderer.invoke('remote:start-over'),
    deleteRemoteAccount: () => ipcRenderer.invoke('remote:delete-account'),
    getChat: () => ipcRenderer.invoke('chat:get'),
    onChat: callback => ipcRenderer.subscribe('chat:update', callback),
    turnChat: on => ipcRenderer.invoke('chat:turn', on),
    chat: action => ipcRenderer.invoke('chat:act', action),
    discardChatMessage: id => ipcRenderer.invoke('chat:discard', id),
    onOpenChat: callback => ipcRenderer.subscribe('chat:open', callback),
  };
}
