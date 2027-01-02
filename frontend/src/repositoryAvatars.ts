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
import { backendBase } from './backendProcess';
import { backendFetch } from './backendJson';

const pending = new Map<string, Promise<string | null>>();
const DOMAIN = /^(?=.{1,253}$)[a-z\d](?:[a-z\d-]{0,61}[a-z\d])?(?:\.[a-z\d](?:[a-z\d-]{0,61}[a-z\d])?)+$/i;

/** Share owner reads across windows and sizes, keeping backend access in Electron main. */
export async function repositoryAvatar(owner: unknown, refresh: unknown = false): Promise<string | null> {
  if (typeof owner !== 'string' || !/^[a-z\d](?:[a-z\d-]{0,37}[a-z\d])?$/i.test(owner)
    || typeof refresh !== 'boolean') throw new Error('Invalid repository avatar request');
  return shared(`repositories/${owner.toLowerCase()}`, refresh);
}

/** The picture of a commit's author or a repository's person, by the key the backend gave instead of an address; null when it has none. */
export async function cachedAvatar(key: unknown): Promise<string | null> {
  if (typeof key !== 'string' || !/^[0-9a-f]{64}$/.test(key)) throw new Error('Invalid avatar request');
  return shared(key, false);
}

/** A mail sender's site logo, read again once it is a day old; null when the site has none. */
export async function siteLogo(domain: unknown): Promise<string | null> {
  if (typeof domain !== 'string' || !DOMAIN.test(domain)) throw new Error('Invalid site logo request');
  return shared(`sites/${domain.toLowerCase()}`, true);
}

async function shared(path: string, refresh: boolean): Promise<string | null> {
  const key = `${path}:${refresh}`;
  const existing = pending.get(key);
  if (existing) return existing;
  const request = readAvatar(path, refresh);
  pending.set(key, request);
  try { return await request; }
  finally { pending.delete(key); }
}

async function readAvatar(path: string, refresh: boolean): Promise<string | null> {
  const response = await backendFetch(`${backendBase()}/api/avatars/${path}?refresh=${refresh}`, {
    signal: AbortSignal.timeout(30_000),
  });
  if (response.status === 404) return null;
  if (!response.ok) throw new Error(`Avatar read failed (${response.status})`);
  const type = response.headers.get('content-type')?.split(';')[0];
  if (!type || !['image/png', 'image/jpeg', 'image/gif', 'image/webp'].includes(type)) throw new Error('Invalid avatar image type');
  return `data:${type};base64,${Buffer.from(await response.arrayBuffer()).toString('base64')}`;
}
