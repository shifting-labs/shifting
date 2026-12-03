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
import type { ComponentProps } from 'react';
import { cn } from 'cn';
import { GitMerge, GitPullRequest, GitPullRequestClosed, GitPullRequestDraft } from 'lucide-react';

const STATES = {
  open: { label: 'Open', Icon: GitPullRequest, className: 'bg-success text-success-foreground' },
  draft: { label: 'Draft', Icon: GitPullRequestDraft, className: 'bg-draft text-draft-foreground' },
  merged: { label: 'Merged', Icon: GitMerge, className: 'bg-merged text-merged-foreground' },
  closed: { label: 'Closed', Icon: GitPullRequestClosed, className: 'bg-closed text-closed-foreground' },
};

/** A pull request's state with its icon; `children` replaces the label. */
export function StateBadge({ state = 'open', size = 'default', className, children, ...props }:
  ComponentProps<'span'> & { state?: keyof typeof STATES; size?: 'default' | 'sm' }) {
  const { label, Icon, className: colors } = STATES[state];
  return (
    <span data-slot="state-badge" data-state={state}
      className={cn('inline-flex shrink-0 items-center gap-1 rounded-full leading-none font-medium whitespace-nowrap',
        size === 'sm' ? 'h-6 px-2.5 text-xs [&_svg]:size-3.5' : 'h-8 px-3 text-sm [&_svg]:size-4', colors, className)}
      {...props}>
      <Icon aria-hidden />{children ?? label}
    </span>
  );
}
