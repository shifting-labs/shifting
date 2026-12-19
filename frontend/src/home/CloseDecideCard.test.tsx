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
import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import type { WorkItemDto } from '../workitems/contracts';
import { CloseDecideCard, closeVerb } from './CloseDecideCard';

const HOUR_AGO = new Date(Date.now() - 3_600_000).toISOString();
const CLOSING = { rule: { mode: 'ASK', status: null, comment: true, includeUnmerged: false }, source: '#6311', stage: 'READY', detail: 'All linked work is done.', dismissed: false } as const;
const READY: WorkItemDto = {
  id: 'work-1', workspaceId: 'ws1', isEpic: false, title: 'Cache parsed manifests between builds', kind: 'DEVELOP', acceptanceCriteria: '', completionRule: 'MERGED_DELIVERY',
  state: 'DONE', revision: 3, contextLinks: [], history: [], createdAt: '2026-12-10T08:00:00Z', updatedAt: '2026-12-10T09:00:00Z', priority: 'NORMAL', blockedBy: [],
  links: [
    { kind: 'ISSUE', key: 'owner/project#6311', label: '#6311', title: 'Manifests parse twice', state: 'IDLE', status: 'Open', blocked: false, url: null, activity: null, addedAt: null },
    { kind: 'PULL_REQUEST', key: 'owner/project#479', label: '#479', title: 'Cache manifests', state: 'MERGED', status: 'Merged', blocked: false, url: null,
      activity: { text: '#479 merged', at: HOUR_AGO }, addedAt: null },
  ],
  closing: CLOSING,
};

const words = (html: string) => html.replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim();

describe('CloseDecideCard', () => {
  it('names the work, its repository and the merge that finished it, asks to close the issue, and offers Close or Not now', () => {
    const html = renderToStaticMarkup(<CloseDecideCard work={READY} />);
    expect(words(html)).toContain('Cache parsed manifests between builds P owner/project #479 merged 1 hour ago Close issue #6311? Needs you All linked work is done.');
    expect(html).toContain('aria-label="Open the work"');
    expect(html).toMatch(/is-primary[^>]*>.*?Close #6311<\/button>/);
    expect(words(html)).toMatch(/Close #6311 Not now Open$/);
    expect(html).not.toContain('role="alert"');
  });

  it('says a failed close failed, why, and offers Try again', () => {
    const failed = { ...READY, closing: { ...CLOSING, stage: 'FAILED' as const, detail: 'Resource not accessible by personal access token.' } };
    const html = renderToStaticMarkup(<CloseDecideCard work={failed} />);
    expect(words(html)).toContain('Closing issue #6311 failed.');
    expect(html).not.toContain('Needs you');
    expect(html).toMatch(/role="alert">.*Resource not accessible by personal access token\./);
    expect(html).toMatch(/is-primary[^>]*>.*?Try again<\/button>/);
  });

  it('moves a Jira ticket to the rule\'s status', () => {
    const jira = { ...READY, links: [{ ...READY.links[0], kind: 'JIRA' as const, key: 'c:cloud:1', label: 'ENG-412' }],
      closing: { ...CLOSING, source: 'ENG-412', rule: { ...CLOSING.rule, status: 'Closed' } } };
    expect(closeVerb(jira)).toBe('Move ENG-412 to Closed');
    expect(words(renderToStaticMarkup(<CloseDecideCard work={jira} />))).toContain('Move ENG-412 to Closed? Needs you All linked work is done.');
  });
});
