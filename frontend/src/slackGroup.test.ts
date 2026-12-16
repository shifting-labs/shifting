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
import { EventEmitter } from 'node:events';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import type { WebContents } from 'electron';
import { conversationAddress, fillSlackBox, frameMessages, groupEvent, pageCall, SlackGroupReader, type GroupEvent, type ReadingPlan, type SlackEvent } from './slackGroup';

vi.mock('electron', () => ({}));

const NOW = 1_797_080_000_000;
const SIGNED_IN = [{ team: 'T1', name: 'Acme', url: 'https://acme.slack.com/', userId: 'U1' }, { team: 'T2', name: 'Side project', url: 'https://side.slack.com/', userId: 'U9' }];
let directory: string;
let calls: { method: string; params: Record<string, unknown> }[];
let answers: Record<string, (params: Record<string, unknown>) => unknown>;
let sent: { team: string; userId: string; events: GroupEvent[] }[];
let checked: string[];
let reported: unknown[];
let plan: ReadingPlan;
let now: number;

/** A Slack page: it answers the calls Shifting makes inside it from `answers`, by method. */
function slackPage(url = 'https://app.slack.com/client/T1/C1') {
  const contents = Object.assign(new EventEmitter(), {
    id: Math.floor(Math.random() * 1e6), url, destroyed: false,
    getURL: () => contents.url, isDestroyed: () => contents.destroyed,
    debugger: Object.assign(new EventEmitter(), { attached: false, isAttached: () => contents.debugger.attached,
      attach: vi.fn(() => { contents.debugger.attached = true; }), sendCommand: vi.fn(async () => ({})) }),
    executeJavaScript: vi.fn(async (code: string) => {
      if (!code.includes('fetch(')) return SIGNED_IN;
      const method = /'https:\/\/app\.slack\.com\/api\/' \+ "([^"]+)"/.exec(code)?.[1] ?? '';
      const params = JSON.parse(/Object\.entries\((\{.*?\})\)\)/.exec(code)?.[1] ?? '{}') as Record<string, unknown>;
      calls.push({ method, params });
      return (answers[method] ?? (() => ({ ok: false, error: 'unknown_method' })))(params);
    }),
  });
  return contents;
}

function reader() {
  return new SlackGroupReader({
    plan: async () => plan,
    events: async (team, userId, events) => { sent.push({ team, userId, events }); },
    checked: async team => { checked.push(team); },
    workspaces: async workspaces => { reported.push(workspaces); },
  }, () => path.join(directory, 'reads.json'), () => now, () => 0.5);
}

beforeEach(() => {
  directory = fs.mkdtempSync(path.join(os.tmpdir(), 'shifting-slack-group-'));
  calls = [];
  sent = [];
  checked = [];
  reported = [];
  now = NOW;
  plan = { quiet: false, workspaces: [], channels: [], threads: [] };
  answers = {
    'users.info': ({ user }) => ({ ok: true, user: { real_name: `Person ${String(user)}`, profile: { display_name: '' } } }),
    'conversations.info': ({ channel }) => ({ ok: true, channel: String(channel).startsWith('D') ? { is_im: true } : { name: `room-${String(channel)}` } }),
    'usergroups.list': () => ({ ok: true, usergroups: [{ id: 'S1', handle: 'backend-team', users: ['U1'] }, { id: 'S2', handle: 'others', users: ['U5'] }] }),
  };
});
afterEach(() => fs.rmSync(directory, { recursive: true, force: true }));

it('knows the messages in a frame of a page\'s stream', () => {
  expect(frameMessages('{"type":"message","channel":"D1","ts":"1.1","text":"hi"}')).toEqual([{ type: 'message', channel: 'D1', ts: '1.1', text: 'hi' }]);
  expect(frameMessages('[{"type":"message","channel":"C1","subtype":"message_deleted"},{"type":"presence_change"},{"type":"message"}]'))
    .toEqual([{ type: 'message', channel: 'C1', subtype: 'message_deleted' }]);
  expect(frameMessages('not json')).toEqual([]);
});

