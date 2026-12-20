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
import type { ComponentProps, ReactNode, Ref } from 'react';
import { ChevronRight, CircleCheck } from 'lucide-react';
import { relativeTime } from '@shifting/ui/relativeTime';
import { Button } from '@shifting/ui/slate';

export function threadLocation(path: string | null, line: number | null, side: string | null, startLine: number | null) {
  const prefix = side === 'RIGHT' ? 'R' : 'L';
  const range = startLine !== null && startLine !== line ? `${prefix}${startLine}–` : '';
  return `${path ?? 'Changed file'}${line ? `:${range}${prefix}${line}` : ''}`;
}

/** The file and its lines first, then the folder, which a narrow card cuts. */
export function ReviewThreadCodeTitle({ path, line, startLine }: { path: string | null; line: number | null; startLine: number | null }) {
  const file = (path?.lastIndexOf('/') ?? -1) + 1;
  const range = startLine !== null && startLine !== line ? `${startLine}–` : '';
  return <span className="lrc__title is-path" title={path ?? undefined}>
    <code>{path?.slice(file) ?? 'Changed file'}{line !== null && `:${range}${line}`}</code>
    {path !== null && file > 0 && <code className="lrc__folder">{path.slice(0, file - 1)}</code>}
  </span>;
}

/** Resolves a thread, or takes that back. */
export function ResolveButton({ resolved, ...props }: Omit<ComponentProps<typeof Button>, 'children'> & { resolved: boolean }) {
  return <Button variant="outline" size="sm" type="button" className="font-normal" {...props}><CircleCheck aria-hidden="true" />{resolved ? 'Unresolve' : 'Resolve'}</Button>;
}

/** Shared frame; callers supply destination badges, code, messages and their own actions. */
export function ReviewThreadCard({ title, tone = 'github', icon, badges, chip, resolved, outdated = false, defaultOpen, code, children, controls, className, attributes,
  ref }: {
  /** Omit for a timeline comment without a file/range disclosure. */
  title?: ReactNode;
  tone?: 'github' | 'purpose' | 'commit' | 'local';
  icon?: ReactNode;
  badges?: ReactNode;
  chip?: ReactNode;
  resolved: boolean;
  outdated?: boolean;
  defaultOpen?: boolean;
  code?: ReactNode;
  children: ReactNode;
  controls: ReactNode;
  className?: string;
  attributes?: Record<`data-${string}`, string>;
  /** The card's own element, such as for the bar to point at. */
  ref?: Ref<HTMLElement>;
}) {
  const Frame = title === undefined ? 'article' : 'details';
  const githubClass = tone === 'github' && title !== undefined ? resolved ? ' pr-thread-row' : ' pr-inline-thread' : '';
  // Either frame is an HTMLElement, which is all a caller's ref reads.
  return <Frame ref={ref as Ref<HTMLDetailsElement>} className={`lrc is-${tone}${githubClass}${className ? ` ${className}` : ''}`}
    open={title === undefined ? undefined : defaultOpen ?? !resolved} data-review-closed={resolved || undefined} {...attributes}>
    {title !== undefined && <summary className="lrc__head">
      <ChevronRight className="lrc__chevron" size={14} aria-hidden="true" />
      {icon}{title}
      {outdated && <span className="lrc__note">Outdated</span>}
      {badges}
      {resolved && <span className="lrc__resolved"><CircleCheck size={14} aria-hidden="true" />Resolved</span>}
      {chip}
    </summary>}
    {code}{children}{controls}
  </Frame>;
}

export function ReviewThreadMessage({ avatar, author, tag, timestamp, menu, children, reactions, className = 'pr-thread-comment', attributes }: {
  avatar?: ReactNode;
  author: ReactNode;
  tag?: ReactNode;
  timestamp: string | null;
  menu?: ReactNode;
  children: ReactNode;
  reactions?: ReactNode;
  className?: string;
  attributes?: Record<`data-${string}`, string>;
}) {
  return <div className={`lrc-message${className ? ` ${className}` : ''}`} {...attributes}>
    <div className="lrc-message__head">
      {avatar}{author}{tag}<time>{relativeTime(timestamp)}</time>
      {menu && <div className="lrc-message__menu">{menu}</div>}
    </div>
    <div className="lrc-message__body">{children}</div>
    {reactions}
  </div>;
}
