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
import { describe, expect, it } from 'vitest';
import { parseSlackCards, parseSlackGroupSettings, slackGroupChange, parseSlackPolished, parseSlackView, slackAgentChoice, slackCard, slackId, slackReply, slackSend, slackTeam,
  slackTs } from './slackContracts';

describe('parseSlackView', () => {
  it('reads each Slack workspace, signed out or with a known profile', () => {
    expect(parseSlackView({ laneId: 'claude', laneLabel: 'Claude', claude: true, workspaces: [] }))
      .toEqual({ laneId: 'claude', laneLabel: 'Claude', claude: true, workspaces: [] });
    const messages = { laneId: 'claude-account-work', label: 'Claude · Work', model: 'haiku', modelLabel: 'Haiku', explicit: false, claude: true };
    const own = { laneId: 'claude', label: 'Claude', model: 'sonnet', modelLabel: 'Sonnet', explicit: true, claude: true };
    expect(parseSlackView({ laneId: 'claude-account-work', laneLabel: 'Claude · Work', claude: true, workspaces: [
      { serverId: 'slack-1', profile: { userId: 'U0DEMO7', name: 'Sam Rivera', workspace: 'Platform Co' }, agent: messages, codex: false },
      { serverId: 'codex-slack-1', profile: null, agent: own, codex: true },
    ] }).workspaces).toEqual([
      { serverId: 'slack-1', profile: { userId: 'U0DEMO7', name: 'Sam Rivera', workspace: 'Platform Co' }, agent: messages, codex: false },
      { serverId: 'codex-slack-1', profile: null, agent: own, codex: true },
    ]);
  });

  it('passes a workspace agent choice through, or none for the Messages model', () => {
    expect(slackAgentChoice({ configId: 'claude-account-work', model: 'sonnet' })).toEqual({ configId: 'claude-account-work', model: 'sonnet' });
    expect(slackAgentChoice(null)).toBeNull();
    expect(() => slackAgentChoice({ configId: '../x', model: 'sonnet' })).toThrow();
  });

  it('refuses what the backend would never send', () => {
    expect(() => parseSlackView({ laneId: 'claude', laneLabel: 'Claude', claude: true, workspaces: [{ serverId: '../x', profile: null }] })).toThrow();
    expect(() => parseSlackView({ laneId: 'claude', laneLabel: 'Claude', claude: 'yes', workspaces: [] })).toThrow();
    expect(() => parseSlackView({ laneId: 'claude', laneLabel: 'Claude', claude: true })).toThrow();
  });
});

describe('Slack group settings', () => {
  const view = { workspace: { team: 'T1', name: 'Acme', url: 'https://acme.slack.com/', userId: 'U1', live: false, mentions: [{ id: 'S1', handle: 'release-crew' }] },
    settings: { everyMinutes: 15, dms: 'EVERY_MESSAGE', mpims: 'MENTIONS', channels: { C1: { reach: 'CATCH_UP', days: ['MONDAY', 'THURSDAY'] } } }, checkedAt: '2026-12-12T08:00:00Z' };

  it('reads each workspace with its settings, and refuses what the backend never sends', () => {
    expect(parseSlackGroupSettings([view])).toEqual([{ team: 'T1', name: 'Acme', url: 'https://acme.slack.com/', userId: 'U1', live: false, mentions: [{ id: 'S1', handle: 'release-crew' }],
      everyMinutes: 15, dms: 'EVERY_MESSAGE', mpims: 'MENTIONS', channels: { C1: { reach: 'CATCH_UP', days: ['MONDAY', 'THURSDAY'] } }, checkedAt: '2026-12-12T08:00:00Z' }]);
    expect(parseSlackGroupSettings([{ ...view, checkedAt: null }])[0].checkedAt).toBeNull();
    expect(() => parseSlackGroupSettings([{ ...view, settings: { ...view.settings, everyMinutes: 5 } }])).toThrow();
    expect(() => parseSlackGroupSettings([{ ...view, settings: { ...view.settings, dms: 'SOMETIMES' } }])).toThrow();
  });

  it('checks a change before it reaches the backend', () => {
    expect(slackGroupChange({ everyMinutes: 0 })).toEqual({ everyMinutes: 0 });
    expect(slackGroupChange({ channels: { C1: { reach: 'OFF', days: [] } } })).toEqual({ channels: { C1: { reach: 'OFF', days: [] } } });
    expect(() => slackGroupChange({ everyMinutes: 1 })).toThrow();
    expect(() => slackGroupChange({ channels: { C1: { reach: 'CATCH_UP', days: [] } } })).toThrow('Pick the days to catch up');
    expect(() => slackGroupChange({ channels: { 'C1/../x': { reach: 'OFF', days: [] } } })).toThrow();
    expect(() => slackGroupChange({ channels: { C1: { reach: 'OFF', days: ['SOMEDAY'] } } })).toThrow();
  });
});

