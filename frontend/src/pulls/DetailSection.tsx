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
import { Button } from '@shifting/ui/slate';
import { Check, X, type LucideIcon } from 'lucide-react';
import type { ComponentProps, ReactNode } from 'react';

/** One part of the details beside a pull request: what it is called, how much it holds, and what can be added to it. */
export function DetailSection({ title, count, tools, children }: { title: string; count?: string; tools?: ReactNode; children: ReactNode }) {
  return <section className="pull-details__section" aria-label={title}>
    <header><h3>{title}</h3>{count !== undefined && <span className="work-count">{count}</span>}{tools && <span className="pull-details__tools">{tools}</span>}</header>
    {children}
  </section>;
}

export function DetailTool({ label, icon: Icon, ...button }: { label: string; icon: LucideIcon } & Omit<ComponentProps<typeof Button>, 'children'>) {
  return <Button variant="ghost" size="icon-sm" type="button" aria-label={label} title={label} {...button}><Icon aria-hidden="true" /></Button>;
}

/** Said where a part holds nothing. */
export function DetailNone({ children = 'None' }: { children?: ReactNode }) {
  return <p className="pull-details__none">{children}</p>;
}

export function Verdict({ passed, label }: { passed: boolean; label: string }) {
  return <span className={`pull-details__mark ${passed ? 'is-passed' : 'is-failed'}`} role="img" aria-label={label} title={label}>{passed ? <Check aria-hidden="true" /> : <X aria-hidden="true" />}</span>;
}
