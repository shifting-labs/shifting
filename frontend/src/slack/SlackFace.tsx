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

import { useEffect, useState } from 'react';
import '../css/slack-face.css';

// The backend looks a new person's picture up in the background after their message shows, so faces read the pictures again at most
// every 20 seconds while one is on screen.
const REREAD_MS = 20_000;
let pictures = new Map<string, Record<string, string>>();
let readAt = 0;
const listeners = new Set<() => void>();

export function refreshSlackPictures(): void {
  if (Date.now() - readAt < REREAD_MS) return;
  readAt = Date.now();
  // A bridge without Slack, as in a test's window, has no pictures.
  void window.bridge.getSlackPictures?.().then(found => {
    pictures = new Map(found.map(workspace => [workspace.serverId, workspace.pictures]));
    listeners.forEach(listener => listener());
  }, () => {});
}

const initials = (name: string) => name.split(/\s+/).filter(part => part !== '').slice(0, 2).map(part => part[0].toUpperCase()).join('');

/** A Slack person's picture, or their initials while Slack has none or it does not load. */
export function SlackFace({ serverId, userId, name, className }: { serverId: string; userId: string; name: string; className: string }) {
  const [, setRead] = useState(0);
  const [failed, setFailed] = useState<string | null>(null);
  useEffect(() => {
    const changed = () => setRead(count => count + 1);
    listeners.add(changed);
    refreshSlackPictures();
    return () => { listeners.delete(changed); };
  }, []);
  const picture = pictures.get(serverId)?.[userId];
  return (
    <span className={className} aria-hidden="true">
      {picture !== undefined && picture !== failed
        ? <img src={picture} alt="" referrerPolicy="no-referrer" onError={() => setFailed(picture)} />
        : initials(name)}
    </span>
  );
}

/** A Slack workspace's mark. Slack's agent tools don't share workspace icons, so it is the name's initials on a color the name picks. */
export function WorkspaceFace({ name }: { name: string }) {
  const hue = [...name].reduce((sum, char) => (sum * 31 + char.charCodeAt(0)) % 360, 7);
  return <span className="slk-workspace-face" style={{ backgroundColor: `oklch(0.55 0.12 ${hue})` }} aria-hidden="true">{initials(name)}</span>;
}
