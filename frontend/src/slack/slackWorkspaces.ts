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

import { useEffect, useMemo, useState } from 'react';
import type { SlackGroupWorkspaceDto, SlackViewDto } from '../types';

// Read once per window; Settings → Slack publishes every change it makes, so nothing here goes stale.
let read: Promise<SlackViewDto | null> | null = null;
let latest: SlackViewDto | null = null;
const listeners = new Set<(view: SlackViewDto) => void>();

/** Tells everything in this window that shows Slack what Settings → Slack changed. */
export function publishSlackView(view: SlackViewDto): void {
  latest = view;
  read = Promise.resolve(view);
  listeners.forEach(listener => listener(view));
}

export function useSlackView(): SlackViewDto | null {
  const [view, setView] = useState<SlackViewDto | null>(latest);
  useEffect(() => {
    let live = true;
    listeners.add(setView);
    // A window whose bridge has no Slack (a test's, say) shows none.
    read ??= Promise.resolve().then(() => window.bridge.getSlack()).catch(() => null);
    void read.then(found => { if (live && found !== null) setView(current => current ?? found); });
    return () => {
      live = false;
      listeners.delete(setView);
    };
  }, []);
  return view;
}

// A Slack group's workspaces change as its pages sign in and out, so they are read again at most once a minute while something shows them.
const GROUP_REREAD_MS = 60_000;
let groupRead: Promise<SlackGroupWorkspaceDto[]> | null = null;
let groupReadAt = 0;

/** The workspaces a Slack group is signed in to, each named by its team id. */
export function useSlackGroupWorkspaces(): SlackGroupWorkspaceDto[] {
  const [workspaces, setWorkspaces] = useState<SlackGroupWorkspaceDto[]>([]);
  useEffect(() => {
    let live = true;
    if (groupRead === null || Date.now() - groupReadAt > GROUP_REREAD_MS) {
      groupReadAt = Date.now();
      // A bridge without Slack groups, as in a test's window, has none.
      groupRead = Promise.resolve().then(() => window.bridge.getSlackGroupSettings?.() ?? []).catch(() => []);
    }
    void groupRead.then(found => { if (live) setWorkspaces(found); });
    return () => { live = false; };
  }, []);
  return workspaces;
}

/** Whether Slack shows: until the user adds it or signs in through a Slack group, and while they hide it, Shifting shows no Slack anywhere but Settings. */
export function useSlackAdded(): boolean {
  const view = useSlackView();
  const group = useSlackGroupWorkspaces();
  return view !== null && view.shown && view.workspaces.length + group.length > 0;
}

/** The user's own Slack user ID in one Slack workspace, as Settings → Slack or the Slack group read it. */
export function useSlackMe(serverId: string): string | null {
  const group = useSlackGroupWorkspaces();
  return useSlackView()?.workspaces.find(workspace => workspace.serverId === serverId)?.profile?.userId
    ?? group.find(workspace => workspace.team === serverId)?.userId ?? null;
}

/** Each Slack workspace's name by its server, once two or more are signed in; none while one is, since one needs no name. */
/** The app Slack names under a message sent to this workspace: Claude's, or ChatGPT's for one reached through Codex. */
export function useSentUsing(serverId: string): 'Claude' | 'ChatGPT' {
  return useSlackView()?.workspaces.find(workspace => workspace.serverId === serverId)?.codex === true ? 'ChatGPT' : 'Claude';
}

export function useSlackWorkspaceNames(): Map<string, string> {
  const view = useSlackView();
  const group = useSlackGroupWorkspaces();
  return useMemo(() => {
    const known = [...(view?.workspaces ?? []).flatMap(workspace => workspace.profile === null || workspace.profile.workspace === ''
      ? [] : [[workspace.serverId, workspace.profile.workspace] as [string, string]]), ...group.map(workspace => [workspace.team, workspace.name] as [string, string])];
    return new Map(known.length > 1 ? known : []);
  }, [view, group]);
}