describe('Slack cards and threads', () => {
  const card = { key: 'slack:C0REL:1796720000.000100', serverId: 'slack-1', channelId: 'C0REL', channelName: '#release', threadTs: '1796720000.000100', kind: 'MENTION', yours: false,
    group: null, posts: [{ ts: '1796720000.000100', authorId: 'U0PRIYA', authorName: 'Priya Shah', text: '', permalink: 'https://example.slack.com/p', sentAt: '2026-12-08T10:00:00Z' }],
    handoff: null };
  const handoff = { taskId: 't1', workspaceId: 'ws1', title: 'Hive 403 setting', agent: 'Codex CLI', turnId: 'turn-1', model: null, repository: 'acme/engine', branch: 'release-4.12',
    status: 'RUNNING', steps: [{ text: 'Reproduce the 403 — fails on 4.12 only', state: 'COMPLETED' }], approvalId: null, answer: null, reason: null,
    questions: ['Is the 403 a bug?'], plan: 'Reproduce on release-4.12', letThemKnow: 'Looking into it.', at: '2026-12-08T10:05:00Z', endedAt: null, replied: false, ticket: null };

  it('reads cards, including a message with no words, and where a hand-off stands', () => {
    const read = { ...card, posts: card.posts.map(post => ({ ...post, blocks: null })) };
    expect(parseSlackCards([card])).toEqual([read]);
    expect(parseSlackCards([{ ...card, handoff }])).toEqual([{ ...read, handoff }]);
    const structured = { ...card, kind: 'CHANNEL', serverId: 'T0ACME', posts: card.posts.map(post => ({ ...post, blocks: '{"blocks":[]}' })) };
    expect(parseSlackCards([structured])).toEqual([structured]);
    expect(parseSlackCards([{ ...card, kind: 'CATCHUP' }])[0].kind).toBe('CATCHUP');
    expect(() => parseSlackCards([{ ...card, handoff: { ...handoff, status: 'DONE' } }])).toThrow();
    expect(parseSlackCards([{ ...card, kind: 'THREAD', yours: true }])[0]).toMatchObject({ kind: 'THREAD', yours: true });
    expect(() => parseSlackCards([{ ...card, kind: 'OWN' }])).toThrow();
    expect(() => parseSlackCards([{ ...card, threadTs: 'soon' }])).toThrow();
  });

  it('checks the ids the renderer names', () => {
    expect(slackId('C0REL')).toBe('C0REL');
    expect([slackTeam('T0ACME'), slackTeam('E07ORG')]).toEqual(['T0ACME', 'E07ORG']);
    expect(() => slackTeam('slack-1')).toThrow();
    expect(() => slackId('../x')).toThrow();
    expect(slackTs('1796720000.000100')).toBe('1796720000.000100');
    expect(() => slackTs('1796720000')).toThrow();
  });
});

describe('Slack replies', () => {
  it('checks a reply to polish, which may be empty, before it reaches the backend', () => {
    const reply = { channelId: 'C0REL', threadTs: '1796720000.000100', conversationTs: '1796720000.000100', text: 'On it' };
    expect(slackReply(reply)).toEqual({ ...reply, serverId: null });
    expect(slackReply({ ...reply, serverId: 'T0ACME' }).serverId).toBe('T0ACME');
    expect(() => slackReply({ ...reply, serverId: 'slack-2' })).toThrow();
    expect(slackReply({ ...reply, threadTs: null }).threadTs).toBeNull();
    expect(slackReply({ ...reply, text: '' }).text).toBe('');
    expect(() => slackReply({ ...reply, text: 'x'.repeat(5001) })).toThrow();
    expect(() => slackReply({ ...reply, channelId: 'c0rel' })).toThrow();
  });

  it('checks words to post through a Slack group workspace', () => {
    const send = { team: 'T0ACME', channelId: 'C0REL', threadTs: '1796720000.000100', text: 'On it' };
    expect(slackSend(send)).toEqual(send);
    expect(slackSend({ ...send, threadTs: null, channelId: 'U0PRIYA' })).toEqual({ ...send, threadTs: null, channelId: 'U0PRIYA' });
    expect(() => slackSend({ ...send, text: '  ' })).toThrow();
    expect(() => slackSend({ ...send, text: 'x'.repeat(5001) })).toThrow();
    expect(() => slackSend({ ...send, team: 'slack-1' })).toThrow();
  });

  it('reads what Polish returns and checks card keys', () => {
    expect(parseSlackPolished({ text: 'Yes, it is in.' })).toBe('Yes, it is in.');
    expect([slackCard('slack:C0REL:catchup'), slackCard('slack:C0REL:1796720000.000100')]).toEqual(['slack:C0REL:catchup', 'slack:C0REL:1796720000.000100']);
    expect(() => slackCard('slack:C0REL:later')).toThrow();
  });
});
