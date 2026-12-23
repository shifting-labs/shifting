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
import { Fragment, type ReactNode } from 'react';
import { shownPicks } from './composerPicks';

/** The task command a message can open with. */
const COMMAND = /^\s*\/contribute(?=\s|$)/i;

/** A sent message as its composer showed it: each pick's label in blue; `plain` draws the words between them. A command it opens with is colored too. */
export default function PickedText({ text, plain = value => value }: { text: string; plain?: (text: string) => ReactNode }) {
  const { text: shown, picks } = shownPicks(text);
  const command = COMMAND.exec(shown)?.[0] ?? '';
  if (picks.length === 0 && command === '') return <>{plain(text)}</>;
  const parts: ReactNode[] = command === '' ? [] : [<span key="command" className="agt-compose__keyword">{command}</span>];
  let at = command.length;
  for (const pick of picks) {
    parts.push(<Fragment key={`text-${at}`}>{plain(shown.slice(at, pick.start))}</Fragment>);
    parts.push(<span key={pick.start} className="agt-compose__reference">{shown.slice(pick.start, pick.end)}</span>);
    at = pick.end;
  }
  parts.push(<Fragment key="rest">{plain(shown.slice(at))}</Fragment>);
  return <>{parts}</>;
}
