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
import { useEffect, useRef, useState } from 'react';
import { errorMessage } from '../errorMessage';
import type { AgentReviewDto, ReviewFindingDto } from '../pulls/agent-review/contracts';
import { draftItemFor, findingPublication, findingReviewText, messagesFor, queued } from '../pulls/agent-review/model';
import type { FindingActions } from '../pulls/agent-review/ReviewFindingCard';
import { YOU, keepWords, keptWords, useWordsRevision } from './commentWords';

/** How long typing rests before an edit goes to the user's review. */
const SAVE_MS = 600;

/** The words of a comment are kept under its review and its own id. */
export const wordsKey = (review: AgentReviewDto, finding: ReviewFindingDto): string => `${review.id}:${finding.id}`;

/** Where a comment stands with the user's review, as its list row and its open card both say. */
export function findingStanding(review: AgentReviewDto, finding: ReviewFindingDto) {
  const publication = findingPublication(review, finding);
  const item = draftItemFor(review.draft, finding.id);
  const posted = publication.kind === 'published' || review.draft?.postedSummaryFindingIds.includes(finding.id) === true;
  const sending = publication.kind === 'sending' || publication.kind === 'uncertain';
  const messages = messagesFor(review, finding.id);
  const asked = messages.filter(message => message.author === 'USER');
  const responding = review.state === 'OPEN' && (review.activeTurn?.state === 'ACCEPTED' || review.activeTurn?.state === 'RUNNING')
    && asked.some(message => message.turnId === review.activeTurn?.id && !queued(review, message));
  const waits = review.state === 'OPEN' && asked.some(message => queued(review, message));
  const developer = asked.filter(message => message.developerTaskId != null).at(-1);
  const developing = developer?.developerAnswering === true;
  // Its turn ended, and nothing of it is here.
  const unanswered = developer !== undefined && !developing
    && !messages.some(message => message.author === 'AGENT' && message.developerTaskId === developer.developerTaskId && Date.parse(message.createdAt) >= Date.parse(developer.createdAt));
  return {
    item, posted, sending, messages, responding, waits, developing, unanswered,
    included: publication.kind === 'draft' || publication.kind === 'inReviewText',
    publishable: publication.kind === 'publishable',
    blocked: publication.kind === 'blocked' ? publication.reason : null,
    uncertain: publication.kind === 'uncertain',
  };
}

/** An edit the user's review has a newer wording for, so it must not replace that one unseen. */
export type EditProblem = { finding: ReviewFindingDto; why: string | null; theirs: string | null };

/**
 * Saves the edits of comments in the user's review once typing rests, also after their card closed. An edit began from the wording the
 * review had then; when the review has another one by now, it is not saved until the user chose.
 */
export function useSavedEdits({ review, findings, busy, onEditDraft }: {
  review: AgentReviewDto;
  findings: readonly ReviewFindingDto[];
  /** Another action is at work; the edit waits for what it leaves. */
  busy: boolean;
  onEditDraft: FindingActions['onEditDraft'];
}): { problem: EditProblem | null; retry: () => void } {
  useWordsRevision();
  const [saving, setSaving] = useState<{ key: string; text: string } | null>(null);
  const [failed, setFailed] = useState<{ key: string; text: string; version: number; why: string } | null>(null);
  const version = review.draft?.version ?? 0;
  const edits = findings.flatMap(finding => {
    const key = wordsKey(review, finding);
    const words = keptWords(key);
    const item = draftItemFor(review.draft, finding.id);
    if (words === null || words.base === null || item === null || item.published || item.publication != null) return [];
    // A review keeps its comments without the spaces around them.
    return [{ finding, key, base: words.base, text: words.versions[words.at].text.trim(), item }];
  });
  // While an edit is being saved, the review can already show it.
  const conflict = edits.find(edit => edit.item.body !== edit.base && edit.item.body !== edit.text
    && !(saving?.key === edit.key && saving.text === edit.item.body));
  const next = edits.find(edit => edit.item.body === edit.text || edit.item.body === edit.base && edit.text !== ''
    // Once the review changed, what it refused before can be saved.
    && !(failed?.key === edit.key && failed.text === edit.text && failed.version === version));
  const save = () => {
    if (next === undefined || saving !== null) return;
    const { finding, key, text, item } = next;
    const done = () => {
      const now = keptWords(key);
      // Typed on meanwhile, the rest is an edit of what was just saved.
      if (now !== null) keepWords(key, { ...now, base: now.versions[now.at].text.trim() === text ? null : text });
      setFailed(null);
    };
    if (item.body === text) { done(); return; }
    setSaving({ key, text });
    void onEditDraft(finding, text, version)
      .then(done, (cause: unknown) => setFailed({ key, text, version, why: errorMessage(cause) }))
      .finally(() => setSaving(null));
  };
  const latest = useRef(save);
  useEffect(() => { latest.current = save; });
  const waiting = next === undefined || saving !== null || busy ? null : JSON.stringify([next.key, next.text, next.item.body]);
  useEffect(() => {
    if (waiting === null) return;
    const timer = window.setTimeout(() => latest.current(), SAVE_MS);
    return () => window.clearTimeout(timer);
  }, [waiting]);
  // A card that closes before typing rested still saves the edit.
  useEffect(() => () => latest.current(), []);
  const unsaved = failed === null ? undefined : edits.find(edit => edit.key === failed.key && edit.text === failed.text);
  return {
    problem: conflict !== undefined ? { finding: conflict.finding, why: null, theirs: conflict.item.body }
      : unsaved !== undefined && failed !== null ? { finding: unsaved.finding, why: failed.why, theirs: null } : null,
    retry: () => setFailed(null),
  };
}

/** Uses the wording the review has, or keeps the user's and lets it replace that one, now that they have seen it. */
export function settleEdit(key: string, theirs: string, mine: boolean): void {
  const words = keptWords(key);
  if (words === null) return;
  if (mine) { keepWords(key, { ...words, base: theirs }); return; }
  const at = words.versions.findIndex(each => each.text.trim() === theirs);
  keepWords(key, at >= 0 ? { ...words, at, base: null } : { versions: [...words.versions, { by: YOU, text: theirs }], at: words.versions.length, base: null });
}

/** The words in a comment's box, open or not. */
export function boxText(review: AgentReviewDto, finding: ReviewFindingDto): string {
  const item = draftItemFor(review.draft, finding.id);
  const words = keptWords(wordsKey(review, finding));
  return words !== null && (item === null || words.base !== null) ? words.versions[words.at].text : item?.body ?? findingReviewText(finding);
}

/** A comment's words in the list: what posts with the user's review, else what its box holds. */
export function listedText(review: AgentReviewDto, finding: ReviewFindingDto): string {
  const item = draftItemFor(review.draft, finding.id);
  if (item !== null) return item.body;
  const words = keptWords(wordsKey(review, finding));
  return words === null ? findingReviewText(finding) : words.versions[words.at].text;
}
