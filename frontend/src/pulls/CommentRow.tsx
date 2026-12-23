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
import type { ComponentProps, ReactNode } from 'react';

/** One review comment in a list of them: what it is known by, where it is, and its first words. */
export default function CommentRow({ lead, meta, text, className, ...button }: Omit<ComponentProps<'button'>, 'children'> & { lead: ReactNode; meta: ReactNode; text: string }) {
  return <button type="button" className={`pull-comment-list__row${className === undefined ? '' : ` ${className}`}`} {...button}>
    {lead}
    <span className="pull-comment-list__words">
      <span className="pull-comment-list__meta">{meta}</span>
      <span className="pull-comment-list__text">{text || 'No comment text'}</span>
    </span>
  </button>;
}

/** Which way a key steps through a page's comments: N to the next, Shift N to the one before. Null for any other key, and for one typed into a field. */
export function commentStepOf(event: KeyboardEvent): 1 | -1 | null {
  if (event.key.toLowerCase() !== 'n' || event.metaKey || event.ctrlKey || event.altKey || event.defaultPrevented) return null;
  const target = event.target;
  if (target instanceof HTMLElement && (target.isContentEditable || target.closest('input, textarea, select') !== null)) return null;
  return event.shiftKey ? -1 : 1;
}
