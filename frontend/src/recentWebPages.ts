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
import { FIRST_SPACE } from './browserSpaces';
import { writePrivateJson } from './privateFile';
import type { RecentWebPage } from './types';
import { faviconUrl, normalizeWebAddress } from './webAddress';

const RETENTION_MS = 30 * 86_400_000;
// ponytail: the whole file is rewritten on each visit; at this cap that is about a megabyte.
const MAX_PAGES = 5_000;

// ponytail: the usual names only. A sign-in page or secret under another name, or a secret in the path itself, is
// still saved; the file is private to this user and drops it after 30 days. Extend these when one shows up.
const SIGN_IN_HOST = /(?:^|\.)(?:accounts|auth|login|signin|sso)\./i;
const SIGN_IN_PATH = /\/(?:log[-_]?in|log[-_]?out|sign[-_]?in|sign[-_]?out|sso|saml2?|authorize|two-factor|2fa|mfa)(?:[/.]|$)/i;
const SECRET_PARAMETER = /[?&#](?:[^?&#=]*(?:token|secret|password|signature)[^?&#=]*|code|otp|sig|jwt|samlrequest|samlresponse)=/i;

/** Reopening a sign-in step leads nowhere, and an address holding a secret must not be saved. */
export function safeToKeep(address: string): boolean {
  try {
    const { hostname, pathname, search, hash } = new URL(normalizeWebAddress(address));
    return !SIGN_IN_HOST.test(hostname) && !SIGN_IN_PATH.test(pathname) && !SECRET_PARAMETER.test(search + hash);
  }
  catch { return false; }
}

/** Whether the address names a sign-in step, which Ask never reads. */
export function signInAddress(address: string): boolean {
  try {
    const { hostname, pathname } = new URL(address);
    return SIGN_IN_HOST.test(hostname) || SIGN_IN_PATH.test(pathname);
  }
  catch { return false; }
}

/** The address without the one-time codes and tokens History leaves out, so Ask never sends one. */
export function withoutSecrets(address: string): string {
  const url = new URL(address);
  for (const name of [...new Set(url.searchParams.keys())]) {
    if (SECRET_PARAMETER.test(`?${name}=`)) url.searchParams.delete(name);
  }
  if (SECRET_PARAMETER.test(url.hash)) url.hash = '';
  return url.href;
}

/** The same page at another heading keeps its title; a site that routes by hash, such as Gmail, changes it. */
function samePage(left: RecentWebPage, right: RecentWebPage): boolean {
  return left.spaceId === right.spaceId
    && (left.url === right.url || (left.title === right.title && left.url.split('#')[0] === right.url.split('#')[0]));
}

/** History keeps one line per page per day on this Mac's calendar. */
function sameDay(left: string, right: string): boolean {
  return new Date(left).toDateString() === new Date(right).toDateString();
}

function savedPages(value: unknown): RecentWebPage[] {
  if (!Array.isArray(value)) return [];
  return value.flatMap((item: unknown) => {
    if (!item || typeof item !== 'object') return [];
    const { url, title, favicon, visitedAt, spaceId } = item as Record<string, unknown>;
    if (typeof url !== 'string' || !safeToKeep(url) || typeof title !== 'string' || typeof visitedAt !== 'string') return [];
    // Pages saved before spaces existed were all in the first space's session.
    return [{ url, title, favicon: faviconUrl(favicon), visitedAt, spaceId: typeof spaceId === 'string' ? spaceId : FIRST_SPACE }];
  });
}

/** Which visits to clear: those since a time, those in one space, or both. */
export type HistoryRange = { since: string | null; spaceId: string | null };

/** The web pages visited in the last 30 days, newest first, kept only on this Mac. */
export class RecentWebPages {
  private pages: RecentWebPage[] | null = null;

  constructor(private readonly storagePath: () => string, private readonly limit = MAX_PAGES) {}

  list(): RecentWebPage[] {
    const saved = this.pages ??= this.read();
    const oldest = Date.now() - RETENTION_MS;
    const pages = saved.filter(page => Date.parse(page.visitedAt) > oldest);
    if (pages.length < saved.length) this.keep(pages);
    return pages;
  }

  add(visited: Omit<RecentWebPage, 'visitedAt'>): void {
    if (!safeToKeep(visited.url)) return;
    const page = { ...visited, visitedAt: new Date().toISOString() };
    this.keep([page, ...this.list().filter(saved => !samePage(saved, page) || !sameDay(saved.visitedAt, page.visitedAt))].slice(0, this.limit));
  }

  /** Throws when the file keeps its pages, so nothing looks cleared that is not. */
  clear({ since, spaceId }: HistoryRange = { since: null, spaceId: null }): void {
    const from = since === null ? -Infinity : Date.parse(since);
    const kept = this.list().filter(page => Date.parse(page.visitedAt) < from || (spaceId !== null && page.spaceId !== spaceId));
    writePrivateJson(this.storagePath(), kept);
    this.pages = kept;
  }

  private keep(pages: RecentWebPage[]): void {
    this.pages = pages;
    try { writePrivateJson(this.storagePath(), pages); }
    catch (error) { console.warn('Unable to save web history', error); }
  }

  private read(): RecentWebPage[] {
    try { return savedPages(JSON.parse(fs.readFileSync(this.storagePath(), 'utf8'))); }
    catch (error) {
      if ((error as NodeJS.ErrnoException).code !== 'ENOENT') console.warn('Unable to read web history', error);
      return [];
    }
  }
}
