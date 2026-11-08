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
import { expect, it } from 'vitest';
import { avatarCacheHeaders } from './githubAvatars';

it('keeps GitHub avatars and their login redirect for an hour', () => {
  expect(avatarCacheHeaders({
    url: 'https://avatars.githubusercontent.com/u/123?s=80&v=4', statusCode: 200,
    responseHeaders: { 'Cache-Control': ['max-age=300'], 'content-type': ['image/png'] },
  })).toEqual({ responseHeaders: { 'content-type': ['image/png'], 'cache-control': ['max-age=3600'] } });
  expect(avatarCacheHeaders({ url: 'https://github.com/octocat.png?size=80', statusCode: 302, responseHeaders: { 'cache-control': ['no-cache'] } }))
    .toEqual({ responseHeaders: { 'cache-control': ['max-age=3600'] } });
});

it('leaves failures and other GitHub responses to their own headers', () => {
  for (const [url, statusCode] of [
    ['https://github.com/octocat.png?size=80', 504],
    ['https://avatars.githubusercontent.com/u/123?v=4', 404],
    ['https://github.com/user-attachments/assets/0f1e2d3c', 302],
    ['https://github.com/owner/repo.png', 200],
    ['https://example.com/octocat.png', 200],
  ] as const) {
    expect(avatarCacheHeaders({ url, statusCode, responseHeaders: { 'cache-control': ['no-cache'] } })).toEqual({});
  }
});
