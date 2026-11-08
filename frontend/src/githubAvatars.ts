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

/** GitHub's public avatar host, or github.com's `/{login}.png` redirect to it; never other github.com paths. */
export function isGitHubAvatar(url: URL): boolean {
  return url.protocol === 'https:' && !url.port && !url.username && !url.password
    && (url.hostname === 'avatars.githubusercontent.com'
      || (url.hostname === 'github.com' && /^\/[a-z\d-]+\.png$/i.test(url.pathname)));
}

type AvatarResponse = { url: string; statusCode: number; responseHeaders?: Record<string, string[]> };

/**
 * GitHub lets an avatar be reused for five minutes and its `/{login}.png` redirect not at all, so each Home load
 * asked github.com again. Failed responses keep their own headers so a later load retries.
 * ponytail: only the window's memory cache sees this hour; Chromium's disk cache keeps GitHub's header, so after
 * a restart avatars revalidate on GitHub's five minutes. Serve them from main with our own store if that matters.
 */
export function avatarCacheHeaders(response: AvatarResponse): { responseHeaders?: Record<string, string[]> } {
  if ((response.statusCode !== 200 && response.statusCode !== 302) || !isGitHubAvatar(new URL(response.url))) return {};
  const kept = Object.entries(response.responseHeaders ?? {}).filter(([name]) => name.toLowerCase() !== 'cache-control');
  return { responseHeaders: { ...Object.fromEntries(kept), 'cache-control': ['max-age=3600'] } };
}
