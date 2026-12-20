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
import { describe, expect, it } from 'vitest';
import type { GuideCue, GuideLesson, GuideScene } from './contracts';
import { acrossPages, chapterAt, chapterPage, guidePages, ideaTitle, placeName, placeOf, quotedFiles, spreadOf, turnTo, usesOf } from './pages';

const cue: GuideCue = { id: 'one', title: 'Read the value', caption: 'Read it.', basis: 'code', sources: ['limit'], values: [], focus: ['value'], travel: [],
  edges: [{ id: 'route', from: 'value', to: 'check', label: 'Compare' }] };
const scene: GuideScene = { key: 'first', title: 'Trace it', layout: 'flow', cues: [cue, { ...cue, id: 'two', sources: ['limit', 'test'] }],
  nodes: [{ id: 'value', role: 'input', label: 'Value' }, { id: 'check', role: 'decision', label: 'Limit' }] };
const closer: GuideScene = { ...scene, key: 'detour-1', title: 'Smaller' };
const lesson: GuideLesson = {
  head: 'a', base: null, question: 'Which pass?', chapters: [{ key: 'first', title: 'First?' }, { key: 'second', title: 'Second?' }], scenes: [scene], gaps: [], notes: [], recall: '',
  moment: null, earlier: null,
  evidence: [{ id: 'pr', kind: 'description', path: 'PR', startLine: 1, endLine: 1, excerpt: 'Why' }, { id: 'limit', kind: 'code', path: 'src/limit.ts', startLine: 7, endLine: 8, excerpt: 'a\nb' },
    { id: 'test', kind: 'test-source', path: 'src/limit.test.ts', startLine: 1, endLine: 1, excerpt: 'c' }, { id: 'unused', kind: 'code', path: 'src/other.ts', startLine: 1, endLine: 1, excerpt: 'd' }],
  exchanges: [{ id: 'q', thread: 'q', moment: { scene: 'first', cue: 'two', progress: 1, selected: 'route' }, question: 'Why?', answer: 'So.', action: 'detour', sources: ['limit'], focus: [],
    scene: closer, takeaway: 'Compare.' }],
};

describe('Guide pages', () => {
  it('puts each chapter on two facing pages and ends on a back cover', () => {
    for (const chapters of [1, 4, 8]) {
      const pages = guidePages(chapters);
      expect(pages.last % 2).toBe(0);
      expect([pages.sources, pages.source].map(spreadOf)).toEqual([spreadOf(pages.sources), spreadOf(pages.sources)]);
      for (let chapter = 0; chapter < chapters; chapter++) {
        const page = chapterPage(chapter);
        expect([page % 2, chapterAt(page, chapters), chapterAt(page + 1, chapters)]).toEqual([0, chapter, chapter]);
      }
      expect([pages.before, pages.sources].map(page => chapterAt(page, chapters))).toEqual([-1, -1]);
    }
  });

  it('turns by spread or by page and stops at both covers', () => {
    expect([turnTo(1, 1, 12, false), turnTo(5, 1, 12, false), turnTo(5, -1, 12, false), turnTo(2, -1, 12, false), turnTo(12, 1, 12, false)]).toEqual([2, 6, 2, 1, 12]);
    expect([turnTo(1, 1, 12, true), turnTo(1, -1, 12, true), turnTo(12, 1, 12, true)]).toEqual([2, 1, 12]);
  });

  it('names an idea from its text when its guide is older than idea titles', () => {
    expect(ideaTitle(cue)).toBe('Read the value');
    expect(ideaTitle({ ...cue, title: null, caption: 'Compare with four. Then stop.' })).toBe('Compare with four');
    expect(ideaTitle({ ...cue, title: null, caption: 'A very long caption that keeps going without any stop for much more than one line' })).toBe('A very long caption that keeps going without any stop for…');
  });

  it('splits only a comparison of two separate examples across its pages', () => {
    const two: GuideScene = { ...scene, layout: 'comparison', nodes: ['a', 'b', 'c', 'd'].map(id => ({ id, label: id, role: 'step' })),
      cues: [{ ...cue, edges: [{ id: 'x', from: 'a', to: 'b' }, { id: 'y', from: 'c', to: 'd' }] }] };
    expect([acrossPages(two), acrossPages({ ...two, layout: 'flow' }), acrossPages({ ...scene, layout: 'comparison' })]).toEqual([true, false, false]);
  });

  it('says where something was asked, also inside a closer look, and where a source is used', () => {
    const name = (moment: Parameters<typeof placeOf>[1]) => placeName(placeOf(lesson, moment));
    expect(name({ scene: 'first', cue: 'two', progress: 1 })).toBe('Page 4, idea 2');
    expect(name({ scene: 'first', cue: 'one', progress: 0, selected: 'check' })).toBe('Page 5, Limit');
    expect(name({ scene: 'first', cue: 'one', progress: 0, selected: 'route' })).toBe('Page 5, Compare');
    expect(name({ scene: 'first', cue: 'one', progress: 0, source: 'limit', line: 8 })).toBe('Page 9, line 8 of limit.ts');
    expect(name({ scene: 'detour-1', cue: 'one', progress: 0 })).toBe('Page 5, the closer look, idea 1');
    expect(usesOf(lesson, 'test')).toEqual([{ chapter: 0, idea: 1, title: 'Read the value' }]);
    expect([...quotedFiles(lesson)]).toEqual(['src/limit.ts', 'src/limit.test.ts']);
  });
});
