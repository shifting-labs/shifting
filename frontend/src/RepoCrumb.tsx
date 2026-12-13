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

import React, { useEffect, useState } from 'react';
import RepoAvatar from './RepoAvatar';
import { findRepositoryWorkspace } from './githubReference';
import { useHostingPresentation } from './pulls/PullRequestWorkspace';
import { workspaceRoute } from './workspaces/model';

/**
 * A repository's avatar and name. It opens the workspace's Overview: the one the caller names, the one on screen when it
 * watches this repository, or else any workspace that watches it; a repository no workspace watches stays plain text.
 */
export default function RepoCrumb({ repo, label = repo, size, radius, className, workspaceId }: {
  /** "owner/repo". */
  repo: string;
  label?: string;
  size: number;
  radius?: number;
  className: string;
  workspaceId?: string;
}): React.JSX.Element {
  const scope = useHostingPresentation();
  const known = workspaceId ?? (scope.repository?.toLowerCase() === repo.toLowerCase() ? scope.workspaceId : undefined);
  const [watching, setWatching] = useState<string | null>(null);
  useEffect(() => {
    setWatching(null);
    if (known !== undefined) return;
    let live = true;
    // Lists outside a workspace (Pull requests, Home, the browser) still open the workspace that watches this repository.
    void Promise.resolve().then(() => findRepositoryWorkspace(repo)).then(id => { if (live) setWatching(id); }, () => {});
    return () => { live = false; };
  }, [known, repo]);
  const home = known ?? watching ?? undefined;
  const [owner, name = ''] = repo.split('/');
  const body = <><RepoAvatar owner={owner} repo={name} size={size} radius={radius} /><span>{label}</span></>;
  if (home === undefined) return <span className={className} title={repo}>{body}</span>;
  return (
    <button type="button" className={className} title={`Open the ${repo} workspace`} onClick={() => { window.location.hash = workspaceRoute(home); }}>
      {body}
    </button>
  );
}
