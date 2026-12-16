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
import { Ban, CircleCheck, CircleDashed, CircleX, Download, LoaderCircle, LogIn, Orbit } from 'lucide-react';
import { useCallback, useEffect, useRef, useState } from 'react';
import type { McpLaneDto, McpLaneState, McpServerDto } from '../types';
import { errorMessage } from '../errorMessage';
import { ProviderIcon } from '../agents/ProviderIcon';
import '../css/mcp.css';

/** How long a sign-in waits before Shifting asks the agent again whether it finished. */
export const WAIT_POLL_MS = 2000;

export type LaneKind = 'connected' | 'signin' | 'waiting' | 'failed' | 'unsupported' | 'unknown' | 'unavailable' | 'checking';
export type LaneAction = 'Sign in' | 'Cancel' | 'Reconnect' | 'Sign out';
export type LaneRow = { kind: LaneKind; word: string; say: string; detail: string | null; tools: string[]; action: LaneAction | null };

const TONE: Record<LaneKind, string> = {
  connected: 'is-ok', signin: 'is-warn', waiting: 'is-idle is-spin', failed: 'is-bad', unsupported: 'is-idle', unknown: 'is-idle', unavailable: 'is-idle', checking: 'is-idle is-spin',
};

export function LaneIcon({ kind, size = 16 }: { kind: LaneKind; size?: number }) {
  const Icon = { connected: CircleCheck, signin: LogIn, waiting: LoaderCircle, failed: CircleX, unsupported: Ban, unknown: CircleDashed, unavailable: Download, checking: LoaderCircle }[kind];
  return <Icon size={size} className={`mcp-icon ${TONE[kind]}`} aria-hidden="true" />;
}

/** The agent's own mark; Antigravity has no logo of its own here. */
export function AgentMark({ lane, size = 16 }: { lane: McpLaneDto; size?: number }) {
  return lane.agent === 'ANTIGRAVITY' ? <Orbit size={size} aria-hidden="true" /> : <ProviderIcon id={lane.agent === 'DEEPSEEK' ? 'deepseek' : lane.laneId} size={size} />;
}

/** "Claude · Work" is the Work account of Claude; a lone "Claude" is the agent's own login. */
export function laneName(lane: McpLaneDto): { name: string; via: string } {
  const split = lane.label.indexOf(' · ');
  return split < 0 ? { name: lane.label, via: '' } : { name: lane.label.slice(split + 3), via: lane.label.slice(0, split) };
}

/** What one agent account can do with one server, and the one action that moves it on. */
export function laneRow(server: McpServerDto, lane: McpLaneDto, checking: boolean): LaneRow {
  const row = (kind: LaneKind, word: string, action: LaneAction | null = null, say = '') => ({ kind, word, say, action, detail: null, tools: [] });
  if (lane.unavailable !== null) return row('unavailable', lane.unavailable, null, lane.unavailable);
  if (lane.agent === 'ANTIGRAVITY' && server.auth === 'OAUTH') {
    return row('unsupported', 'Not supported', null, 'Antigravity cannot do a browser sign-in, so it cannot use this server.');
  }
  const found = lane.servers.find(entry => entry.serverId === server.id);
  if (checking || found === undefined) return row('checking', 'Checking');
  const signedIn = server.auth === 'OAUTH';
  switch (found.state) {
    case 'CONNECTED': return { ...row('connected', 'Connected', signedIn ? 'Sign out' : null), tools: found.tools };
    case 'SIGN_IN_NEEDED': return { ...row('signin', 'Sign-in needed', 'Sign in', found.detail ?? ''), detail: found.detail };
    case 'WAITING': return row('waiting', 'Waiting for the browser', 'Cancel');
    case 'FAILED': return { ...row('failed', 'Failed', 'Reconnect', found.detail ?? ''), detail: found.detail };
    case 'UNKNOWN': return row('unknown', 'Not checked yet', null,
      lane.agent === 'ANTIGRAVITY' ? 'Antigravity reports a server only while a task runs.' : found.detail ?? '');
  }
}

function withState(lanes: McpLaneDto[] | null, serverId: string, laneId: string, state: McpLaneState): McpLaneDto[] | null {
  return lanes?.map(lane => lane.laneId !== laneId ? lane : {
    ...lane, servers: lane.servers.map(server => server.serverId === serverId ? { ...server, state } : server),
  }) ?? null;
}

