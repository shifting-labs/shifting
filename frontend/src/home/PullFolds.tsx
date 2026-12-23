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
import { useMemo, useState } from 'react';
import { BookOpen, History, MessageSquare } from 'lucide-react';
import { Button, Timeline as Rail, TimelineMore } from '@shifting/ui/slate';
import { plural } from '@shifting/ui/displayText';
import MarkdownBody, { markdownBlocks } from '../pulls/MarkdownBody';
import { useStoredPullRequest } from '../pulls/PullRequestStateIcon';
import { useHostingPresentation } from '../pulls/PullRequestWorkspace';
import type { AgendaTargetDto, PullRequestDto } from '../types';
import { useAsk, type CardAsk } from './askInCard';
import { Fold, Folds } from './Folds';
import { eventTime } from './HomeCard';
import { PullEventItem, PullParts, usePatchedActivity } from './PullActivity';
import { Scoped, whereOf } from './pullFiles';
import { pullEvents, type PullEvent } from './pullTimeline';
import { useStoredActivity, useStoredBrief, type StoredThread } from './storedThreads';
import '../css/decision-timeline.css';

/** How many of the newest events show before the earlier ones are asked for. */
const EVENTS = 8;

/**
 * A pull request's long parts on its card, each a fold that opens in place: its description, its activity, and the user's private
 * conversations about it. All of it is what a detail read stored; nothing here reaches the host.
 */
export function PullFolds({ item, target, talk }: { item: string; target: AgendaTargetDto; talk: CardAsk['talk'] }) {
  const where = whereOf(target);
  const pull = useStoredPullRequest(where?.repo ?? '', where?.number ?? null, where?.workspaceId, where?.accountId);
  const brief = useStoredBrief(where?.repo ?? '', where?.number ?? 0, where?.workspaceId, where?.accountId, pull?.updatedAt);
  const { activity } = useStoredActivity(target, where !== null, pull?.updatedAt);
  const said = useMemo(() => lastSaid(pullEvents({ pull, activity }), pull), [pull, activity]);
  const body = brief?.body.trim() ?? '';
  if (where === null || body === '' && said === null && talk.count === 0) return null;
  return (
    <Folds>
      {body !== '' && (
        <Fold item={item} name="description" icon={BookOpen} label="Description" hint={describe(body)}>
          {() => <div className="home-fold__description"><Scoped where={where}><MarkdownBody body={body} repository={where.repo} /></Scoped></div>}
        </Fold>
      )}
      {pull !== null && said !== null && (
        <Fold item={item} name="activity" icon={History} label="Activity" hint={said}>
          {() => <PullParts target={target}><PullRail pull={pull} activity={activity} /></PullParts>}
        </Fold>
      )}
      <TalkFold item={item} talk={talk} />
    </Folds>
  );
}

/** The talk a card keeps with agents about its item; nothing until there is one. */
export function TalkFold({ item, talk }: { item: string; talk: CardAsk['talk'] }) {
  return (
    <Fold item={item} name="talk" icon={MessageSquare} label="Conversations" count={talk.count} hint={talk.last ?? undefined}>
      {() => <div className="home-fold__talk">
        {talk.messages}
        <Button variant="ghost" size="sm" type="button" className="upfront-button home-fold__more" onClick={talk.open}>Continue</Button>
      </div>}
    </Fold>
  );
}

/** The pull request's events, oldest first, as its page draws them. */
function PullRail({ pull, activity }: { pull: PullRequestDto; activity: StoredThread[] }) {
  const viewer = useAsk().viewer?.login;
  const { server } = useHostingPresentation();
  const [patched, onUpdate] = usePatchedActivity(activity);
  const [all, setAll] = useState(false);
  const events = pullEvents({ pull, activity: patched });
  const hidden = all ? 0 : Math.max(0, events.length - EVENTS);
  return (
    <Rail className="decision-timeline" aria-label="Activity, oldest first">
      {hidden > 0 && <TimelineMore count={hidden} onClick={() => setAll(true)} />}
      {events.slice(hidden).map(event => <PullEventItem key={event.id} event={event} pull={pull} viewer={viewer} webBaseUrl={server?.webBaseUrl} onUpdate={onUpdate} plain />)}
    </Rail>
  );
}

/** What an event says in a few words; nothing for one that only changed how the pull request is kept, such as a label. */
function words(event: PullEvent): string | null {
  if (event.kind === 'opened') return 'opened it';
  if (event.kind === 'replies') return 'replied';
  const [{ eventType, payload }] = event.activities;
  switch (eventType) {
    case 'commented': case 'review_thread': return 'commented';
    case 'reviewed': return payload.state?.toUpperCase() === 'APPROVED' ? 'approved it' : payload.state?.toUpperCase() === 'CHANGES_REQUESTED' ? 'asked for changes' : 'reviewed it';
    case 'committed': return `pushed ${plural(event.activities.length, 'commit')}`;
    default: return null;
  }
}

/** The newest event in words, and whether an open pull request still waits for its first review, as the closed fold says it. */
export function lastSaid(events: readonly PullEvent[], pull: Pick<PullRequestDto, 'state'> | null): string | null {
  const last = events.findLast(event => words(event) !== null);
  if (last === undefined) return null;
  const reviewed = events.some(event => event.kind === 'group' && ['reviewed', 'review_thread'].includes(event.activities[0].eventType));
  return `${last.actor} ${words(last)} ${eventTime(last.at)}${reviewed || pull?.state?.toUpperCase() !== 'OPEN' ? '' : '. Nobody has reviewed it yet'}`;
}

/** How long a description is, and what besides words it holds. */
export function describe(body: string): string {
  const blocks = markdownBlocks(body);
  const count = body.replace(/```[\s\S]*?```/g, ' ').split(/\s+/).filter(word => /\w/.test(word)).length;
  const tables = blocks.filter(block => block.kind === 'table').length;
  const images = (body.match(/!\[[^\]]*\]\(|<img\b/gi) ?? []).length;
  return [plural(count, 'word'), ...tables > 0 ? [plural(tables, 'table')] : [], ...images > 0 ? [plural(images, 'image')] : []].join(' · ');
}