it('turns Slack\'s events into what the backend takes: words, edits and deletions, with Slack\'s structure', () => {
  const event = (fields: Record<string, unknown>) => ({ type: 'message', channel: 'C1', ...fields }) as SlackEvent;
  expect(groupEvent(event({ ts: '1.1', user: 'U2', text: 'hi', thread_ts: '1.0', parent_user_id: 'U1', blocks: [{ type: 'rich_text' }], bot_id: 'B1', extra: 1 })))
    .toEqual({ change: 'MESSAGE', channel: 'C1', ts: '1.1', bot: true, threadTs: '1.0', parentUser: 'U1', user: 'U2', text: 'hi', structure: '{"blocks":[{"type":"rich_text"}]}' });
  expect(groupEvent(event({ subtype: 'message_changed', message: { ts: '1.1', text: 'edited', files: [1] } })))
    .toEqual({ change: 'EDIT', channel: 'C1', ts: '1.1', bot: false, text: 'edited', structure: '{"files":[1]}' });
  expect(groupEvent(event({ subtype: 'message_deleted', deleted_ts: '1.1' }))).toEqual({ change: 'DELETE', channel: 'C1', ts: '1.1', bot: false });
  expect([groupEvent(event({ subtype: 'channel_join', ts: '1.2' })), groupEvent(event({ subtype: 'message_replied' })), groupEvent(event({}))]).toEqual([null, null, null]);
  expect(groupEvent(event({ subtype: 'file_share', ts: '1.3', user: 'U2' }))).toMatchObject({ change: 'MESSAGE', ts: '1.3' });
});

it('makes each call inside the page, to the page\'s own origin, with the token the page keeps', () => {
  const code = pageCall('T1', 'conversations.history', { channel: 'C1', limit: 5 });
  expect(code).toContain('\'https://app.slack.com/api/\' + "conversations.history"');
  expect(code).toContain('localStorage.getItem(\'localConfig_v2\')');
  expect(code).toContain('"T1"');
  expect(code).not.toMatch(/acme\.slack\.com|xox/);
});

it('shows the current workspace icon across channel changes and clears it when leaving Slack', async () => {
  const page = slackPage();
  const setIcon = vi.fn();
  reader().watch(page as unknown as WebContents, 'g', setIcon);
  const icon = 'https://avatars.slack-edge.com/team-88.png';
  answers['team.info'] = ({ team }) => ({ ok: true, team: { id: team, icon: { image_44: 'https://avatars.slack-edge.com/team-44.png', image_88: icon } } });
  page.emit('did-finish-load');
  await vi.waitFor(() => expect(setIcon).toHaveBeenLastCalledWith(icon));
  page.url = 'https://app.slack.com/client/T1/C2';
  page.emit('did-navigate-in-page');
  expect(calls).toEqual([{ method: 'team.info', params: { team: 'T1' } }]);
  expect(setIcon).toHaveBeenLastCalledWith(icon);
  page.url = 'https://slack.com/signin';
  page.emit('did-navigate');
  page.emit('did-finish-load');
  expect(setIcon).toHaveBeenLastCalledWith(undefined);
  expect(calls).toHaveLength(1);
});

it('ignores a late icon from the previous workspace and skips default and untrusted images', async () => {
  const page = slackPage();
  const setIcon = vi.fn();
  reader().watch(page as unknown as WebContents, 'g', setIcon);
  const late = Promise.withResolvers<unknown>();
  const icon = 'https://avatars.slack-edge.com/team.png';
  answers['team.info'] = ({ team }) => team === 'T1' ? late.promise : { ok: true, team: { id: team, icon: {
    image_88: 'https://avatars.slack-edge.com.example.com/other.png', image_68: icon, image_default: team === 'T3',
  } } };
  page.emit('did-finish-load');
  page.url = 'https://app.slack.com/client/T2/C1';
  page.emit('did-navigate-in-page');
  await vi.waitFor(() => expect(setIcon).toHaveBeenLastCalledWith(icon));
  late.resolve({ ok: true, team: { id: 'T1', icon: { image_88: 'https://avatars.slack-edge.com/old.png' } } });
  await new Promise(resolve => setImmediate(resolve));
  expect(setIcon).toHaveBeenLastCalledWith(icon);
  page.url = 'https://app.slack.com/client/T3/C1';
  page.emit('did-navigate-in-page');
  await new Promise(resolve => setImmediate(resolve));
  expect(setIcon).toHaveBeenLastCalledWith(undefined);
});

