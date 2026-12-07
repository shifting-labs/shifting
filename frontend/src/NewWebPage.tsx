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
import { Button } from '@shifting/ui/slate';
import { useEffect, useState } from 'react';
import { Globe } from 'lucide-react';
import { PageIcon, SpaceTile } from './BrowserRail';
import { CardAge, ItemRow } from './cards/Card';
import type { BrowserSpace, RecentWebPage } from './types';

const SHOWN = 8;

/** Before its first address, a New page picks the space whose sign-ins it uses. */
function SpacePicker({ tabId, spaceId, spaces, run }: { tabId: string; spaceId: string; spaces: BrowserSpace[]; run: (action: Promise<void>) => void }) {
  if (spaces.length < 2) return null;
  return <div className="web-space-picker" role="group" aria-label="Open in">
    <span className="web-space-picker__label">Open in</span>
    {spaces.map(space => <button key={space.id} type="button" className="web-space-picker__space" aria-pressed={space.id === spaceId}
      onClick={() => run(window.bridge.setInAppBrowserTabSpace(tabId, space.id))}><SpaceTile space={space} spaces={spaces} />{space.name}</button>)}
  </div>;
}

/** A new page offers the pages opened lately; choosing one shows its open page, or opens it in place of the new one. */
export default function NewWebPage({ tabId, spaceId, spaces, run }: {
  tabId: string;
  spaceId: string;
  spaces: BrowserSpace[];
  run: (action: Promise<void>) => void;
}) {
  const [pages, setPages] = useState<RecentWebPage[] | null>(null);
  const [all, setAll] = useState(false);

  useEffect(() => {
    let current = true;
    window.bridge.getRecentWebPages().catch((): RecentWebPage[] => []).then(next => { if (current) setPages(next); });
    return () => { current = false; };
  }, []);

  async function open(url: string) {
    await window.bridge.openInAppBrowser(url, spaceId);
    await window.bridge.closeInAppBrowserTab(tabId);
  }

  const picker = <SpacePicker tabId={tabId} spaceId={spaceId} spaces={spaces} run={run} />;
  if (pages === null) return null;
  if (pages.length === 0) {
    return <div className="inapp-browser__start">
      <Globe size={30} aria-hidden="true" /><h1>New page</h1><p>Search Google or enter a web address above.</p>{picker}
    </div>;
  }
  return (
    <div className="web-recent">
      <section className="web-recent__content" aria-labelledby="web-recent-title">
        <div className="web-recent__head">
          <h1 id="web-recent-title">Last 3 days</h1>
          {picker}
          <Button variant="ghost" size="sm" type="button" className="sh-button sh-button--ghost" title="Forget these pages"
            onClick={() => run(window.bridge.clearRecentWebPages().then(() => setPages([])))}>Clear</Button>
        </div>
        <div className="item-list" role="list">
          {(all ? pages : pages.slice(0, SHOWN)).map(page => {
            const host = new URL(page.url).host.replace(/^www\./, '');
            const title = page.title || page.url;
            return <div role="listitem" key={page.url}>
              <ItemRow label={`${title}, ${host}`} onOpen={() => run(open(page.url))} icon={<PageIcon tab={page} />}
                title={title} meta={<span className="web-recent__host" title={page.url}>{host}</span>} age={<CardAge at={page.visitedAt} />} />
            </div>;
          })}
        </div>
        {pages.length > SHOWN && <Button variant="ghost" size="sm" type="button" className="sh-button sh-button--ghost web-recent__more" aria-expanded={all} onClick={() => setAll(!all)}>
          {all ? 'Show less' : `Show ${pages.length - SHOWN} more`}
        </Button>}
      </section>
    </div>
  );
}
