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
import { Notification, type BrowserWindow } from 'electron';
import { ChatFeed, type ChatFeedHost } from '@shifting/remote/main';
import type { WorkspaceDto } from '../types';

/** What this Mac works in on GitHub: a fork's upstream, since that's what its people share. */
export function chatRepositories(workspaces: WorkspaceDto[]): string[] {
  return workspaces.filter(each => each.hostingServer.provider === 'GITHUB' && each.hostingServer.webBaseUrl === 'https://github.com')
    .map(each => `${each.monitoredOwner}/${each.monitoredRepo}`);
}

/** Chat for the app's one window, with a macOS notification for each new message while Shifting isn't in front. */
export function startChat({ helper, workspaces, window, reveal }: {
  helper: ChatFeedHost['helper'];
  workspaces: () => Promise<WorkspaceDto[]>;
  window: () => BrowserWindow | null;
  reveal: () => Promise<void>;
}): ChatFeed {
  // One for each conversation: a newer message takes its place. Kept here, since one that's collected no longer hears its click.
  const shown = new Map<string, Notification>();
  let failed = false;
  const send = (channel: string, payload: unknown) => {
    const page = window();
    if (page !== null && !page.isDestroyed() && !page.webContents.isDestroyed()) page.webContents.send(channel, payload);
  };
  const feed = new ChatFeed({
    helper,
    changed: update => send('chat:update', update),
    repositories: () => workspaces().then(chatRepositories),
    notify: (message, conversation, showText) => {
      if (failed || window()?.isFocused() === true || !Notification.isSupported()) return;
      shown.get(conversation.id)?.close();
      const group = conversation.topic && feed.snapshot().state.groups[conversation.topic.group];
      const notification = new Notification({ title: group ? `${message.from.login} in ${group.name}` : message.from.login, body: showText ? message.text.slice(0, 300) : 'New message' });
      shown.set(conversation.id, notification);
      // ponytail: a reopened window's page may not listen yet, so then the click only brings Shifting back.
      notification.on('click', () => void reveal().then(() => send('chat:open', conversation.id)).catch(error => console.warn('Unable to open a chat', error)));
      notification.on('failed', (_event, error) => {
        // An unsigned build or a person's no: asking again for each message changes nothing.
        failed = true;
        console.warn('Chat notifications paused until restart. Use a signed build and allow notifications in System Settings.', error);
      });
      notification.show();
    },
  });
  return feed;
}