it('sends what a live page\'s stream holds, named, once the page has loaded, and catches up when its connection opens again', async () => {
  vi.useFakeTimers();
  try {
    const group = reader();
    const page = slackPage();
    group.watch(page as unknown as WebContents, 'g');
    expect(page.debugger.attach).not.toHaveBeenCalled();
    page.emit('did-navigate');
    expect(page.debugger.attach).toHaveBeenCalledWith('1.3');
    expect(page.debugger.sendCommand).toHaveBeenCalledWith('Network.enable');
    page.debugger.emit('message', {}, 'Network.webSocketFrameReceived', { response: { opcode: 1, payloadData: '{"type":"message","channel":"D7","user":"U2","ts":"1797079000.000100","text":"hi"}' } });
    await vi.waitFor(() => expect(sent).toHaveLength(1));
    expect(sent[0]).toEqual({ team: 'T1', userId: 'U1', events: [{ change: 'MESSAGE', channel: 'D7', ts: '1797079000.000100', bot: false, user: 'U2', userName: 'Person U2',
      channelName: 'DM', channelType: 'im', text: 'hi' }] });
    expect(JSON.parse(fs.readFileSync(path.join(directory, 'reads.json'), 'utf8'))).toEqual({ T1: { D7: '1797079000.000100' } });
    page.debugger.emit('message', {}, 'Network.webSocketFrameReceived', { response: { opcode: 1, payloadData: '{"type":"presence_change"}' } });
    answers['client.counts'] = () => ({ ok: true, ims: [], mpims: [], channels: [], threads: {} });
    page.debugger.emit('message', {}, 'Network.webSocketCreated', { url: 'wss://wss-primary.slack.com/' });
    await vi.advanceTimersByTimeAsync(5_000);
    expect(calls.filter(call => call.method === 'client.counts')).toHaveLength(1);
    expect(sent).toHaveLength(1);
  }
  finally { vi.useRealTimers(); }
});

it('asks once per thread who started it, since Slack\'s live stream leaves that out of a reply', async () => {
  const group = reader();
  const page = slackPage();
  group.watch(page as unknown as WebContents, 'g');
  page.emit('did-navigate');
  answers['conversations.replies'] = () => ({ ok: true, messages: [{ ts: '1797079000.000100', user: 'U1' }] });
  const reply = (ts: string) => ({ response: { opcode: 1, payloadData: JSON.stringify({ type: 'message', channel: 'C7', user: 'U2', ts, thread_ts: '1797079000.000100', text: 'on it' }) } });
  page.debugger.emit('message', {}, 'Network.webSocketFrameReceived', reply('1797079100.000100'));
  await vi.waitFor(() => expect(sent).toHaveLength(1));
  page.debugger.emit('message', {}, 'Network.webSocketFrameReceived', reply('1797079200.000100'));
  await vi.waitFor(() => expect(sent).toHaveLength(2));
  expect(sent.map(batch => batch.events[0].parentUser)).toEqual(['U1', 'U1']);
  expect(calls.filter(call => call.method === 'conversations.replies')).toEqual([{ method: 'conversations.replies', params: { channel: 'C7', ts: '1797079000.000100', limit: 1 } }]);
});

