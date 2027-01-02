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
import { useContext, useEffect, useState } from 'react';
import chatBot from './chat/bot.svg';
import { FromChat } from './chat/FromChat';
import { once } from './dataCache';
import { useHostingPresentation } from './pulls/PullRequestWorkspace';

type Props = {
  login: string;
  avatarUrl?: string | null;
  size?: number;
  className?: string;
  allowGitHubFallback?: boolean;
};

/** GitHub's REST/GraphQL `login` for a bot actor comes back with a literal
 *  `[bot]` suffix (e.g. "coderabbitai[bot]", "github-actions[bot]") — that
 *  suffix is GitHub's own marker that the actor is a Bot, not part of the
 *  account's real handle, so the `github.com/{login}.png` avatar shorthand
 *  404s on it (Coderabbit's actual avatar lives at
 *  github.com/coderabbitai.png). Stripped only for the image URL; `alt`
 *  and the fallback initial still use the original login. */
function avatarHandle(login: string): string {
  return login.replace(/\[bot]$/i, '');
}

/** How the backend names a picture it keeps. Only main may read it there. */
const KEPT = '/api/avatars/';
const pictures = new Map<string, string>();
const reading = new Map<string, Promise<string | null>>();

/** A kept picture as a data URL; null until it came, and when the backend no longer has it. */
function useKeptPicture(key: string | null): string | null {
  const [, came] = useState(0);
  useEffect(() => {
    if (key === null || pictures.has(key) || !window.bridge?.getCachedAvatar) return;
    let active = true;
    void once(reading, key, () => window.bridge.getCachedAvatar(key)).then(picture => {
      if (picture === null) return;
      pictures.set(key, picture);
      reading.delete(key);
      if (pictures.size > 1_000) pictures.delete([...pictures.keys()][0]);
      if (active) came(count => count + 1);
    });
    return () => { active = false; };
  }, [key]);
  return key === null ? null : pictures.get(key) ?? null;
}

/**
 * Profile picture with a colored-initial fallback, or in Chats a drawn face for a bot without a picture.
 *
 * If the image load fails — common for actors whose `login` isn't a real
 * GitHub handle (display names from commit authors like "Nazarii
 * Gudzovatyi", etc.) — we render a placeholder with the first character.
 * It's important that the fallback *still occupies the same 24×24 (or
 * whatever size) box*: if we hid the image with `display: none`, the
 * surrounding CSS Grid/Flex would re-place the sibling into the avatar
 * slot and its text would wrap at 3 chars per line.
 */
function Avatar({ login, avatarUrl, size = 20, className, allowGitHubFallback = true }: Props) {
  const { server } = useHostingPresentation();
  const inChat = useContext(FromChat);
  const [failedSource, setFailedSource] = useState<string | null>(null);
  const classes = ['avatar', className].filter(Boolean).join(' ');
  const hasLogin = login.trim().length > 0;
  const address = avatarUrl?.trim();
  const kept = address?.startsWith(KEPT) ? address.slice(KEPT.length) : null;
  const picture = useKeptPicture(kept);
  const source = kept !== null ? picture : address
    || (allowGitHubFallback && server?.provider !== 'GITLAB' && hasLogin
      ? `https://github.com/${encodeURIComponent(avatarHandle(login))}.png?size=${size * 2}`
      : null);

  if (failedSource === source || !hasLogin || !source) {
    if (inChat && avatarHandle(login) !== login) return <img className={classes} src={chatBot} alt={login} title={login} width={size} height={size} draggable={false} />;
    const initial = hasLogin ? login.trim().charAt(0).toUpperCase() : '?';
    return (
      <span
        className={classes + ' avatar--fallback'}
        style={{
          width: size,
          height: size,
          fontSize: Math.max(10, Math.round(size * 0.5)),
        }}
        aria-label={hasLogin ? login : 'unknown user'}
        role="img"
      >
        {initial}
      </span>
    );
  }

  return (
    <img
      className={classes}
      src={source}
      alt={login}
      width={size}
      height={size}
      onError={() => setFailedSource(source)}
    />
  );
}

export default Avatar;
