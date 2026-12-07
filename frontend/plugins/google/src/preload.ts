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
    getGoogleAgentServer: profile => ipcRenderer.invoke('google:agent-server', profile),
    searchGoogleMail: (profile, query, pageToken) => ipcRenderer.invoke('google:mail:search', profile, query, pageToken),
    getGoogleSenderLogo: domain => ipcRenderer.invoke('google:mail:logo', domain),
    openGoogleMail: (profile, messageId) => ipcRenderer.invoke('google:mail:open', profile, messageId),
    sendGoogleMail: (profile, mail) => ipcRenderer.invoke('google:mail:send', profile, mail),
    archiveGoogleMail: (profile, messageId) => ipcRenderer.invoke('google:mail:archive', profile, messageId),
    starGoogleMail: (profile, messageId, starred) => ipcRenderer.invoke('google:mail:star', profile, messageId, starred),
    markGoogleMailUnread: (profile, messageId) => ipcRenderer.invoke('google:mail:unread', profile, messageId),
    openGoogleAttachment: (profile, messageId, attachmentId) => ipcRenderer.invoke('google:mail:attachment:open', profile, messageId, attachmentId),
    saveGoogleAttachment: (profile, messageId, attachmentId) => ipcRenderer.invoke('google:mail:attachment:save', profile, messageId, attachmentId),
    listGoogleCalendars: profile => ipcRenderer.invoke('google:calendar:list', profile),
    listGoogleEvents: (profile, calendarId, from, to) => ipcRenderer.invoke('google:calendar:events', profile, calendarId, from, to),
    readGoogleEvent: (profile, calendarId, eventId) => ipcRenderer.invoke('google:calendar:event', profile, calendarId, eventId),
    createGoogleEvent: (profile, draft) => ipcRenderer.invoke('google:calendar:create', profile, draft),
    updateGoogleEvent: (profile, eventId, draft) => ipcRenderer.invoke('google:calendar:update', profile, eventId, draft),
    deleteGoogleEvent: (profile, calendarId, eventId) => ipcRenderer.invoke('google:calendar:delete', profile, calendarId, eventId),
    answerGoogleInvite: (profile, calendarId, eventId, reply) => ipcRenderer.invoke('google:calendar:reply', profile, calendarId, eventId, reply),
  };
}