it('reads, oldest first, only what changed: DMs, channels that mention the user, channels read whole, and replies in the user\'s threads', async () => {
  const group = reader();
  const page = slackPage();
  group.watch(page as unknown as WebContents, 'g');
  plan = { quiet: false, workspaces: [], channels: [{ team: 'T1', channel: 'C3' }], threads: [{ team: 'T1', channel: 'C4', ts: '1797070000.000001' }, { team: 'T1', channel: 'C5', ts: '1797070000.000002' }] };
  answers['client.counts'] = () => ({
    ok: true,
    ims: [{ id: 'D1', has_unreads: true, latest: '1797079900.000001' }, { id: 'D2', has_unreads: false, latest: '1700000000.000001' }],
    mpims: [],
    channels: [{ id: 'C1', mention_count: 1, latest: '1797079800.000001' }, { id: 'C2', mention_count: 0, latest: '1797079800.000002' }, { id: 'C3', latest: '1797079700.000001' }],
    threads: { unread_count_by_channel: { C4: 1 } },
  });
  answers['conversations.history'] = ({ channel }) => ({ ok: true, messages: [{ ts: `1797079999.00000${channel === 'D1' ? 2 : 4}`, text: 'newer', user: 'U3' }, { ts: '1797079990.000001', text: 'older', user: 'U3' }] });
  // A thread's history names who started it in each reply, as Slack's does.
  answers['conversations.replies'] = ({ ts }) => ({ ok: true, messages: [{ ts, text: 'parent', user: 'U1' },
    { ts: '1797079995.000009', thread_ts: ts, parent_user_id: 'U1', text: 'a reply', user: 'U4' }] });
  await group.check('T1');
  expect(calls.filter(call => call.method === 'conversations.history').map(call => call.params.channel)).toEqual(['D1', 'C1', 'C3']);
  expect(calls.find(call => call.method === 'conversations.history')?.params.oldest).toBe(String(NOW / 1000 - 24 * 60 * 60));
  expect(calls.filter(call => call.method === 'conversations.replies').map(call => call.params.ts)).toEqual(['1797070000.000001']);
  expect(checked).toEqual(['T1']);
  expect(sent.map(batch => batch.events.map(event => `${event.channel} ${String(event.text)}`))).toEqual([
    ['D1 older', 'D1 newer'], ['C1 older', 'C1 newer'], ['C3 older', 'C3 newer'], ['C4 a reply']]);
  expect(JSON.parse(fs.readFileSync(path.join(directory, 'reads.json'), 'utf8')).T1).toMatchObject({ D1: '1797079999.000002', 'C4/1797070000.000001': '1797079995.000009' });
  calls.length = 0;
  answers['client.counts'] = () => ({ ok: true, ims: [{ id: 'D1', latest: '1797079999.000002' }, { id: 'D3', latest: '1797080100.000001' }], mpims: [], channels: [], threads: {} });
  await group.check('T1');
  // Nothing in D1 is newer than what was read; D3 is new.
  expect(calls.filter(call => call.method === 'conversations.history').map(call => call.params.channel)).toEqual(['D3']);
});

it('lists the channels the user is in by name, through a page signed in to the workspace', async () => {
  const group = reader();
  await expect(group.channels('T1')).rejects.toThrow('Open a Slack page first.');
  group.watch(slackPage('https://app.slack.com/client/T2/C1') as unknown as WebContents, 'g');
  answers['users.conversations'] = () => ({ ok: true, channels: [{ id: 'C2', name: 'release', is_private: true }, { id: 'C1', name: 'general' }] });
  expect(await group.channels('T1')).toEqual([{ id: 'C1', name: 'general', private: false }, { id: 'C2', name: 'release', private: true }]);
  expect(calls.at(-1)).toEqual({ method: 'users.conversations', params: { types: 'public_channel,private_channel', exclude_archived: true, limit: 1000 } });
});

