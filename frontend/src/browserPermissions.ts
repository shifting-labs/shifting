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
import fs from 'node:fs';
import { writePrivateJson } from './privateFile';
import type { PermissionChoice, SitePermission, SiteSettings } from './types';

export const ASKED: readonly SitePermission[] = ['notifications', 'geolocation'];

type Saved = Record<string, Partial<Record<SitePermission, 'allow' | 'block'>>>;

/** The origin a permission belongs to: scheme, host and port. */
export function originOf(url: unknown): string | null {
  try {
    const { protocol, origin } = new URL(String(url));
    return protocol === 'https:' || protocol === 'http:' ? origin : null;
  }
  catch { return null; }
}

/** Each site's answer to notifications and location, shared by every space. */
export class BrowserPermissions {
  private saved: Saved | null = null;

  constructor(private readonly file: () => string) {}

  get(origin: string): Record<SitePermission, PermissionChoice> {
    const site = this.read()[origin] ?? {};
    return { notifications: site.notifications ?? 'ask', geolocation: site.geolocation ?? 'ask' };
  }

  set(origin: unknown, permission: unknown, choice: unknown): void {
    const site = originOf(origin);
    if (site === null || !ASKED.includes(permission as SitePermission) || !['ask', 'allow', 'block'].includes(String(choice))) throw new Error('Invalid site permission.');
    const { [permission as SitePermission]: _, ...others } = this.read()[site] ?? {};
    const next = choice === 'ask' ? others : { ...others, [permission as SitePermission]: choice as 'allow' | 'block' };
    const { [site]: __, ...sites } = this.read();
    this.write(Object.keys(next).length === 0 ? sites : { ...sites, [site]: next });
  }

  list(): SiteSettings[] {
    return Object.keys(this.read()).sort().map(origin => ({ origin, ...this.get(origin), zoom: null }));
  }

  reset(origin: string): void {
    const { [origin]: _, ...sites } = this.read();
    this.write(sites);
  }

  private read(): Saved {
    if (this.saved) return this.saved;
    try {
      const value = JSON.parse(fs.readFileSync(this.file(), 'utf8')) as Record<string, unknown>;
      this.saved = Object.fromEntries(Object.entries(value).flatMap(([origin, site]) => {
        if (originOf(origin) !== origin || !site || typeof site !== 'object') return [];
        const answers = Object.fromEntries(Object.entries(site).filter(([permission, choice]) => ASKED.includes(permission as SitePermission) && (choice === 'allow' || choice === 'block')));
        return [[origin, answers]];
      }));
    }
    catch (error) {
      if ((error as NodeJS.ErrnoException).code !== 'ENOENT') console.warn('Unable to read site permissions', error);
      this.saved = {};
    }
    return this.saved;
  }

  private write(next: Saved): void {
    writePrivateJson(this.file(), next);
    this.saved = next;
  }
}
