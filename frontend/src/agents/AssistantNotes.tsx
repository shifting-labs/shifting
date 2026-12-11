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
import { useState } from 'react';
import { ChevronDown, ChevronUp } from 'lucide-react';
import '../css/agents.css';

/**
 * The notes the Assistant wrote when it started a task, which the task read before the user's words: context, never their request. Folded,
 * since the words they come with are what the task was asked.
 */
export default function AssistantNotes({ notes }: { notes: string }) {
  const [open, setOpen] = useState(false);
  return (
    <div className="agt-notes">
      <button type="button" className="agt-notes__fold" aria-expanded={open} onClick={() => setOpen(value => !value)}>
        Notes from the Assistant{open ? <ChevronUp size={14} aria-hidden="true" /> : <ChevronDown size={14} aria-hidden="true" />}
      </button>
      {open && <p className="agt-notes__text">{notes}</p>}
    </div>
  );
}
