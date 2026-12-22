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
import { useMemo } from 'react';
import { ArrowRight } from 'lucide-react';
import '../css/my-work.css';
import { workRows, type WorkGroup, type WorkItem } from './work';
import { GROUPS } from './WorkRows';

const COUNTED: [WorkGroup, string][] = [['needs', 'need you'], ['run', 'running'], ['ready', 'ready to merge'], ['review', 'in review']];

/** Home's one line on the viewer's own work: how much of it stands where, each count opening My work on just that. */
export default function WorkLine({ work }: { work: WorkItem[] }) {
  const rows = useMemo(() => workRows(work), [work]);
  return (
    <nav className="mw-home__line" aria-label="My work">
      {COUNTED.map(([id, words]) => {
        const count = rows.filter(row => row.group === id).length;
        return count > 0 && <a key={id} href={`#/work?show=${id}`}>{GROUPS.find(group => group.id === id)?.mark}<b>{count}</b>{id === 'needs' && count === 1 ? 'needs you' : words}</a>;
      })}
      <a className="is-all" href="#/work" title="Everything you work on (⌘M)">My work<ArrowRight size={16} aria-hidden="true" /></a>
    </nav>
  );
}
