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
import { host } from './webAddress';

const TONES = 6;

/** A space's letter in its own tint, the same in the rail, the toolbar, the New page and Settings. */
export function SpaceTile({ space, spaces }: { space: BrowserSpace; spaces: BrowserSpace[] }) {
  return <span className="space-tile" data-tone={Math.max(0, spaces.findIndex(other => other.id === space.id)) % TONES} aria-hidden="true">
    {[...space.name][0]?.toUpperCase() ?? '?'}
  </span>;
}

/** A site with no icon of its own: its first letter, tinted by its name, so two such sites rarely look alike. */
function SiteTile({ url }: { url: string }) {
  const name = host(url, true);
  const tone = [...name].reduce((hash, char) => (hash * 31 + char.charCodeAt(0)) >>> 0, 0) % TONES;
  return <span className="space-tile" data-tone={tone}>{[...name][0]?.toUpperCase()}</span>;
}

/**
 * Whether an icon is nearly all white, as a site's dark-mode icon often is, so it needs a dark tile to show on a light column.
 * A second, CORS load reads the pixels; a site that refuses it keeps its icon as it is.
 */
function checkLight(src: string, onLight: () => void) {
  const probe = new Image();
  probe.crossOrigin = 'anonymous';
  probe.referrerPolicy = 'no-referrer';
  probe.onload = () => {
    try {
      const canvas = document.createElement('canvas');
      canvas.width = canvas.height = 16;
      const context = canvas.getContext('2d');
      if (context === null) return;
      context.drawImage(probe, 0, 0, 16, 16);
      const pixels = context.getImageData(0, 0, 16, 16).data;
      let shown = 0;
      let light = 0;
      for (let index = 0; index < pixels.length; index += 4) {
        if (pixels[index + 3] < 128) continue;
        shown++;
        if (pixels[index] > 225 && pixels[index + 1] > 225 && pixels[index + 2] > 225) light++;
      }
      if (shown > 0 && light / shown > 0.8) onLight();
    }
    catch { /* a canvas the site's icon tainted can't be read */ }
  };
  probe.src = src;
}

export function PageIcon({ tab }: { tab: { favicon: string | null; url?: string; loading?: boolean; history?: boolean; bookmarks?: boolean } }) {
  const [failedUrl, setFailedUrl] = useState<string | null>(null);
  const [lightUrl, setLightUrl] = useState<string | null>(null);
  return (
    <span className="browser-rail__icon" aria-hidden="true">
      {tab.history ? <History size={16} /> : tab.bookmarks ? <Bookmark size={16} /> : tab.favicon && tab.favicon !== failedUrl
        ? <img src={tab.favicon} alt="" referrerPolicy="no-referrer" className={tab.favicon === lightUrl ? 'is-light' : undefined}
          onLoad={() => { const src = tab.favicon; if (src !== null) checkLight(src, () => setLightUrl(src)); }} onError={() => setFailedUrl(tab.favicon)} />
        : tab.url && /^https?:/.test(tab.url) ? <SiteTile url={tab.url} /> : <Globe size={16} />}
      {tab.loading && <span className="browser-rail__loading" />}
    </span>
  );
}
