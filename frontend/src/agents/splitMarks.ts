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
import type { LinkedWorkspaceWorkDto } from '../types';

/** How a pull request or task stands in a split, as the PR page, Home and Recent name it; {@code pull} is the one it points at. */
export type SplitMark = { kind: 'waits-on' | 'unblocks' | 'split-from'; text: string; pull: { repo: string; number: number } | null };

const same = (one: string, other: string) => one.toLowerCase() === other.toLowerCase();

/** Splits into this repository that started: only those have a task, and a pull request to name. */
function splits(links: readonly LinkedWorkspaceWorkDto[]): LinkedWorkspaceWorkDto[] {
  return links.filter(link => link.kind === 'SAME' && link.targetTaskId !== null);
}

/** A pull request waits on the fix split from its task, or its own merge lets the task it was split from continue. */
export function pullSplitMarks(links: readonly LinkedWorkspaceWorkDto[], repo: string, number: number): SplitMark[] {
  return splits(links).filter(link => link.waiting).flatMap((link): SplitMark[] => {
    const fix = link.pullRequest;
    const source = link.sourcePullRequest;
    if (source !== null && source.number === number && same(link.sourceRepository, repo)) {
      return [{ kind: 'waits-on', text: `Waits on ${fix === null ? link.targetTitle : `#${fix.number}`}`,
        pull: fix === null ? null : { repo: link.repository, number: fix.number } }];
    }
    if (fix !== null && fix.number === number && same(link.repository, repo)) {
      return [{ kind: 'unblocks', text: `Unblocks ${source === null ? link.sourceTitle : `#${source.number}`}`,
        pull: source === null ? null : { repo: link.sourceRepository, number: source.number } }];
    }
    return [];
  });
}

/** A task was split from another, or waits on a fix split from it. */
export function taskSplitMarks(links: readonly LinkedWorkspaceWorkDto[], taskId: string): SplitMark[] {
  return splits(links).flatMap((link): SplitMark[] => [
    ...link.targetTaskId === taskId ? [{ kind: 'split-from' as const, text: `Split from ${link.sourceTitle}`, pull: null }] : [],
    ...link.sourceTaskId === taskId && link.waiting ? [{ kind: 'waits-on' as const,
      text: `Waits on ${link.targetTitle}${link.pullRequest === null ? '' : ` (#${link.pullRequest.number})`}`,
      pull: link.pullRequest === null ? null : { repo: link.repository, number: link.pullRequest.number } }] : [],
  ]);
}
