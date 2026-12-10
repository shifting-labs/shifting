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
import type { SlackViewDto } from '../types';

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

/** Whether Slack shows: until the user adds it, and while they hide it, Shifting shows no Slack anywhere but Settings. */
export function useSlackAdded(): boolean {
  const view = useSlackView();
  return view !== null && view.shown && view.workspaces.length > 0;
}

/** The user's own Slack user ID in one Slack workspace, as Settings → Slack read it. */
export function useSlackMe(serverId: string): string | null {
  return useSlackView()?.workspaces.find(workspace => workspace.serverId === serverId)?.profile?.userId ?? null;
}

/** Each Slack workspace's name by its server, once two or more are signed in; none while one is, since one needs no name. */
/**
 * Whether Slack marks a message sent to this workspace "Sent using Claude": one reached through Codex posts through OpenAI's Slack app,
 * whose own line is not known yet.
 */
export function useSentUsingClaude(serverId: string): boolean {
  return useSlackView()?.workspaces.find(workspace => workspace.serverId === serverId)?.codex !== true;
}

export function useSlackWorkspaceNames(): Map<string, string> {
  const view = useSlackView();
  return useMemo(() => {
    const known = (view?.workspaces ?? []).flatMap(workspace => workspace.profile === null || workspace.profile.workspace === ''
      ? [] : [[workspace.serverId, workspace.profile.workspace] as [string, string]]);
    return new Map(known.length > 1 ? known : []);
  }, [view]);
}
