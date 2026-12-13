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
import { useState } from 'react';
import { Bookmark, Globe, History } from 'lucide-react';
import type { BrowserSpace } from './types';

const TONES = 6;

/** A space's letter in its own tint, the same in the rail, the toolbar, the New page and Settings. */
export function SpaceTile({ space, spaces }: { space: BrowserSpace; spaces: BrowserSpace[] }) {
  return <span className="space-tile" data-tone={Math.max(0, spaces.findIndex(other => other.id === space.id)) % TONES} aria-hidden="true">
    {[...space.name][0]?.toUpperCase() ?? '?'}
  </span>;
}

export function PageIcon({ tab }: { tab: { favicon: string | null; loading?: boolean; history?: boolean; bookmarks?: boolean } }) {
  const [failedUrl, setFailedUrl] = useState<string | null>(null);
  return (
    <span className="browser-rail__icon" aria-hidden="true">
      {tab.history ? <History size={16} /> : tab.bookmarks ? <Bookmark size={16} /> : tab.favicon && tab.favicon !== failedUrl
        ? <img src={tab.favicon} alt="" referrerPolicy="no-referrer" onError={() => setFailedUrl(tab.favicon)} />
        : <Globe size={16} />}
      {tab.loading && <span className="browser-rail__loading" />}
    </span>
  );
}
