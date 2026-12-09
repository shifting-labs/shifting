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

/** Someone in a Slack conversation the reply can mention. */
export type SlackPerson = { id: string; name: string };

/**
 * The @word the caret ends: where it starts, what follows the @, and whether it is all the box holds, which is the only place the
 * Assistant is offered.
 */
export function mentionAt(text: string, caret: number): { start: number; query: string; alone: boolean } | null {
  const before = text.slice(0, caret);
  const match = /(^|\s)@([^\s@]*)$/.exec(before);
  if (match === null) return null;
  const start = caret - match[2].length - 1;
  return { start, query: match[2].toLowerCase(), alone: before.slice(0, start).trim() === '' && text.slice(caret).trim() === '' };
}

/** Whether the Assistant fits what follows the @. */
export const offersAssistant = (query: string): boolean => 'assistant'.startsWith(query);

/** The people whose name, or a word of it, starts with what follows the @. */
export function mentionPeople(people: SlackPerson[], query: string): SlackPerson[] {
  return people.filter(person => person.name.toLowerCase().split(/\s+/).some(word => word.startsWith(query)));
}

/** Each person once, in the order they wrote. */
export function peopleIn(posts: { authorId: string; authorName: string }[]): SlackPerson[] {
  const seen = new Map<string, SlackPerson>();
  posts.forEach(post => { if (!seen.has(post.authorId)) seen.set(post.authorId, { id: post.authorId, name: post.authorName }); });
  return [...seen.values()];
}

/** The reply as Slack takes it: each picked name becomes Slack's own mention, so its person is notified. */
export function withMentions(text: string, picked: SlackPerson[]): string {
  // A longer name first, so one that starts another is not replaced inside it.
  return [...picked].sort((one, other) => other.name.length - one.name.length)
    .reduce((reply, person) => reply.split(`@${person.name}`).join(`<@${person.id}>`), text);
}