it('reads a card\'s thread in the page, with Slack\'s structure, its people named and their pictures kept', async () => {
  const group = reader();
  group.watch(slackPage() as unknown as WebContents, 'g');
  answers['users.info'] = ({ user }) => ({ ok: true, user: { real_name: `Person ${String(user)}`, profile: { image_72: `https://avatars.slack-edge.com/${String(user)}.png` } } });
  answers['conversations.replies'] = () => ({ ok: true, messages: [
    { ts: '1797079000.000001', user: 'U3', text: '<@U5> is the build green?', blocks: [{ type: 'rich_text', elements: [{ type: 'user', user_id: 'U5' }] }] },
    { ts: '1797079001.000001', subtype: 'channel_join', user: 'U4', text: 'joined' },
    { ts: '1797079002.000001', bot_id: 'B1', bot_profile: { name: 'CI' }, text: 'Build passed' }] });
  expect(await group.thread('T1', 'C1', '1797079000.000001')).toEqual({ channelId: 'C1', posts: [
    { ts: '1797079000.000001', authorId: 'U3', authorName: 'Person U3', text: '<@U5> is the build green?',
      blocks: '{"blocks":[{"type":"rich_text","elements":[{"type":"user","user_id":"U5"}]}],"names":{"U5":"Person U5"}}' },
    { ts: '1797079002.000001', authorId: 'B1', authorName: 'CI', text: 'Build passed', blocks: null }] });
  expect(await group.pictures()).toEqual([{ serverId: 'T1', pictures: { U3: 'https://avatars.slack-edge.com/U3.png', U5: 'https://avatars.slack-edge.com/U5.png' } }]);
});

it('looks up the pictures of people a window shows who were not met since the app started, once each', async () => {
  const group = reader();
  group.watch(slackPage() as unknown as WebContents, 'g');
  answers['users.info'] = ({ user }) => ({ ok: true, user: { real_name: `Person ${String(user)}`, profile: { image_72: `https://avatars.slack-edge.com/${String(user)}.png` } } });
  const shown = [{ serverId: 'T1', userId: 'U7' }, { serverId: 'T3', userId: 'U8' }];
  expect(await group.pictures(shown)).toEqual([{ serverId: 'T1', pictures: { U7: 'https://avatars.slack-edge.com/U7.png' } }]);
  expect(await group.pictures(shown)).toEqual([{ serverId: 'T1', pictures: { U7: 'https://avatars.slack-edge.com/U7.png' } }]);
  expect(calls.filter(call => call.method === 'users.info')).toEqual([{ method: 'users.info', params: { user: 'U7' } }]);
});

it('opens a message\'s picture with the group\'s sign-in, only from Slack\'s file host', async () => {
  const group = reader();
  await expect(group.picture('https://files.slack.com/a.png')).rejects.toThrow('Open a Slack page first.');
  const page = slackPage();
  const fetch = vi.fn(async (url: string) => url.endsWith('login.png')
    ? new Response('<html>', { headers: { 'content-type': 'text/html' } })
    : new Response(new Uint8Array([1, 2, 3]), { headers: { 'content-type': 'image/png' } }));
  Object.assign(page, { session: { fetch } });
  group.watch(page as unknown as WebContents, 'g');
  expect(await group.picture('https://files.slack.com/files-pri/T1-F1/a.png')).toEqual({ type: 'image/png', bytes: new Uint8Array([1, 2, 3]) });
  expect(fetch).toHaveBeenCalledWith('https://files.slack.com/files-pri/T1-F1/a.png', { credentials: 'include' });
  await expect(group.picture('https://files.slack.com/login.png')).rejects.toThrow('Slack didn\'t send the picture.');
  await expect(group.picture('https://evil.example.com/a.png')).rejects.toThrow('That isn\'t a Slack picture.');
  await expect(group.picture('http://files.slack.com/a.png')).rejects.toThrow('That isn\'t a Slack picture.');
  expect(fetch).toHaveBeenCalledTimes(2);
});

