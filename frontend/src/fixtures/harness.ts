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
import { errorMessage } from '../errorMessage';

/**
 * Renderer-side helpers shared by the *Browser.tsx fixtures.
 *
 * These run inside the packaged page, so nothing here may touch node or electron — browserFixture.ts
 * is the node half and cannot hold them.
 */

/**
 * Two frames, which is when React has committed and the browser has painted, then one message turn: a busy renderer
 * runs late frames back to back ahead of the message-channel tasks that carry React's scheduled renders, and a
 * message posted now runs after those. Fixtures may stub setTimeout, so this does not use it.
 */
export const settle = async (): Promise<void> => {
  await new Promise<void>(resolve => requestAnimationFrame(() => requestAnimationFrame(() => resolve())));
  await new Promise<void>(resolve => {
    const channel = new MessageChannel();
    channel.port1.onmessage = () => { channel.port1.close(); resolve(); };
    channel.port2.postMessage(null);
  });
};

/** Advance one application delay while rendering and unrelated timers keep running normally. */
export function controlTimers(delayMs: number) {
  const originalSet = window.setTimeout;
  const originalClear = window.clearTimeout;
  let id = 1_000_000;
  const timers = new Map<number, () => void>();
  window.setTimeout = ((handler: TimerHandler, delay?: number, ...args: unknown[]): number => {
    if (delay !== delayMs || typeof handler !== 'function') return originalSet(handler, delay, ...args);
    const key = ++id;
    timers.set(key, () => handler(...args));
    return key;
  }) as typeof window.setTimeout;
  window.clearTimeout = key => { if (typeof key === 'number' && timers.delete(key)) return; originalClear(key); };
  return {
    tick: () => { const due = [...timers.values()]; timers.clear(); due.forEach(run => run()); return due.length; },
    restore: () => { window.setTimeout = originalSet; window.clearTimeout = originalClear; timers.clear(); },
  };
}

/** The fixture window is hidden, which pauses the shared reads and polls; on screen the page is visible. Gives back the real values. */
export function showPage(): () => void {
  const saved = (['hidden', 'visibilityState'] as const).map(name => [name, Object.getOwnPropertyDescriptor(Document.prototype, name)] as const);
  Object.defineProperty(Document.prototype, 'hidden', { configurable: true, get: () => false });
  Object.defineProperty(Document.prototype, 'visibilityState', { configurable: true, get: () => 'visible' });
  return () => saved.forEach(([name, descriptor]) => { if (descriptor !== undefined) Object.defineProperty(Document.prototype, name, descriptor); });
}

export function assert(condition: unknown, message: string): asserts condition {
  if (!condition) throw new Error(message);
}

/** Settles until the condition holds: a load that chains requests and effects can outlast one settle on a slow machine. */
export async function until(condition: () => boolean, message: string): Promise<void> {
  for (let frame = 0; frame < 120 && !condition(); frame++) await settle();
  assert(condition(), message);
}

/** Sets a controlled textarea or input the way a user would, so React sees the change. */
export function changeInput(input: HTMLTextAreaElement | HTMLInputElement, value: string): void {
  Object.getOwnPropertyDescriptor(Object.getPrototypeOf(input), 'value')?.set?.call(input, value);
  input.dispatchEvent(new Event('input', { bubbles: true }));
}

export function element<T extends Element = HTMLElement>(selector: string, root: ParentNode = document, message = `Missing ${selector}`): T {
  const found = root.querySelector<T>(selector);
  assert(found !== null, message);
  return found;
}

export function button(label: string, root: ParentNode = document, message = `Missing button: ${label}`): HTMLButtonElement {
  const found = [...root.querySelectorAll<HTMLButtonElement>('button')]
    .find(candidate => candidate.textContent?.trim() === label || candidate.getAttribute('aria-label') === label);
  assert(found !== undefined, message);
  return found;
}

/** A task chip's task name, which its label gives after the task's part ("Dev · Fix the parser · Running"). */
export function workChipName(chip: Element): string {
  return chip.getAttribute('aria-label')?.split(' · ')[1] ?? '';
}

/** A work-list row by its title: an item's, or a task chip's by its task's name. */
export function workRow(title: string, root: ParentNode = document, message = `Missing work row: ${title}`): HTMLElement {
  const found = [...root.querySelectorAll<HTMLElement>('.slate-witem-main, .slate-wchip')]
    .find(row => (row.classList.contains('slate-wchip') ? workChipName(row) : row.querySelector('.slate-witem-text')?.textContent) === title);
  assert(found !== undefined, message);
  return found;
}

export function textButton(label: string, root: ParentNode = document, message = `Missing ${label} button`): HTMLButtonElement {
  const found = [...root.querySelectorAll<HTMLButtonElement>('button')].find(candidate => candidate.textContent === label);
  assert(found !== undefined, message);
  return found;
}

/** Runs in order and records each failure without preventing the next scenario from exercising its own setup. */
export async function runScenarios(
  scenarios: readonly (readonly [string, () => unknown])[],
  afterEach?: () => void | Promise<void>,
): Promise<{ name: string; error?: string }[]> {
  const results: { name: string; error?: string }[] = [];
  for (const [name, run] of scenarios) {
    try { await run(); results.push({ name }); }
    catch (error) { results.push({ name, error: errorMessage(error) }); }
    const cleanup = afterEach?.();
    if (cleanup) await cleanup;
  }
  return results;
}

/** Opens the menu of the pull request's header, or of its task's bar, and finds a choice in it. */
export async function headerChoice(label: string, root: ParentNode = document): Promise<HTMLButtonElement> {
  const heads = [...root.querySelectorAll<HTMLElement>('.work-head, .task-bar')].filter(candidate => candidate.offsetHeight > 0);
  assert(heads.length > 0, 'The page has no header');
  const choice = () => [...document.querySelectorAll<HTMLButtonElement>('.atn-menu__item')].find(item => item.querySelector('.atn-menu__text')?.textContent === label);
  for (const head of heads) {
    if (choice() !== undefined) break;
    document.querySelector<HTMLElement>('.atn-menu-catcher')?.click();
    await settle();
    head.querySelector<HTMLButtonElement>('button[aria-label="More"]')?.click();
    await settle();
  }
  const found = choice();
  assert(found !== undefined, `The header's menu offers ${label}`);
  return found;
}

/** Closes a menu by pressing outside it. */
export const closeMenu = (): void => element<HTMLElement>('.atn-menu-catcher').click();
