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
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { StarredPages } from './starredPages';
import type { StarCard, StarredPage } from './types';

let file: string;
beforeEach(() => { file = path.join(fs.mkdtempSync(path.join(os.tmpdir(), 'shifting-starred-')), 'starred-pages.json'); });
afterEach(() => {
  vi.useRealTimers();
  fs.rmSync(path.dirname(file), { recursive: true, force: true });
});

const task = (id: string): StarCard => ({ target: { kind: 'task', workspaceId: 'w1', taskId: id }, title: `Task ${id}`, meta: 'owner/repo' });
const keys = (store: StarredPages) => store.list().slots.map(slot => slot?.key ?? null);

it('fills the first empty slot, keeps places across launches, and refuses a ninth page', () => {
  const store = new StarredPages(() => file);
  for (const id of ['1', '2', '3']) expect(store.add(task(id))).toEqual({ full: false });
  store.remove('task:w1:2');
  store.add({ target: { kind: 'page', page: 'gmail' }, title: 'Gmail', meta: 'Work' });
  expect(keys(store).slice(0, 3)).toEqual(['task:w1:1', 'page:gmail', 'task:w1:3']);
  expect(store.add(task('1'))).toEqual({ full: false });
  expect(keys(store).filter(Boolean)).toHaveLength(3);

  for (const id of ['4', '5', '6', '7', '8']) store.add(task(id));
  expect(store.add(task('9'))).toEqual({ full: true });
  expect(keys(new StarredPages(() => file))).toEqual(keys(store));
  expect(keys(store)).not.toContain('task:w1:9');
});

it('replaces a slot, moving a page starred elsewhere, and keeps the times Undo passes back', () => {
  vi.useFakeTimers({ now: new Date('2026-12-01T10:00:00Z') });
  const store = new StarredPages(() => file);
  store.add(task('1'));
  store.add(task('2'));
  const first = store.list().slots[0] as StarredPage;
  vi.setSystemTime(new Date('2026-12-10T10:00:00Z'));
  store.replace(0, task('3'));
  expect(store.list().slots[0]).toMatchObject({ key: 'task:w1:3', starredAt: '2026-12-10T10:00:00.000Z' });
  store.replace(0, first);
  expect(store.list().slots[0]).toEqual(first);
  store.replace(1, task('1'));
  expect(keys(store).slice(0, 2)).toEqual([null, 'task:w1:1']);
  expect(() => store.replace(8, task('4'))).toThrow();
});

it('a visit moves the opened time and takes the page\'s words; a refresh marks a page gone without a visit', () => {
  vi.useFakeTimers({ now: new Date('2026-12-01T10:00:00Z') });
  const store = new StarredPages(() => file);
  const pull: StarCard = { target: { kind: 'pull', repo: 'owner/repo', number: 12 }, title: 'Old title', meta: 'owner/repo #12', state: 'open' };
  store.add(pull);
  vi.setSystemTime(new Date('2026-12-09T10:00:00Z'));
  expect(store.visit({ ...pull, title: 'New title', author: { login: 'octo', avatarUrl: null } })).toBe(true);
  expect(store.list().slots[0]).toMatchObject({ title: 'New title', author: { login: 'octo' }, starredAt: '2026-12-01T10:00:00.000Z', openedAt: '2026-12-09T10:00:00.000Z' });
  expect(store.visit(task('5'))).toBe(false);

  expect(store.refresh('pull:owner/repo#12', { card: { ...pull, state: 'merged' }, gone: false })).toBe(true);
  expect(store.list().slots[0]).toMatchObject({ state: 'merged', openedAt: '2026-12-09T10:00:00.000Z' });
  expect(store.refresh('pull:owner/repo#12', { gone: true })).toBe(true);
  expect(store.list().slots[0]?.gone).toBe(true);
  expect(() => store.refresh('pull:owner/repo#12', { card: task('5') })).toThrow();
});

it('reads a broken file as empty and drops slots it can\'t read', () => {
  fs.writeFileSync(file, '{not json');
  expect(keys(new StarredPages(() => file))).toEqual(Array(8).fill(null));
  fs.writeFileSync(file, JSON.stringify({ slots: [
    { target: { kind: 'unknown' }, title: 'x', meta: '', starredAt: '2026-12-01T00:00:00Z', openedAt: '2026-12-01T00:00:00Z' },
    { target: { kind: 'workspace', workspaceId: 'w1' }, title: 'payments-service', meta: 'owner', starredAt: '2026-12-01T00:00:00Z', openedAt: '2026-12-01T00:00:00Z' },
  ] }));
  expect(keys(new StarredPages(() => file)).slice(0, 2)).toEqual([null, 'workspace:w1']);
  expect(() => new StarredPages(() => file).add({ target: { kind: 'page', page: 'jira' }, title: 'Jira' })).toThrow();
});
