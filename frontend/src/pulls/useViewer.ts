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
import { useEffect, useState } from 'react';
import type { PullRequestViewer } from '../types';
import { readPullRequestViewer, useHostingPresentation, usePullRequestBridge } from './PullRequestWorkspace';

/** The signed-in account, for review composers, local pending comments, and editing your own comments. */
export function useViewer(enabled: boolean, at?: { workspaceId: string; repository: string }): PullRequestViewer | null {
  const bridge = usePullRequestBridge();
  const presented = useHostingPresentation();
  const { workspaceId, accountId, repository } = { ...presented, ...at };
  const [viewer, setViewer] = useState<PullRequestViewer | null>(null);
  useEffect(() => {
    if (!enabled) return;
    let live = true;
    readPullRequestViewer(bridge, { workspaceId, accountId, repository })
      .then(profile => { if (live) setViewer(profile); })
      .catch(() => { /* the composer just falls back to an initial */ });
    return () => { live = false; };
  }, [accountId, bridge, enabled, repository, workspaceId]);
  return viewer;
}
