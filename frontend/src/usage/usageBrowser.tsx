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
import { createRoot } from 'react-dom/client';
import { flushSync } from 'react-dom';
import UsagePage from './UsagePage';
import type { ProviderUsageDto, ProviderUsageWindowDto, TokenUsageDto } from '../types';
import { assert, settle, element } from '../fixtures/harness';
import '../css/tailwind.css';
import '../css/base.css';
import '../css/settings-window.css';

let calls = 0;
const reads = () => calls;
const opened: string[] = [];
const now = Date.now();
const at = (hours: number) => new Date(now + hours * 3_600_000).toISOString();
const limit = (id: string, label: string, usedPercent: number, sinceHours: number, untilHours: number): ProviderUsageWindowDto => ({
  id, label, usedPercent, startsAt: at(-sinceHours), resetsAt: at(untilHours), amount: null,
  readings: [{ at: at(-sinceHours / 2), usedPercent: usedPercent / 3 }],
});
const usage = (accountId: string, plan: string | null, windows: ProviderUsageWindowDto[], message: string | null = null): ProviderUsageDto => ({
  accountId, plan, checkedAt: new Date().toISOString(), message, balances: [], windows,
});
const work = 'claude-account-11111111-1111-4111-8111-111111111111';
const apiKey = 'api-key-22222222-2222-4222-8222-222222222222';
const tokens: TokenUsageDto = {
  models: ['opus-id', 'codex-id', 'sonnet-id'],
  days: Array.from({ length: 30 }, (_, day) => ({ date: `2026-11-${String(day + 1).padStart(2, '0')}`, tokens: [day * 300_000, day * 200_000, day * 100_000, 50_000] })),
  hours: Array.from({ length: 7 }, (_, day) => ({ date: `2026-11-${24 + day}`, tokens: Array.from({ length: 24 }, (_, hour) => hour >= 9 && hour <= 18 ? (hour + day) * 40_000 : 0) })),
};

export async function run() {
  window.bridge = {
    openInAppBrowser: async (url: string) => { opened.push(url); },
    getUsageAccounts: async () => [{ id: 'codex', label: 'Codex' }, { id: 'claude', label: 'Claude' }, { id: work, label: 'Claude · Work' }, { id: apiKey, label: 'DeepSeek · ds-001' }],
    getProviderUsage: async (accountId: string) => {
      calls++;
      if (accountId === apiKey) return { ...usage(accountId, null, []), balances: [{ amount: 12.3456, currency: 'USD' }] };
      if (accountId === work) return usage(accountId, null, [], 'This account does not expose usage limits.');
      return accountId === 'codex'
        ? usage(accountId, 'pro', [limit('five_hour', '5-hour', 22, 2, 3), limit('weekly', 'Weekly', 15, 50, 118)])
        : usage(accountId, 'max', [limit('five_hour', '5-hour', 34, 2.6, 2.4), limit('seven_day', 'Weekly · all models', 89, 122, 46), limit('opus', 'Weekly · Opus', 60, 122, 46)]);
    },
    getTokenUsage: async () => tokens,
    getDailyLearning: async () => ({ cap: 1_000_000, usedToday: 420_000 }),
    getModelSettings: async () => ({ agents: [], apiKeys: [], keyProviders: [],
      providers: [{ models: [{ id: 'opus-id', name: 'Opus 5.5' }, { id: 'codex-id', name: 'GPT-5.6-Codex' }, { id: 'sonnet-id', name: 'Sonnet 5.5' }] }] }),
  } as unknown as typeof window.bridge;
  const host = document.createElement('div');
  host.className = 'setw-scroll';
  host.style.height = '100vh';
  document.body.style.display = 'block';
  document.body.style.margin = '0';
  document.body.append(host);
  flushSync(() => createRoot(host).render(<UsagePage />));
  await settle();
  await settle();
  const page = element<HTMLElement>('.usage-page', document, 'Usage page did not render');
  const text = page.textContent ?? '';
  assert(element<HTMLElement>('h1', page, 'The page needs its heading').textContent === 'Usage', 'The page is called Usage');
  assert(reads() === 4, 'Every account must be read once when the page opens');
  assert(page.querySelectorAll('.usage-bu').length === 5, 'Each limit needs its own chart');
  assert(page.querySelectorAll('.usage-bu-used').length === 5, 'Each chart must draw the use so far');
  assert(text.includes('Out in 15h'), 'A limit over its pace must say when it runs out');
  assert(text.includes('≈55% at reset'), 'A limit that lasts must say where it ends');
  assert(text.includes('This account does not expose usage limits.'), 'Unavailable message is missing');
  assert(text.includes('DeepSeek') && text.includes('ds-001') && text.includes('$12.35'), 'API-key balance is missing');
  assert(page.querySelectorAll('.usage-pc').length === 7 * 24, 'Punchcard needs a cell per hour');
  assert(page.querySelectorAll('.usage-squares > span').length === 100, 'Model squares must add up to 100');
  assert(text.includes('Opus 5.5'), 'Models must be named from the catalog');
  const resets = [...page.querySelectorAll<HTMLButtonElement>('.usage-acct button')];
  assert(resets.length === 1 && resets[0].closest('.usage-acct')?.querySelector('.usage-aname')?.textContent === 'Claude', 'Only a Claude account with limits offers its resets');
  resets[0].click();
  assert(opened.join() === 'https://claude.ai/settings/usage', 'Check resets opens Claude’s usage page');
  checkLayout();
  return { abovePace: true, belowPace: true, unavailable: true, apiAlias: true };
}

export function checkLayout() {
  const scroll = element<HTMLElement>('.setw-scroll', document, 'Missing page scroller');
  const page = element<HTMLElement>('.usage-page', document, 'Missing page');
  assert(page.getBoundingClientRect().right <= innerWidth, 'The page leaves the window');
  assert(scroll.scrollWidth === scroll.clientWidth, 'The page overflows sideways');
  for (const button of page.querySelectorAll<HTMLElement>('.usage-acct button')) {
    assert(button.getBoundingClientRect().right <= element<HTMLElement>('.usage-acct:has(button)', page, 'Missing account').getBoundingClientRect().right, 'Check resets leaves its account’s column');
  }
  for (const label of page.querySelectorAll<HTMLElement>('.usage-bu-top > span, .usage-verdict')) {
    assert(label.scrollWidth <= label.clientWidth + 1, `The chart cuts off ${label.textContent}`);
  }
  return true;
}
