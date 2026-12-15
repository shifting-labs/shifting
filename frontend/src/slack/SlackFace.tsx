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

// Main keeps pictures only for people it met since the app started, so a face without one asks main to look its person up, at most
// every 20 seconds, as a Slack page may open in between.
const REASK_MS = 20_000;
let pictures = new Map<string, Record<string, string>>();
const askedAt = new Map<string, number>();
let wanted: { serverId: string; userId: string }[] = [];
const listeners = new Set<() => void>();

function askFor(serverId: string, userId: string): void {
  if (userId === '' || pictures.get(serverId)?.[userId] !== undefined) return;
  const key = `${serverId}/${userId}`;
  if (Date.now() - (askedAt.get(key) ?? -Infinity) < REASK_MS) return;
  askedAt.set(key, Date.now());
  wanted.push({ serverId, userId });
  // Faces drawn in one render are asked together: their effects all run before this.
  if (wanted.length === 1) queueMicrotask(() => {
    const people = wanted;
    wanted = [];
    // A bridge without Slack, as in a test's window, has no pictures.
    void window.bridge.getSlackPictures?.(people).then(found => {
      pictures = new Map(found.map(workspace => [workspace.serverId, workspace.pictures]));
      listeners.forEach(listener => listener());
    }, () => {});
  });
}

const initials = (name: string) => name.split(/\s+/).filter(part => part !== '').slice(0, 2).map(part => part[0].toUpperCase()).join('');

/** A Slack person's picture, or their initials while Slack has none or it does not load. */
export function SlackFace({ serverId, userId, name, className }: { serverId: string; userId: string; name: string; className: string }) {
  const [, setRead] = useState(0);
  const [failed, setFailed] = useState<string | null>(null);
  useEffect(() => {
    const changed = () => setRead(count => count + 1);
    listeners.add(changed);
    askFor(serverId, userId);
    return () => { listeners.delete(changed); };
  }, [serverId, userId]);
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