it('posts the user\'s words once through the page, counts them as the user\'s, and never sends again when Slack\'s answer is lost', async () => {
  const group = reader();
  const page = slackPage();
  group.watch(page as unknown as WebContents, 'g');
  answers['chat.postMessage'] = () => ({ ok: true, channel: 'C1', ts: '1797080001.000100' });
  expect(await group.post('T1', 'C1', '1797079000.000001', 'On it')).toEqual({
    permalink: 'https://acme.slack.com/archives/C1/p1797080001000100?thread_ts=1797079000.000001&cid=C1', ts: '1797080001.000100' });
  expect(calls.filter(call => call.method === 'chat.postMessage')).toEqual([{ method: 'chat.postMessage', params: { channel: 'C1', text: 'On it', thread_ts: '1797079000.000001' } }]);
  expect(sent.at(-1)).toEqual({ team: 'T1', userId: 'U1', events: [{ change: 'MESSAGE', channel: 'C1', ts: '1797080001.000100', bot: false, user: 'U1', text: 'On it',
    threadTs: '1797079000.000001' }] });
  calls.length = 0;
  answers['chat.postMessage'] = () => { throw new Error('Failed to fetch'); };
  await expect(group.post('T1', 'C1', null, 'Again')).rejects.toThrow('Check Slack before you send it again.');
  expect(calls.filter(call => call.method === 'chat.postMessage')).toHaveLength(1);
});

it('opens a conversation at its address and types the words into Slack\'s own box once it shows', async () => {
  expect([conversationAddress('T1', 'C1', null), conversationAddress('T1', 'C1', '1797079000.000001')])
    .toEqual(['https://app.slack.com/client/T1/C1', 'https://app.slack.com/client/T1/C1/thread/C1-1797079000.000001']);
  let shown = 2;
  const contents = { executeJavaScript: vi.fn(async (code: string) => code.includes('"Reply"') && --shown <= 0), focus: vi.fn(), selectAll: vi.fn(), insertText: vi.fn(async () => {}) };
  const waits: number[] = [];
  await fillSlackBox(contents as unknown as WebContents, 'On it', true, async ms => { waits.push(ms); });
  expect(waits).toEqual([250]);
  expect(contents.selectAll).toHaveBeenCalledOnce();
  expect(contents.insertText).toHaveBeenCalledWith('On it');
  const never = { ...contents, executeJavaScript: vi.fn(async () => false), insertText: vi.fn(async () => {}) };
  await expect(fillSlackBox(never as unknown as WebContents, 'On it', false, async () => {})).rejects.toThrow('Type your words in Slack.');
  expect(never.insertText).not.toHaveBeenCalled();
});

it('stays idle without a Slack group', async () => {
  await reader().tick();
  expect([calls, reported, sent]).toEqual([[], [], []]);
});

it('checks a workspace without a live page on its schedule, skips quiet hours, waits after "slow down", and reports who the user is', async () => {
  const group = reader();
  const page = slackPage();
  group.watch(page as unknown as WebContents, 'g');
  answers['client.counts'] = () => ({ ok: true, ims: [], mpims: [], channels: [], threads: {} });
  plan = { quiet: false, workspaces: [{ team: 'T2', everyMinutes: 15 }], channels: [], threads: [] };
  await group.tick();
  expect(reported).toEqual([[
    { team: 'T1', name: 'Acme', url: 'https://acme.slack.com/', userId: 'U1', live: true, mentions: [{ id: 'S1', handle: 'backend-team' }] },
    { team: 'T2', name: 'Side project', url: 'https://side.slack.com/', userId: 'U9', live: false, mentions: [] }]]);
  // T1 is live, so only T2 is checked.
  expect(calls.filter(call => call.method === 'client.counts')).toHaveLength(1);
  now += 10 * 60_000;
  await group.tick();
  expect(calls.filter(call => call.method === 'client.counts')).toHaveLength(1);
  expect(reported).toHaveLength(1);
  now += 6 * 60_000;
  plan = { ...plan, quiet: true };
  await group.tick();
  expect(calls.filter(call => call.method === 'client.counts')).toHaveLength(1);
  plan = { ...plan, quiet: false };
  answers['client.counts'] = () => ({ ok: false, error: 'ratelimited' });
  await group.tick();
  expect(calls.filter(call => call.method === 'client.counts')).toHaveLength(2);
  now += 20 * 60_000;
  await group.tick();
  await group.check('T2');
  expect(calls.filter(call => call.method === 'client.counts')).toHaveLength(3);
  expect(calls.every(call => ['client.counts', 'conversations.history', 'conversations.replies', 'conversations.info', 'usergroups.list', 'users.info'].includes(call.method))).toBe(true);
});
