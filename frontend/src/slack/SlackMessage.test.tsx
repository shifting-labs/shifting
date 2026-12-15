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
import { expect, it } from 'vitest';
import { SlackMessage, emoji, slackStructure } from './SlackMessage';

const text = (value: string, style?: Record<string, boolean>) => ({ type: 'text', text: value, ...(style ? { style } : {}) });
const RICH = JSON.stringify({ blocks: [{ type: 'rich_text', elements: [
  { type: 'rich_text_section', elements: [text('Build '), text('failed', { bold: true }), text(' on '), { type: 'link', url: 'https://ci.example.com/1', text: 'run 1' },
    text(', '), { type: 'user', user_id: 'U1' }, text(' and '), { type: 'usergroup', usergroup_id: 'S1' }, text(' '), { type: 'emoji', name: 'eyes', unicode: '1f440' },
    text(' '), { type: 'emoji', name: 'shipit' }] },
  { type: 'rich_text_list', style: 'ordered', elements: [{ type: 'rich_text_section', elements: [text('retry')] }, { type: 'rich_text_section', elements: [text('pin', { code: true })] }] },
  { type: 'rich_text_quote', elements: [text('flaky since Monday')] },
  { type: 'rich_text_preformatted', elements: [text('ERROR 403\nat Hive')] },
] }] });

it('reads Slack\'s structure and emoji, and leaves what isn\'t Slack\'s alone', () => {
  expect(slackStructure(null)).toBeNull();
  expect(slackStructure('not json')).toBeNull();
  expect(slackStructure('[1]')).toBeNull();
  expect(slackStructure('{"files":[]}')).toEqual({ files: [] });
  expect([emoji('eyes', '1f440'), emoji('tech', '1f468-200d-1f4bb'), emoji('shipit', undefined), emoji('x', 'zz')]).toEqual(['👀', '👨‍💻', ':shipit:', ':x:']);
});

it('lays a message out as Slack does: styles, links, mentions by name, lists, quotes and code', () => {
  const html = renderToStaticMarkup(<SlackMessage text="Build failed" blocks={RICH} names={{ U1: 'Ada', S1: 'release-crew' }} />);
  expect(html).toContain('<strong>failed</strong>');
  expect(html).toContain('<a href="https://ci.example.com/1" target="_blank" rel="noreferrer">run 1</a>');
  expect(html).toContain('@Ada');
  expect(html).toContain('@release-crew');
  expect(html).toContain('👀');
  expect(html).toContain(':shipit:');
  expect(html).toMatch(/<ol start="1"[^>]*><li><span>retry<\/span><\/li><li><span><code>pin<\/code><\/span><\/li><\/ol>/);
  expect(html).toContain('<blockquote><span>flaky since Monday</span></blockquote>');
  expect(html).toContain('<pre>ERROR 403\nat Hive</pre>');
});

it('turns a section\'s blank lines into paragraphs and drops the line breaks at its ends, as after a list', () => {
  const after = JSON.stringify({ blocks: [{ type: 'rich_text', elements: [
    { type: 'rich_text_list', style: 'ordered', elements: [{ type: 'rich_text_section', elements: [text('one')] }] },
    { type: 'rich_text_section', elements: [text('\nCould someone look?\n\n  \nHappy to '), { type: 'link', url: 'https://x.example/1', text: 'fix' }, text(' it.\nThanks!\n')] },
  ] }] });
  const html = renderToStaticMarkup(<SlackMessage text="" blocks={after} names={{}} />);
  expect(html).toContain('</ol><p><span>Could someone look?</span></p><p><span>Happy to </span>');
  expect(html).toContain('<span> it.\nThanks!</span></p>');
});

it('shows a forward under its message, a file as a row, and words alone without Slack\'s structure', () => {
  const forward = JSON.stringify({ attachments: [{ is_share: true, author_name: 'Priya', text: 'Deploy at 5' }],
    files: [{ id: 'F1', name: 'notes.pdf', filetype: 'pdf', mimetype: 'application/pdf', permalink: 'https://acme.slack.com/files/F1' }] });
  const html = renderToStaticMarkup(<SlackMessage text="" blocks={forward} names={{}} />);
  expect(html).toContain('Priya');
  expect(html).toContain('Forwarded');
  expect(html).toContain('Deploy at 5');
  expect(html).toContain('href="https://acme.slack.com/files/F1"');
  expect(html).toContain('PDF');
  expect(renderToStaticMarkup(<SlackMessage text="plain *words*" names={{}} />)).toContain('plain words');
});

it('draws emoji alone large, and a link\'s preview as a box named by its site', () => {
  const grin = JSON.stringify({ blocks: [{ type: 'rich_text', elements: [{ type: 'rich_text_section', elements: [{ type: 'emoji', name: 'grin', unicode: '1f601' }, text(' ')] }] }] });
  expect(renderToStaticMarkup(<SlackMessage text=":grin:" blocks={grin} names={{}} />)).toContain('class="slack-text is-jumbo"');
  expect(renderToStaticMarkup(<SlackMessage text="ok" blocks={RICH} names={{}} />)).not.toContain('is-jumbo');
  const preview = JSON.stringify({ attachments: [{ title: 'Apache Example', title_link: 'https://www.example.org/docs', from_url: 'https://www.example.org/docs', text: 'A columnar store.' }] });
  const html = renderToStaticMarkup(<SlackMessage text="see" blocks={preview} names={{}} />);
  expect(html).toContain('class="slack-forward is-link"');
  expect(html).toContain('<span class="slack-cap">example.org</span>');
  expect(html).toContain('A columnar store.');
});
