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

/** A map kept on this Mac under `key`: the `max` entries written last, each one `valid` accepts. */
export function keptMap<V>(key: string, max: number, valid: (value: unknown) => value is V) {
  let kept: Map<string, V> | null = null;
  let revision = 0;
  const listeners = new Set<() => void>();
  const parse = (stored: string | null): Map<string, V> => {
    try {
      const entries: unknown = JSON.parse(stored ?? '[]');
      return new Map((Array.isArray(entries) ? entries : []).filter((entry): entry is [string, V] =>
        Array.isArray(entry) && typeof entry[0] === 'string' && valid(entry[1])));
    }
    catch { return new Map(); }
  };
  const all = (): Map<string, V> => {
    if (kept === null) {
      try { kept = parse(window.localStorage.getItem(key)); }
      catch { kept = new Map(); }
    }
    return kept;
  };
  const store = (): void => {
    revision += 1;
    try { window.localStorage.setItem(key, JSON.stringify([...all()])); }
    catch { /* They still hold while the app is open. */ }
    for (const listener of [...listeners]) listener();
  };
  return {
    parse,
    get: (item: string): V | undefined => all().get(item),
    /** Written last, kept longest. */
    set(item: string, value: V): void {
      const map = all();
      map.delete(item);
      map.set(item, value);
      for (const oldest of [...map.keys()].slice(0, Math.max(0, map.size - max))) map.delete(oldest);
      store();
    },
    delete: (item: string): void => { if (all().delete(item)) store(); },
    subscribe(listener: () => void): () => void {
      listeners.add(listener);
      return () => { listeners.delete(listener); };
    },
    revision: (): number => revision,
    reset: (): void => { kept = null; },
  };
}
