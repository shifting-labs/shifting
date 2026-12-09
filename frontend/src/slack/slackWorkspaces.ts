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

// ponytail: read once per window; a Slack workspace added in Settings shows here once Shifting reopens. Refresh on a change event if that matters.
let read: Promise<SlackViewDto | null> | null = null;

function useSlackView(): SlackViewDto | null {
  const [view, setView] = useState<SlackViewDto | null>(null);
  useEffect(() => {
    let live = true;
    read ??= window.bridge.getSlack().catch(() => null);
    void read.then(found => { if (live) setView(found); });
    return () => { live = false; };
  }, []);
  return view;
}

/** The user's own Slack user ID in one Slack workspace, as Settings → Slack read it. */
export function useSlackMe(serverId: string): string | null {
  return useSlackView()?.workspaces.find(workspace => workspace.serverId === serverId)?.profile?.userId ?? null;
}

/** Each Slack workspace's name by its server, once two or more are signed in; none while one is, since one needs no name. */
export function useSlackWorkspaceNames(): Map<string, string> {
  const view = useSlackView();
  return useMemo(() => {
    const known = (view?.workspaces ?? []).flatMap(workspace => workspace.profile === null || workspace.profile.workspace === ''
      ? [] : [[workspace.serverId, workspace.profile.workspace] as [string, string]]);
    return new Map(known.length > 1 ? known : []);
  }, [view]);
}
