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
import { Composer, Mention, Message, MessageList, MessageMore, SyncStatus } from './chat';

const words = (html: string) => html.replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim();

it('draws a message under its author and time, the reader named inverted on a highlighted row, a continued one without a head', () => {
  const html = renderToStaticMarkup(<MessageList aria-label="Thread">
    <Message avatar={<span>J</span>} author="jordan" time="08:12"><p>Why did the compaction skip?</p></Message>
    <MessageMore count={2} />
    <Message author="casey" time="18:20" highlighted><p><Mention self>you</Mention> is that from your change? See <Mention channel>ops</Mention></p></Message>
    <Message author="casey" time="18:21" continued><p>Thanks</p></Message>
  </MessageList>);
  expect(words(html)).toBe('J jordan 08:12 Why did the compaction skip? Show 2 earlier replies casey 18:20 @you is that from your change? See #ops 18:21 Thanks');
  expect(html).toContain('<article data-slot="message" data-highlighted="" class="slate-msg">');
  expect(html).toContain('<span data-slot="mention" data-self="" class="slate-mention">@you</span>');
  expect(html).toContain('<article data-slot="message" data-continued="" class="slate-msg">');
  expect(words(renderToStaticMarkup(<MessageMore count={1} />))).toBe('Show 1 earlier reply');
});

it('says where the words go over the field, and keeps Send off while the field is empty', () => {
  const html = (value: string) => renderToStaticMarkup(<Composer value={value} onChange={() => {}} onSend={() => {}} placeholder="Reply in thread"
    destination={<>Replies in <strong>#ops</strong></>} secondary={<button type="button">Polish</button>} />);
  expect(words(html(''))).toBe('Replies in #ops Polish');
  expect(html('')).toMatch(/<button[^>]*aria-label="Send"[^>]*disabled=""/);
  expect(html('on it')).not.toMatch(/<button[^>]*aria-label="Send"[^>]*disabled=""/);
  expect(renderToStaticMarkup(<Composer value="on it" sendDisabled onChange={() => {}} onSend={() => {}} />)).toMatch(/aria-label="Send"[^>]*disabled=""/);
});

it('says when mirrored messages were read, with a refresh only when one is given', () => {
  expect(words(renderToStaticMarkup(<SyncStatus monitoring synced="3 min ago" onRefresh={() => {}} />))).toBe('Monitoring Synced 3 min ago');
  expect(renderToStaticMarkup(<SyncStatus monitoring synced="3 min ago" onRefresh={() => {}} />)).toContain('aria-label="Refresh now"');
  expect(renderToStaticMarkup(<SyncStatus synced="now" />)).not.toContain('Refresh now');
});
