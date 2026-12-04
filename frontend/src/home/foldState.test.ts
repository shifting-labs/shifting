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
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { MAX_ITEMS, foldAll, openFolds, parseFolds, resetFolds, setFold } from './foldState';

const stored = new Map<string, string>();

beforeEach(() => {
  stored.clear();
  Object.assign(globalThis, { window: { localStorage: { getItem: (key: string) => stored.get(key) ?? null, setItem: (key: string, value: string) => stored.set(key, value) } } });
  resetFolds();
});

afterEach(() => {
  Reflect.deleteProperty(globalThis, 'window');
  resetFolds();
});

describe('Which folds a card keeps open', () => {
  it('keeps each item’s open folds on this Mac, so they are open again after a restart', () => {
    setFold('pr:owner/repo#7', 'description', true);
    setFold('pr:owner/repo#7', 'comments', true);
    setFold('pr:owner/repo#8', 'files', true);
    resetFolds();
    expect(openFolds('pr:owner/repo#7')).toEqual(['description', 'comments']);
    expect(openFolds('pr:owner/repo#8')).toEqual(['files']);
  });

  it('forgets an item once its last fold closes, and Fold all closes them all', () => {
    setFold('pr:owner/repo#7', 'description', true);
    setFold('pr:owner/repo#7', 'description', false);
    expect(parseFolds(stored.get('shifting.home-folds') ?? null).has('pr:owner/repo#7')).toBe(false);
    setFold('pr:owner/repo#8', 'description', true);
    setFold('pr:owner/repo#8', 'comments', true);
    foldAll('pr:owner/repo#8');
    expect(openFolds('pr:owner/repo#8')).toEqual([]);
  });

  it('keeps only the items changed last', () => {
    for (let at = 0; at <= MAX_ITEMS; at += 1) setFold(`pr:owner/repo#${at}`, 'description', true);
    expect(openFolds('pr:owner/repo#0')).toEqual([]);
    expect(openFolds(`pr:owner/repo#${MAX_ITEMS}`)).toEqual(['description']);
    expect(parseFolds(stored.get('shifting.home-folds') ?? null).size).toBe(MAX_ITEMS);
  });

  it('reads past anything malformed', () => {
    expect([...parseFolds('[["pr:a#1",["description"]],["pr:b#2","comments"],[3,["files"]],"x"]')]).toEqual([['pr:a#1', ['description']]]);
    expect(parseFolds('not json').size).toBe(0);
    expect(parseFolds(null).size).toBe(0);
  });
});
