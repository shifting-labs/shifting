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
import { Composer, ConversationItem, Mention, Message, MessageAction, MessageActions, MessageDivider, MessageList, MessageMore, Reaction, Reactions, SyncStatus } from './chat';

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

it('says where the words go over the line for them', () => {
  const html = renderToStaticMarkup(<Composer value="" onChange={() => {}} onSend={() => {}} placeholder="Reply in thread" destination={<>Replies in <b>#ops</b></>} />);
  expect(words(html)).toBe('Replies in #ops');
  expect(html.indexOf('agt-compose__to')).toBeLessThan(html.indexOf('<textarea'));
  expect(renderToStaticMarkup(<Composer value="on it" onChange={() => {}} onSend={() => {}} />)).not.toContain('agt-compose__to');
});

it('says when mirrored messages were read, with a refresh only when one is given', () => {
  expect(words(renderToStaticMarkup(<SyncStatus monitoring synced="3 min ago" onRefresh={() => {}} />))).toBe('Monitoring Synced 3 min ago');
  expect(renderToStaticMarkup(<SyncStatus monitoring synced="3 min ago" onRefresh={() => {}} />)).toContain('aria-label="Refresh now"');
  expect(renderToStaticMarkup(<SyncStatus synced="now" />)).not.toContain('Refresh now');
});

it('draws a conversation in a list, and a message of the reader’s that didn’t go', () => {
  const item = renderToStaticMarkup(<ConversationItem href="#/chats/1003" avatar={<i />} name="sam-example" preview="You: Thanks" time="09:41" unread={2} muted active />);
  expect(words(item)).toBe('sam-example 09:41 You: Thanks 2');
  expect(item).toContain('aria-current="page"');
  expect(item).toContain('aria-label="2 unread"');
  expect(item).toContain('aria-label="Muted"');
  expect(renderToStaticMarkup(<ConversationItem avatar={<i />} name="sam-example" />)).not.toMatch(/data-unread|aria-current/);
  expect(renderToStaticMarkup(<ConversationItem avatar={<i />} name="sam-example" unread={2002} />)).toContain('aria-label="2002 unread">99+<');
  const log = renderToStaticMarkup(<MessageList>
    <MessageDivider tone="new">New</MessageDivider>
    <Message author="casey" time="18:20" edited status="failed" failure={<button type="button">Try again</button>}
      actions={<MessageActions><MessageAction icon={<i />} label="Reply" /></MessageActions>}
      reactions={<Reactions><Reaction emoji="👍" count={1} active label="you" /></Reactions>}><p>On it</p></Message>
  </MessageList>);
  expect(words(log)).toBe('New casey 18:20 (edited) On it Not sent. Try again 👍 1');
  expect(log).toContain('aria-pressed="true"');
  expect(log).toContain('aria-label="👍, 1 reaction"');
});
