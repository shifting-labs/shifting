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
import type { SlackCardDto, SlackThreadDto } from '../types';
import { SlackDecideCard, polishAsk, slackKind, slackReplies, slackVerdict, slackWhere } from './SlackDecideCard';

const NOW = Date.parse('2026-12-08T10:42:00Z');
const post = (ts: string, authorId: string, authorName: string, text: string, sentAt: string) =>
  ({ ts, authorId, authorName, text, permalink: `https://example.slack.com/archives/C0REL/p${ts.replace('.', '')}`, sentAt });
const MENTION: SlackCardDto = {
  key: 'slack:C0REL:1796720000.000100', serverId: 'slack-1', channelId: 'C0REL', channelName: '#release', threadTs: '1796720000.000100', kind: 'MENTION', yours: false, group: null, handoff: null,
  posts: [post('1796720000.000100', 'U0PRIYA', 'Priya Natarajan-Whitfield', '<@U0SAM|sam> can you confirm the fix made the `4.12` cut?', '2026-12-08T10:00:00Z')],
};
const DM: SlackCardDto = {
  key: 'slack:D0PRIYA:1796720000.000100', serverId: 'slack-1', channelId: 'D0PRIYA', channelName: 'DM', threadTs: '1796720000.000100', kind: 'DM', yours: false, group: null, handoff: null,
  posts: [post('1796720000.000100', 'U0PRIYA', 'Priya Shah', 'are you around after standup?', '2026-12-08T10:38:00Z'),
    post('1796720030.000100', 'U0PRIYA', 'Priya Shah', 'want to walk through the rollback plan', '2026-12-08T10:40:00Z')],
};

describe('Slack card words', () => {
  it('names why a card is here and where its messages are', () => {
    expect(slackKind(MENTION).label).toBe('Mentioned you');
    expect(slackKind({ ...MENTION, kind: 'GROUP', group: '@platform-team' }).label).toBe('@platform-team');
    expect(slackKind(DM).label).toBe('DM');
    expect(slackWhere(MENTION)).toBe('#release');
    expect(slackWhere(DM)).toBe('Priya Shah');
  });

  it('reads the first words as the queue line, mentions by name', () => {
    expect(slackVerdict(MENTION)).toBe('Priya Natarajan-Whitfield: @sam can you confirm the fix made the `4.12` cut?');
    const named = { ...MENTION.posts[0], text: '<@U0SAM>  please look', blocks: JSON.stringify({ names: { U0SAM: 'sam.lee' } }) };
    expect(slackVerdict({ ...MENTION, posts: [named] })).toBe('Priya Natarajan-Whitfield: @sam.lee  please look');
    const team = { ...MENTION.posts[0], text: '<!subteam^S0ONCALL>  pager went off' };
    expect(slackVerdict({ ...MENTION, kind: 'GROUP', group: '@oncall', posts: [team] })).toBe('Priya Natarajan-Whitfield: @oncall  pager went off');
  });

  it('folds only the replies the card does not show', () => {
    const thread: SlackThreadDto = { channelId: 'C0REL', posts: [
      { ts: '1796720000.000100', authorId: 'U0PRIYA', authorName: 'Priya', text: 'can you confirm?' },
      { ts: '1796720100.000100', authorId: 'U0ALEX', authorName: 'Alex', text: 'merged this morning' },
    ] };
    expect(slackReplies(MENTION, thread).map(reply => reply.ts)).toEqual(['1796720100.000100']);
    expect(slackReplies(MENTION, null)).toEqual([]);
  });
});

describe('polishAsk', () => {
  it('reads a short last line as how to polish', () => {
    expect(polishAsk('yes its in, merged this morning\nmore formal')).toBe('more formal');
    expect(polishAsk('yes its in, merged this morning.')).toBeNull();
    expect(polishAsk('first line\nThe docs change can follow next week.')).toBeNull();
  });
});

describe('SlackDecideCard', () => {
  it('shows the messages in their senders words with Done and Later, and no bold', () => {
    const html = renderToStaticMarkup(<SlackDecideCard card={MENTION} now={NOW} hold={() => {}} more={() => null} />);
    expect(html).toContain('Mentioned you');
    expect(html).toContain('#release');
    expect(html).toContain('<span class="slack-men">@sam</span>');
    expect(html).toContain('<code>4.12</code>');
    expect(html).toContain('>42m<');
    expect(html).toContain('Done');
    expect(html).toContain('Later');
    expect(html).not.toMatch(/<(b|strong)>/);
    expect(html).toContain('placeholder="Reply in thread, or type @Assistant to hand it off"');
    expect(html).toMatch(/<button[^>]*disabled=""[^>]*>.*?Send<\/button>/);
    expect(html).toContain('Slack adds “Sent using Claude”');
    // With nothing typed, Polish drafts a reply from the thread.
    expect(html).toMatch(/<button(?![^>]*disabled="")[^>]*title="Drafts a reply from the thread[^"]*"[^>]*>.*?Draft a reply<\/button>/);
  });

  it('says nothing of "Sent using" on a Slack group\'s card, which posts as the user', () => {
    const html = renderToStaticMarkup(<SlackDecideCard card={{ ...MENTION, serverId: 'T0ACME' }} now={NOW} hold={() => {}} more={() => null} />);
    expect(html).not.toContain('Sent using');
  });

  it('folds a catch-up\'s messages under its summary and messages the channel', () => {
    const catchUp: SlackCardDto = { ...MENTION, key: 'slack:C0REL:catchup', kind: 'CATCHUP' };
    const html = renderToStaticMarkup(<SlackDecideCard card={catchUp} now={NOW} hold={() => {}} more={() => null} />);
    expect(html).toContain('Catch-up');
    expect(html).toContain('Summarizing');
    expect(html).toContain('placeholder="Message #release, or type @Assistant to hand it off"');
    expect(html).not.toContain('<span class="slack-men">@sam</span>');
  });

  it('names the reply box after the people in a DM and shows why a send failed', () => {
    const html = renderToStaticMarkup(<SlackDecideCard card={DM} now={NOW} hold={() => {}} more={() => null} failed="Slack did not confirm the reply." />);
    expect(html).toContain('placeholder="Reply to Priya Shah, or type @Assistant to hand it off"');
    expect(html).toContain('Slack did not confirm the reply.');
  });

  it('keeps one sender\'s DM lines together and times each', () => {
    const html = renderToStaticMarkup(<SlackDecideCard card={DM} now={NOW} hold={() => {}} more={() => null} />);
    expect(html.match(/class="slack-ava"/g)).toHaveLength(1);
    expect(html).toContain('slack-post is-more');
    expect(html).toContain('>4m<');
  });
});
