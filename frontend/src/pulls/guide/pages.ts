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
import type { GuideCue, GuideExchange, GuideLesson, GuideMoment, GuideScene } from './contracts';
import { comparedExamples } from './diagramLayout';

/** Cover, contents and the page before the first chapter. */
const FRONT = 3;

/**
 * Where everything is in a guide's book. Pages count from 1: an odd page is on the right and an even one on the left, so each chapter's
 * two pages face each other and the last page is the back cover.
 */
export function guidePages(chapters: number) {
  const back = FRONT + 1 + 2 * chapters;
  return { cover: 1, contents: 2, before: FRONT, sources: back, source: back + 1, questions: back + 2, notes: back + 3, recall: back + 4, last: back + 4 };
}

export const chapterPage = (chapter: number) => FRONT + 1 + 2 * chapter;

/** The chapter on a page, or -1 on any other page. */
export function chapterAt(page: number, chapters: number): number {
  return page < chapterPage(0) || page >= chapterPage(chapters) ? -1 : Math.floor((page - chapterPage(0)) / 2);
}

/** A spread is an even page and the odd one after it; the cover and the back cover each have one alone. */
export const spreadOf = (page: number) => Math.floor(page / 2);

/** The page a turn leads to: one page with a single page in view, else the left page of the next spread. */
export function turnTo(page: number, direction: -1 | 1, last: number, single: boolean): number {
  const next = single ? page + direction : Math.max(1, (spreadOf(page) + direction) * 2);
  return Math.max(1, Math.min(last, next));
}

/** A comparison of two examples is drawn across its chapter's two pages, one example on each. */
export const acrossPages = (scene: GuideScene) => comparedExamples(scene) !== null;

/** An idea's name in its chapter's list; an older guide's ideas have none, so theirs start as their text does. */
export function ideaTitle(cue: GuideCue): string {
  if (cue.title !== null) return cue.title;
  const sentence = cue.caption.split(/(?<=[.!?。！？])\s/)[0].replace(/[.。]$/, '');
  return sentence.length <= 60 ? sentence : sentence.slice(0, 60).replace(/\s+\S*$/, '') + '…';
}

/** Where the written chapters use a source, in reading order. */
export function usesOf(lesson: GuideLesson, source: string): { chapter: number; idea: number; title: string }[] {
  return lesson.chapters.flatMap(({ key }, chapter) => (lesson.scenes.find(scene => scene.key === key)?.cues ?? [])
    .flatMap((cue, idea) => cue.sources.includes(source) ? [{ chapter, idea, title: ideaTitle(cue) }] : []));
}

/** The files the written chapters quote. */
export function quotedFiles(lesson: GuideLesson): Set<string> {
  const used = new Set(lesson.scenes.flatMap(scene => scene.cues.flatMap(cue => cue.sources)));
  return new Set(lesson.evidence.filter(item => item.kind !== 'description' && used.has(item.id)).map(item => item.path));
}

/** The question whose closer look a scene is, followed back to the chapter it was asked in. */
export function detourOf(lesson: GuideLesson, scene: string): GuideExchange | undefined {
  return lesson.exchanges.find(exchange => exchange.scene?.key === scene);
}

/** Where a question was asked or a note was written, as the book names it, and the page that shows it. */
export function placeOf(lesson: GuideLesson, moment: GuideMoment): { page: number; name: string } {
  const pages = guidePages(lesson.chapters.length);
  const evidence = lesson.evidence.find(item => item.id === moment.source);
  if (evidence) {
    const file = evidence.kind === 'description' ? 'the description' : evidence.path.split('/').at(-1);
    return { page: pages.source, name: moment.line === undefined ? String(file) : `line ${moment.line} of ${file}` };
  }
  const detour = detourOf(lesson, moment.scene);
  const scene = detour?.scene ?? lesson.scenes.find(item => item.key === moment.scene);
  const cue = scene?.cues.findIndex(item => item.id === moment.cue) ?? -1;
  const edge = scene?.cues[cue]?.edges.find(item => item.id === moment.selected);
  const thing = edge ? edge.label ?? `${edge.from} to ${edge.to}` : scene?.nodes.find(item => item.id === moment.selected)?.label;
  if (detour) return { page: placeOf(lesson, detour.moment).page, name: `the closer look, ${thing ?? `idea ${cue + 1}`}` };
  const chapter = lesson.chapters.findIndex(item => item.key === moment.scene);
  return { page: chapterPage(Math.max(0, chapter)) + (thing === undefined ? 0 : 1), name: thing ?? `idea ${cue + 1}` };
}

export const placeName = ({ page, name }: ReturnType<typeof placeOf>) => `Page ${page}, ${name}`;

export function sourceLabel(item: GuideLesson['evidence'][number]) {
  if (item.kind === 'description') return 'PR description';
  return (item.path.split('/').at(-1) || item.kind) + ' · ' + (item.startLine === item.endLine ? item.startLine : item.startLine + '–' + item.endLine);
}
