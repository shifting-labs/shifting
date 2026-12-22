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
import { globSync, readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { compile } from '@tailwindcss/node';
import { expect, it } from 'vitest';

// Vite builds the app's styles with Tailwind's strict parser; a broken rule in any imported file blanks the whole window.
it('builds the app stylesheet with every file it imports', async () => {
  const path = resolve('src/index.css');
  await expect(compile(readFileSync(path, 'utf8'), { base: dirname(path), onDependency: () => {} })).resolves.toBeDefined();
}, 30_000);

/** The parts of a selector outside its brackets. */
function split(text: string, separator: RegExp): string[] {
  const parts = [''];
  let depth = 0;
  for (const char of text) {
    if ('(['.includes(char)) depth++;
    if (')]'.includes(char)) depth--;
    if (depth === 0 && separator.test(char)) parts.push('');
    else parts[parts.length - 1] += char;
  }
  return parts.map(part => part.trim()).filter(part => part !== '');
}

/** Whether every element a selector can end on is named by a class, an id or an attribute. */
function endsNamed(selector: string): boolean {
  const last = split(selector, /[\s>+~]/).at(-1) ?? '';
  const either = /^:(?:is|where)\((.*)\)$/s.exec(last);
  return either === null ? /[.#[]/.test(last.replace(/:[\w-]+\(.*\)/s, '')) : split(either[1], /,/).every(endsNamed);
}

/** Rules that look inside an element with :has() to style something else, and end on `*` or a bare tag. */
function wideRules(css: string): string[] {
  const wide: string[] = [];
  const parents: string[] = [];
  let text = '';
  for (const [token] of css.replace(/\/\*.*?\*\//gs, '').matchAll(/"[^"]*"|'[^']*'|[{};]|[^{};"']+/g)) {
    if (token === '{') {
      const rule = text.trim();
      for (const selector of rule.startsWith('@') ? [] : split(rule, /,/)) {
        const last = split(selector, /[\s>+~]/).at(-1) ?? '';
        const looksInside = parents.some(parent => parent.includes(':has(')) || selector.slice(0, -last.length).includes(':has(');
        if (looksInside && !last.startsWith('&') && !endsNamed(selector)) wide.push([...parents, selector].join(' { '));
      }
      parents.push(rule);
    }
    if (token === '}') parents.pop();
    text = '{};'.includes(token) ? '' : text + token;
  }
  return wide;
}

// Chromium keeps one list of what to restyle for all :has() rules. A single one that ends on `*` or a bare tag, on a page that is
// not even open, makes every typed key restyle the whole window, so these rules end in a class.
it('ends every rule behind a :has() in a class', () => {
  expect(wideRules('.a:has(> .b) > * {} .a:has(.b) :is(.c, .d svg) {} .a:has(.b) { & button {} & .c {} } @media print { .a:not(:hover, :has(.b)) i {} }'))
    .toEqual(['.a:has(> .b) > *', '.a:has(.b) :is(.c, .d svg)', '.a:has(.b) { & button', '@media print { .a:not(:hover, :has(.b)) i']);
  expect(wideRules('.a:has(.b) {} .a:has(.b) .c:not(.d) {} .a > :has(.b) {} .a svg, .a:has(.b) [data-c] {} .a:has(.b) { &:hover {} }')).toEqual([]);

  const files = globSync('{src,packages/ui/src,plugins/*/src}/**/*.css');
  expect(files.length).toBeGreaterThan(50);
  expect(files.flatMap(file => wideRules(readFileSync(file, 'utf8')).map(rule => `${file}: ${rule}`))).toEqual([]);
});

/** What styles any element by any other before it, as `> * + *` does. */
const afterAny = (css: string): string[] => css.replace(/\/\*.*?\*\//gs, '').match(/[^{};]*(?<![\w-])\*\s*[+~]\s*(?:\*|:(?!is\(|where\())[^{};]*(?=\{)/g)?.map(rule => rule.trim()) ?? [];

// One such rule, on a page that is not even open, makes each row added to a list restyle every row after it: a message in a long chat took a
// second. `> :where(:not(:first-child))` says the same without that.
it('never styles any element by just any before it', () => {
  expect(afterAny('.a > * + * {} .a > * + *::before {} .a * ~ :hover {}')).toEqual(['.a > * + *', '.a > * + *::before', '.a * ~ :hover']);
  expect(afterAny('.a > * + .b { margin: calc(1px + var(--c)) } .a + * {} .a > * + :is(.b, .c) {} .a > :where(:not(:first-child)) {}')).toEqual([]);

  expect(globSync('{src,packages/ui/src,plugins/*/src}/**/*.css').flatMap(file => afterAny(readFileSync(file, 'utf8')).map(rule => `${file}: ${rule}`))).toEqual([]);
});
