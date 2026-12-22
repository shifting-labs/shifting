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
import { useEffect, useState, type ReactNode } from 'react';
import { FolderGit2 } from 'lucide-react';
import Avatar from '../Avatar';
import { loadProfile } from '../UserAvatar';
import type { UserProfileDto } from '../types';
import { inCommon } from './model';

/** Someone's public GitHub profile; null until it's read, or where it can't be. */
export function useProfile(login: string | undefined): UserProfileDto | null {
  const [read, setRead] = useState<{ login: string; profile: UserProfileDto | null } | null>(null);
  useEffect(() => {
    if (login === undefined) return;
    let current = true;
    void loadProfile(login).then(profile => { if (current) setRead({ login, profile }); });
    return () => { current = false; };
  }, [login]);
  // The last person's name never stands over the next one's username.
  return read?.login === login ? read?.profile ?? null : null;
}

/** Someone as GitHub knows them: a large picture, their name, username and bio, and what you share; `children` go under it. */
export function PersonCard({ login, shared, children }: { login: string; shared?: number; children?: ReactNode }) {
  const profile = useProfile(login);
  return <div className="chat-person">
    <div className="chat-person__who">
      <Avatar login={login} avatarUrl={profile?.avatarUrl} size={48} />
      <div className="chat-two"><span className="chat-person__name">{profile?.name ?? login}</span>{profile?.name && <span className="chat-muted">{login}</span>}</div>
    </div>
    {profile?.bio && <p>{profile.bio}</p>}
    {shared !== undefined && <div className="chat-facts"><FolderGit2 size={14} aria-hidden="true" />{inCommon(shared)}</div>}
    {children}
  </div>;
}

export const openProfile = (login: string): void => { void window.bridge.openInAppBrowser(`https://github.com/${encodeURIComponent(login)}`); };
