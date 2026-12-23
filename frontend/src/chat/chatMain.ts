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
import type { RepositorySearchResultDto, WorkspaceDto } from '../types';
import { CAME } from './model';

const HOUR_MS = 3_600_000;

/**
 * What this Mac works in on GitHub that anyone can see: a fork's upstream, since that's what its people share. Whoever runs the server
 * reads these names, so a private repository's stays on this Mac, and so does one that GitHub didn't say is public.
 */
export function publicRepositories(find: (name: string) => Promise<RepositorySearchResultDto[]>): (workspaces: WorkspaceDto[]) => Promise<string[]> {
  // Asked again after an hour, not with each connection: a server that comes and goes would use up GitHub's limit.
  const asked = new Map<number, { at: number; open: boolean }>();
  const isPublic = async (id: number, name: string) => {
    const last = asked.get(id);
    if (last !== undefined && Date.now() - last.at < HOUR_MS) return last.open;
    try {
      const [found] = await find(name);
      const open = found?.id === id && found.visibility === 'public';
      asked.set(id, { at: Date.now(), open });
      return open;
    }
    // GitHub can't be read now: what it said last holds until the next connection asks again.
    catch { return last?.open ?? false; }
  };
  return async workspaces => {
    const here = workspaces.filter(each => each.hostingServer.provider === 'GITHUB' && each.hostingServer.webBaseUrl === 'https://github.com')
      .map(each => ({ id: each.monitoredRepositoryId, name: `${each.monitoredOwner}/${each.monitoredRepo}` }));
    const open = await Promise.all(here.map(each => isPublic(each.id, each.name)));
    return here.filter((_, index) => open[index]).map(each => each.name);
  };
}

/**
 * Chat for the app's one window, with a macOS notification for each new message while Shifting isn't in front. `open` shows a conversation,
 * or the group behind a link, as `join/` and its code.
 */
export function startChat({ helper, workspaces, find, window, reveal }: {
  helper: ChatFeedHost['helper'];
  workspaces: () => Promise<WorkspaceDto[]>;
  /** The GitHub repository with this owner/name, as GitHub says it is now. */
  find: (name: string) => Promise<RepositorySearchResultDto[]>;
  window: () => BrowserWindow | null;
  reveal: () => Promise<void>;
}): { feed: ChatFeed; open: (what: string) => void } {
  // One for each conversation: a newer message takes its place. Kept here, since one that's collected no longer hears its click.
  const shown = new Map<string, Notification>();
  let failed = false;
  const send = (channel: string, payload: unknown) => {
    const page = window();
    if (page !== null && !page.isDestroyed() && !page.webContents.isDestroyed()) page.webContents.send(channel, payload);
  };
  // A page still loading, as when the link starts Shifting, hears of it once it listens.
  let opening: string | null = null;
  const open = (what: string) => {
    opening = what;
    void reveal().then(() => { if (window()?.webContents.isLoading() === false) listening(); }).catch(error => console.warn('Unable to open a chat', error));
  };
  const listening = () => {
    if (opening !== null) send('chat:open', opening);
    opening = null;
  };
  const named = publicRepositories(find);
  const feed = new ChatFeed({
    helper,
    listening,
    changed: update => send('chat:update', update),
    repositories: () => workspaces().then(named),
    notify: (message, conversation, showText) => {
      if (failed || window()?.isFocused() === true || !Notification.isSupported()) return;
      shown.get(conversation.id)?.close();
      const group = conversation.topic && feed.snapshot().state.groups[conversation.topic.group];
      const notification = new Notification({ title: group ? `${message.from.login} in ${group.name}` : message.from.login, body: message.event === 'joined' ? CAME : showText ? message.text.slice(0, 300) : 'New message' });
      shown.set(conversation.id, notification);
      notification.on('click', () => open(conversation.id));
      notification.on('failed', (_event, error) => {
        // An unsigned build or a person's no: asking again for each message changes nothing.
        failed = true;
        console.warn('Chat notifications paused until restart. Use a signed build and allow notifications in System Settings.', error);
      });
      notification.show();
    },
  });
  return { feed, open };
}
