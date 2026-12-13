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
import ClearBrowsingData from '../ClearBrowsingData';
import { ImportChrome } from '../WebBookmarks';
import type { BrowserSpace } from '../types';
import { SettingsCard, SettingsRow } from './primitives';

/** Settings → Browser → History and data. */
export function HistoryDataCard() {
  const [spaces, setSpaces] = useState<BrowserSpace[]>([]);
  const [clearing, setClearing] = useState(false);
  const [cleared, setCleared] = useState(false);
  const [bookmarks, setBookmarks] = useState<number | null>(null);
  const [importing, setImporting] = useState(false);
  const [imported, setImported] = useState<string | null>(null);
  const countBookmarks = () => window.bridge.listBookmarks().then(list => setBookmarks(list.items.filter(item => item.kind === 'page').length), () => {});
  useEffect(() => {
    let current = true;
    void window.bridge.getInAppBrowserState().then(state => { if (current) setSpaces(state.spaces.filter(space => !space.group)); }, () => {});
    void window.bridge.listBookmarks().then(list => { if (current) setBookmarks(list.items.filter(item => item.kind === 'page').length); }, () => {});
    return () => { current = false; };
  }, []);
  return <>
    <div className="setw-section"><span className="setw-section-title">History and data</span></div>
    <SettingsCard>
      <SettingsRow title="History" subtitle="Kept for 30 days on this Mac. Sign-in pages are never kept.">
        <Button variant="outline" type="button" className="setw-btn" onClick={() => { void window.bridge.openInAppHistory(); }}>Open history</Button>
      </SettingsRow>
      <SettingsRow title="Bookmarks" subtitle={[imported, bookmarks === null ? 'Shared by every space.'
        : `${bookmarks === 1 ? '1 bookmark' : `${bookmarks} bookmarks`}, shared by every space.`].filter(Boolean).join(' ')}>
        <Button variant="outline" type="button" className="setw-btn" onClick={() => setImporting(true)}>Import from Chrome…</Button>
        <Button variant="outline" type="button" className="setw-btn" onClick={() => { void window.bridge.openInAppBookmarks(); }}>Open bookmarks</Button>
      </SettingsRow>
      <SettingsRow title="Clear browsing data" subtitle={cleared ? 'Cleared.' : 'History, site data and sign-ins, cached files.'}>
        <Button variant="outline" type="button" className="setw-btn" onClick={() => { setCleared(false); setClearing(true); }}>Clear…</Button>
      </SettingsRow>
    </SettingsCard>
    {importing && <ImportChrome onCancel={() => setImporting(false)} onDone={note => { setImporting(false); setImported(note); void countBookmarks(); }} />}
    {clearing && <ClearBrowsingData spaces={spaces} onCancel={() => setClearing(false)} onDone={() => { setClearing(false); setCleared(true); }} />}
  </>;
}
