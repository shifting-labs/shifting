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
import { EyeOff } from 'lucide-react';
import { AddToGroup, GroupCards, type BrowserGroup } from './BrowserGroup';
import { PageIcon, SpaceTile } from './BrowserTiles';
import { CardAge, ItemRow } from './cards/Card';
import WebChoices from './WebChoices';
import type { BrowserSpace, RecentWebPage } from './types';

const SHOWN = 8;
const RECENT_MS = 3 * 86_400_000;

/** Each page once, from the last three days of history. */
function lastThreeDays(history: RecentWebPage[], now = Date.now()): RecentWebPage[] {
  const seen = new Set<string>();
  return history.filter(page => {
    const key = `${page.spaceId} ${page.url}`;
    if (Date.parse(page.visitedAt) <= now - RECENT_MS || seen.has(key)) return false;
    seen.add(key);
    return true;
  });
}

/** Before its first address, a New page picks the space whose sign-ins it uses. */
function SpacePicker({ tabId, spaceId, spaces, run }: { tabId: string; spaceId: string; spaces: BrowserSpace[]; run: (action: Promise<void>) => void }) {
  if (spaces.length < 2) return null;
  return <WebChoices label="Open in" value={spaceId} onChange={space => run(window.bridge.setInAppBrowserTabSpace(tabId, space))}
    options={spaces.map(space => ({ value: space.id, label: <><SpaceTile space={space} spaces={spaces} />{space.name}</> }))} />;
}

/**
 * A new page offers your groups, then the pages opened lately; choosing one shows its open page, or opens it in place of
 * the new one, and any of them can go into a group.
 */
export default function NewWebPage({ tabId, spaceId, spaces, groups = [], onOpenGroup = () => {}, run, privately = false }: {
  tabId: string;
  spaceId: string;
  spaces: BrowserSpace[];
  groups?: BrowserGroup[];
  onOpenGroup?: (id: string) => void;
  run: (action: Promise<void>) => void;
  /** A new private page says what it keeps instead of listing History. */
  privately?: boolean;
}) {
  const [pages, setPages] = useState<RecentWebPage[] | null>(null);
  const [all, setAll] = useState(false);

  useEffect(() => {
    if (privately) return;
    let current = true;
    window.bridge.getRecentWebPages().catch((): RecentWebPage[] => []).then(next => { if (current) setPages(lastThreeDays(next)); });
    return () => { current = false; };
  }, [privately]);

  // A New page in a group opens a page from history in place, with the group's sign-ins, to be added to it.
  const grouped = groups.some(group => group.space.id === spaceId);
  // Elsewhere, a page from history opens in the space it was visited in, where its sign-in is.
  async function open(page: RecentWebPage) {
    if (grouped) return window.bridge.inAppNavigate(tabId, page.url);
    await window.bridge.openInAppBrowser(page.url, page.spaceId);
    await window.bridge.closeInAppBrowserTab(tabId);
  }

  if (privately) {
    return <div className="inapp-browser__start">
      <EyeOff size={30} aria-hidden="true" /><h1>Private page</h1>
      <p>Pages you open here keep no history, and their cookies, sign-ins and site data go when you close the last private page.
        Bookmarks you make and files you download stay.</p>
      <p>Sites, your network and your internet provider can still see what you visit.</p>
    </div>;
  }
  const picker = grouped ? null : <SpacePicker tabId={tabId} spaceId={spaceId} spaces={spaces} run={run} />;
  if (pages === null) return null;
  // A page put in a group opens there, so this new page has done its job.
  const added = (action: Promise<void>) => run(action.then(() => window.bridge.closeInAppBrowserTab(tabId)));
  return (
    <div className="web-recent">
      <div className="web-recent__content">
        {!grouped && <GroupCards groups={groups} onOpen={onOpenGroup} />}
        {pages.length === 0 ? <div className="web-recent__empty"><p>Search Google or enter a web address above.</p>{picker}</div> : <section aria-labelledby="web-recent-title">
          <div className="web-recent__head">
            <h1 id="web-recent-title">Last 3 days</h1>
            {picker}
            <Button variant="ghost" size="sm" type="button" className="sh-button sh-button--ghost" onClick={() => run(window.bridge.openInAppHistory())}>All history</Button>
            <Button variant="ghost" size="sm" type="button" className="sh-button sh-button--ghost" title="Forget the pages of the last 3 days"
              onClick={() => run(window.bridge.clearRecentWebPages({ since: new Date(Date.now() - RECENT_MS).toISOString(), spaceId: null }).then(() => setPages([])))}>Clear</Button>
          </div>
          <div className="item-list" role="list">
            {(all ? pages : pages.slice(0, SHOWN)).map(page => {
              const host = new URL(page.url).host.replace(/^www\./, '');
              const title = page.title || page.url;
              const pageSpace = spaces.length > 1 ? spaces.find(space => space.id === page.spaceId) : undefined;
              return <div role="listitem" key={`${page.spaceId} ${page.url}`}>
                <ItemRow label={`${title}, ${host}`} onOpen={() => run(open(page))} icon={<PageIcon tab={page} />}
                  title={title} meta={<span className="web-recent__host" title={page.url}>{host}</span>} marks={pageSpace && <SpaceTile space={pageSpace} spaces={spaces} />}
                  age={<span className="web-recent__end"><AddToGroup page={page} groups={groups} onAdded={added} /><CardAge at={page.visitedAt} /></span>} />
              </div>;
            })}
          </div>
          {pages.length > SHOWN && <Button variant="ghost" size="sm" type="button" className="sh-button sh-button--ghost web-recent__more" aria-expanded={all} onClick={() => setAll(!all)}>
            {all ? 'Show less' : `Show ${pages.length - SHOWN} more`}
          </Button>}
        </section>}
      </div>
    </div>
  );
}
