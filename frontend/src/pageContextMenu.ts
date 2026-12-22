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
import type { BrowserSpace } from './types';

/** One line of a page's right-click menu: what it says and the action it runs. */
export type MenuEntry = { label: string; action: string; enabled?: boolean; submenu?: MenuEntry[] } | 'separator';

export type ClickedOn = Pick<Electron.ContextMenuParams, 'linkURL' | 'linkText' | 'srcURL' | 'mediaType' | 'selectionText' | 'isEditable'
  | 'misspelledWord' | 'dictionarySuggestions' | 'editFlags'>;

function web(url: string): boolean {
  return /^https?:\/\//i.test(url);
}

function quoted(text: string): string {
  const words = text.trim().replace(/\s+/g, ' ');
  return `“${words.length > 30 ? `${words.slice(0, 30)}…` : words}”`;
}

/** The right-click menu for what was clicked: a link, an image, selected text, a text field, or the page. */
export function contextMenuEntries(clicked: ClickedOn, place: { spaces: BrowserSpace[]; spaceId: string; browsers: { name: string; path: string }[]; private?: boolean }): MenuEntry[] {
  const groups: MenuEntry[][] = [];
  // A private page's own links stay private, and it has no Ask, whose conversation is kept.
  const ask = (entry: MenuEntry): MenuEntry[][] => place.private ? [] : [[entry]];
  if (web(clicked.linkURL)) {
    const others = place.spaces.length > 1 ? place.spaces.filter(space => place.private || space.id !== place.spaceId) : [];
    groups.push([
      { label: 'Open link as new page', action: 'open-link' },
      { label: 'Open link in background', action: 'open-link-background' },
      ...(place.private ? [] : [{ label: 'Open link in a private page', action: 'open-link-private' }]),
      ...others.map(space => ({ label: `Open link in ${space.name}`, action: `open-link-space:${space.id}` })),
    ], [
      { label: 'Copy link', action: 'copy-link' },
      { label: 'Copy link as Markdown', action: 'copy-link-markdown' },
      ...(place.browsers.length > 0 ? [{ label: 'Open link in', action: 'browsers', submenu: place.browsers.map(browser => ({ label: browser.name, action: `open-link-browser:${browser.path}` })) }] : []),
      { label: 'Save link as…', action: 'save-link' },
    ], ...ask({ label: 'Ask about this link', action: 'ask-link' }));
  }
  if (clicked.mediaType === 'image' && web(clicked.srcURL)) {
    groups.push([{ label: 'Copy image', action: 'copy-image' }, { label: 'Save image as…', action: 'save-image' }, { label: 'Copy image address', action: 'copy-image-address' }]);
  }
  if (clicked.isEditable) {
    const spelling = clicked.misspelledWord ? [
      ...clicked.dictionarySuggestions.slice(0, 5).map(word => ({ label: word, action: `spell:${word}` })),
      ...(clicked.dictionarySuggestions.length === 0 ? [{ label: 'No spelling suggestions', action: 'none', enabled: false }] : []),
      { label: 'Add to dictionary', action: 'add-word' },
    ] : [];
    if (spelling.length > 0) groups.push(spelling);
    groups.push([
      { label: 'Cut', action: 'cut', enabled: clicked.editFlags.canCut },
      { label: 'Copy', action: 'copy', enabled: clicked.editFlags.canCopy },
      { label: 'Paste', action: 'paste', enabled: clicked.editFlags.canPaste },
    ]);
  }
  else if (clicked.selectionText.trim()) {
    groups.push([
      { label: 'Copy', action: 'copy' },
      { label: `Search Google for ${quoted(clicked.selectionText)}`, action: 'search' },
      { label: `Look up ${quoted(clicked.selectionText)}`, action: 'look-up' },
    ], ...ask({ label: 'Ask about this', action: 'ask' }));
  }
  if (groups.length === 0) {
    groups.push([{ label: 'Back', action: 'back' }, { label: 'Forward', action: 'forward' }, { label: 'Reload', action: 'reload' }],
      [{ label: 'Attach picture to a task…', action: 'attach-picture' }, { label: 'Attach page text to a task', action: 'attach-text' }],
      [{ label: 'Print…', action: 'print' }]);
  }
  groups.push([{ label: 'Inspect', action: 'inspect' }]);
  return groups.flatMap((group, index) => index === 0 ? group : ['separator' as const, ...group]);
}
