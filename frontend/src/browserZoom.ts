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
import { PrivateJsonFile } from './privateFile';
import { ZOOM_STEPS } from './zoomSteps';

type Saved = { default: number; sites: Record<string, number> };

function step(value: unknown): number | null {
  return typeof value === 'number' && ZOOM_STEPS.includes(value) ? value : null;
}

/** The next zoom level in or out from the current one; reset goes back to the default. */
export function nextZoom(current: number, direction: 'in' | 'out'): number {
  const steps = direction === 'in' ? ZOOM_STEPS : [...ZOOM_STEPS].reverse();
  return steps.find(level => direction === 'in' ? level > current + 0.001 : level < current - 0.001) ?? steps.at(-1) ?? 1;
}

function siteOf(url: string): string | null {
  try { return /^https?:$/.test(new URL(url).protocol) ? new URL(url).host : null; }
  catch { return null; }
}

function savedZoom(value: Record<string, unknown>): Saved {
  const sites = value.sites && typeof value.sites === 'object' ? value.sites as Record<string, unknown> : {};
  return {
    default: step(value.default) ?? 1,
    sites: Object.fromEntries(Object.entries(sites).flatMap(([site, level]) => step(level) === null ? [] : [[site, level as number]])),
  };
}

/** Each site's zoom, shared by every space, and the default for sites without one. */
export class BrowserZoom {
  private readonly saved: PrivateJsonFile<Saved>;

  constructor(file: () => string) {
    this.saved = new PrivateJsonFile(file, 'page zoom', savedZoom);
  }

  defaultZoom(): number {
    return this.saved.read().default;
  }

  setDefault(value: unknown): void {
    const level = step(value);
    if (level === null) throw new Error('Pick one of the zoom levels.');
    this.saved.write({ ...this.saved.read(), default: level });
  }

  forSite(url: string): number {
    const site = siteOf(url);
    return (site !== null ? this.saved.read().sites[site] : undefined) ?? this.saved.read().default;
  }

  /** Keeps a site's zoom, or forgets it when it matches the default. */
  setSite(url: string, level: number): void {
    const site = siteOf(url);
    if (site === null || step(level) === null) return;
    const { [site]: _, ...others } = this.saved.read().sites;
    try { this.saved.write({ ...this.saved.read(), sites: level === this.saved.read().default ? others : { ...others, [site]: level } }); }
    catch (error) { console.warn('Unable to save page zoom', error); }
  }

  /** Each site with a zoom of its own, by host. */
  sites(): Record<string, number> {
    return { ...this.saved.read().sites };
  }

  forget(host: string): void {
    const { [host]: _, ...others } = this.saved.read().sites;
    this.saved.write({ ...this.saved.read(), sites: others });
  }
}
