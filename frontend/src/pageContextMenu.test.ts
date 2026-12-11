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
import { expect, it } from 'vitest';
import { contextMenuEntries, type ClickedOn } from './pageContextMenu';

const nothing: ClickedOn = {
  linkURL: '', linkText: '', srcURL: '', mediaType: 'none', selectionText: '', isEditable: false, misspelledWord: '', dictionarySuggestions: [],
  editFlags: { canUndo: false, canRedo: false, canCut: false, canCopy: false, canPaste: false, canDelete: false, canSelectAll: false, canEditRichly: false },
};
const place = { spaces: [{ id: 'default', name: 'Work' }, { id: 'personal', name: 'Personal' }], spaceId: 'default', browsers: [{ name: 'Chrome', path: '/Applications/Google Chrome.app' }] };
const labels = (on: Partial<ClickedOn>, where = place) => contextMenuEntries({ ...nothing, ...on }, where).map(entry => entry === 'separator' ? '—' : entry.label);

it('offers a link\'s actions, with the other space and the other browsers', () => {
  expect(labels({ linkURL: 'https://example.com/a', linkText: 'A' })).toEqual([
    'Open link as new page', 'Open link in background', 'Open link in a private page', 'Open link in Personal', '—', 'Copy link', 'Copy link as Markdown',
    'Open link in', 'Save link as…', '—', 'Ask about this link', '—', 'Inspect',
  ]);
  expect(labels({ linkURL: 'javascript:alert(1)' })).toEqual(['Back', 'Forward', 'Reload', '—', 'Attach picture to a task…', 'Attach page text to a task', '—', 'Print…', '—', 'Inspect']);
});

it('offers an image\'s actions beside its link, and selected text\'s', () => {
  expect(labels({ linkURL: 'https://example.com/', mediaType: 'image', srcURL: 'https://example.com/a.png' }, { ...place, spaces: [place.spaces[0]], browsers: [] }))
    .toEqual(['Open link as new page', 'Open link in background', 'Open link in a private page', '—', 'Copy link', 'Copy link as Markdown', 'Save link as…', '—', 'Ask about this link', '—',
      'Copy image', 'Save image as…', 'Copy image address', '—', 'Inspect']);
  expect(labels({ selectionText: '  release   notes for the next version of the app  ' })).toEqual([
    'Copy', 'Search Google for “release notes for the next ver…”', 'Look up “release notes for the next ver…”', '—', 'Ask about this', '—', 'Inspect',
  ]);
});

it('offers spelling fixes and editing in a text field', () => {
  const field = { isEditable: true, misspelledWord: 'teh', dictionarySuggestions: ['the', 'tech'], editFlags: { ...nothing.editFlags, canPaste: true } };
  const entries = contextMenuEntries({ ...nothing, ...field }, place);
  expect(entries.map(entry => entry === 'separator' ? '—' : [entry.label, entry.enabled ?? true])).toEqual([
    ['the', true], ['tech', true], ['Add to dictionary', true], '—', ['Cut', false], ['Copy', false], ['Paste', true], '—', ['Inspect', true],
  ]);
  expect(labels({ isEditable: true, misspelledWord: 'qwzx' })[0]).toBe('No spelling suggestions');
});

it('keeps a private page\'s links private, offers every space, and leaves Ask out', () => {
  const inPrivate = { ...place, private: true };
  expect(labels({ linkURL: 'https://example.com/a', linkText: 'A' }, inPrivate)).toEqual([
    'Open link as new page', 'Open link in background', 'Open link in Work', 'Open link in Personal', '—', 'Copy link', 'Copy link as Markdown',
    'Open link in', 'Save link as…', '—', 'Inspect',
  ]);
  expect(labels({ selectionText: 'notes' }, inPrivate)).toEqual(['Copy', 'Search Google for “notes”', 'Look up “notes”', '—', 'Inspect']);
});