/** Fresh rows replace the ones they cover; accounts and servers they do not mention stay as they were. */
function merged(current: McpLaneDto[] | null, fresh: McpLaneDto[]): McpLaneDto[] {
  const base = current ?? [];
  const kept = base.map(lane => {
    const update = fresh.find(candidate => candidate.laneId === lane.laneId);
    if (update === undefined) return lane;
    const covered = new Set(update.servers.map(server => server.serverId));
    return { ...update, servers: [...lane.servers.filter(server => !covered.has(server.serverId)), ...update.servers] };
  });
  return [...kept, ...fresh.filter(lane => !base.some(known => known.laneId === lane.laneId))];
}

/**
 * Each agent account's view of the given servers, or of one account's. Servers are checked once when they first appear; a
 * sign-in that waits for the browser is asked about again until the agent reports how it ended.
 */
export function useMcpLanes(serverIds: string[] | null, laneId?: string) {
  const [lanes, setLanes] = useState<McpLaneDto[] | null>(null);
  const [checking, setChecking] = useState<string[]>([]);
  const [pending, setPending] = useState<string[]>([]);
  const [error, setError] = useState<string | null>(null);
  const checked = useRef(new Set<string>());
  const merge = useCallback((fresh: McpLaneDto[]) => setLanes(current => merged(current, fresh)), []);

  const recheck = useCallback(async (ids: string[], only = laneId) => {
    const keys = ids.map(id => only === undefined ? id : `${id} ${only}`);
    setChecking(current => [...current, ...keys]);
    try { merge(await window.bridge.getMcpLanes(ids, only)); setError(null); }
    catch (failure) { setError(errorMessage(failure)); }
    finally { setChecking(current => current.filter(key => !keys.includes(key))); }
  }, [laneId, merge]);

  const key = serverIds?.join(',') ?? null;
  useEffect(() => {
    if (key === null) return;
    const missing = (key === '' ? [] : key.split(',')).filter(id => !checked.current.has(id));
    if (missing.length === 0) { setLanes(current => current ?? []); return; }
    missing.forEach(id => checked.current.add(id));
    void recheck(missing);
  }, [key, recheck]);

  const waiting = lanes?.flatMap(lane => lane.servers.filter(server => server.state === 'WAITING').map(server => `${server.serverId} ${lane.laneId}`)).join(',') ?? '';
  useEffect(() => {
    if (waiting === '') return;
    let active = true;
    const retried = new Set<string>();
    let timer: ReturnType<typeof setTimeout> | undefined;
    const poll = async () => {
      // Returning from the browser can wake the poll early. Keep only one check in flight so an older answer cannot win.
      if (timer === undefined) return;
      clearTimeout(timer);
      timer = undefined;
      await Promise.all(waiting.split(',').map(pair => {
        const [serverId, lane] = pair.split(' ');
        return window.bridge.getMcpLanes([serverId], lane).then(rows => {
          if (!active) return;
          // Give a fresh agent process one more check to see the saved login. Show an explicit failure immediately.
          const server = rows[0]?.servers[0];
          if (server?.state === 'SIGN_IN_NEEDED' && !server.detail && !retried.has(pair)) {
            retried.add(pair);
            return;
          }
          merge(rows);
        }, () => {});
      }));
      if (active) timer = setTimeout(poll, WAIT_POLL_MS);
    };
    timer = setTimeout(poll, WAIT_POLL_MS);
    window.addEventListener('focus', poll);
    return () => {
      active = false;
      clearTimeout(timer);
      window.removeEventListener('focus', poll);
    };
  }, [waiting, merge]);

  const act = useCallback(async (serverId: string, lane: string, action: LaneAction) => {
    const pair = `${serverId} ${lane}`;
    setPending(current => [...current, pair]);
    setError(null);
    try {
      if (action === 'Sign in') {
        await window.bridge.signInMcpServer(serverId, lane);
        setLanes(current => withState(current, serverId, lane, 'WAITING'));
      }
      else if (action === 'Cancel') merge(await window.bridge.cancelMcpSignIn(serverId, lane));
      else if (action === 'Sign out') merge(await window.bridge.signOutMcpServer(serverId, lane));
      else await recheck([serverId], lane);
    }
    catch (failure) { setError(errorMessage(failure)); }
    finally { setPending(current => current.filter(key => key !== pair)); }
  }, [merge, recheck]);

  const isChecking = (serverId: string, lane: string) => checking.includes(serverId) || checking.includes(`${serverId} ${lane}`);
  const isPending = (serverId: string, lane: string) => pending.includes(`${serverId} ${lane}`);
  return { lanes, error, recheck, act, isChecking, isPending };
}
