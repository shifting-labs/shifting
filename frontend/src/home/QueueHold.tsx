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
import { useState, type ReactNode } from 'react';
import { AlarmClock, Check, Clock, GitPullRequest, Sun } from 'lucide-react';
import { Button } from '@shifting/ui/slate';
import type { AgendaCalendarDto, HoldUntil } from '../types';
import { ChoiceMenu } from './AttentionList';
import type { HoldScope } from './hold';
import type { TodayAgenda } from './useTodayAgenda';

/** One way an item can come back, as Later offers it. */
type HoldChoice = { id: HoldUntil; label: string; icon: ReactNode; hint: string; until: string; time?: string };

const minutesOf = (clock: string): number => Number(clock.slice(0, 2)) * 60 + Number(clock.slice(3, 5));

/**
 * When an item can come back: tomorrow, after a push to its pull request, when failing or running checks pass, or after a calendar event.
 */
export function holdChoices(canPush: boolean, checks: string | null, calendar: AgendaCalendarDto | null, now: number): HoldChoice[] {
  const choices: HoldChoice[] = [{ id: 'tomorrow', label: 'Tomorrow', icon: <Sun />, hint: 'next morning', until: 'tomorrow' }];
  if (canPush) choices.push({ id: 'push', label: 'Next push', icon: <GitPullRequest />, hint: 'new commits', until: 'the next push' });
  if (checks !== null && checks !== 'passing') choices.push({ id: 'checks', label: 'Checks pass', icon: <Check />, hint: checks === 'failing' ? 'failing now' : 'running now', until: 'checks pass' });
  const at = new Date(now);
  const minutes = at.getHours() * 60 + at.getMinutes();
  const busy = calendar?.state === 'used' ? calendar.busy.find(block => minutesOf(block.from) <= minutes && minutes < minutesOf(block.to)) : undefined;
  if (busy !== undefined) {
    at.setHours(Number(busy.to.slice(0, 2)), Number(busy.to.slice(3, 5)), 0, 0);
    choices.push({ id: 'time', label: `After ${busy.to}`, icon: <Clock />, hint: 'this event ends', until: busy.to, time: at.toISOString() });
  }
  return choices;
}

/** Later: sets an item aside until the user's choice of when it comes back. `more` are other ways to put it away, listed after those. */
export function QueueHold({ itemRef, pullRef, canPush, checks, today, hold, buttonClass = 'upfront-button', more = [] }: {
  itemRef: string;
  pullRef?: string;
  canPush: boolean;
  checks: string | null;
  today: TodayAgenda;
  hold: HoldScope['hold'];
  buttonClass?: string;
  more?: readonly (Omit<HoldChoice, 'id' | 'until'> & { id: string; run: () => void })[];
}) {
  const [menu, setMenu] = useState<DOMRect | null>(null);
  const holdFor = (choice: HoldChoice | (typeof more)[number]) => {
    setMenu(null);
    if ('run' in choice) { choice.run(); return; }
    hold({ pending: `Setting aside until ${choice.until}`, done: `Set aside until ${choice.until}`, icon: AlarmClock, tone: 'muted', returns: true },
      () => today.hold(itemRef, choice.id, choice.time, pullRef));
  };
  return <>
    <Button variant="ghost" size="sm" type="button" className={buttonClass} aria-label="Later" aria-haspopup="menu" aria-expanded={menu !== null} title="Set it aside, and choose when it comes back"
      onClick={event => setMenu(event.currentTarget.getBoundingClientRect())}>
      <AlarmClock size={14} aria-hidden="true" /><span>Later</span>
    </Button>
    {menu !== null && <ChoiceMenu anchor={menu} label="Show again" options={[...holdChoices(canPush, checks, today.agenda?.calendar ?? null, Date.now()), ...more]}
      hint={choice => choice.hint} onPick={holdFor} onClose={() => setMenu(null)} />}
  </>;
}
