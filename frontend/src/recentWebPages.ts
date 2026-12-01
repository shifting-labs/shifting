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
import { labPage } from '@shifting/lab/main';
import type { RecentWebPage } from './types';
import { faviconUrl, normalizeWebAddress } from './webAddress';

const RETENTION_MS = 3 * 86_400_000;
const MAX_PAGES = 100;

// ponytail: the usual names only. A sign-in page or secret under another name, or a secret in the path itself, is
// still saved; the file is private to this user and drops it after three days. Extend these when one shows up.
const SIGN_IN_HOST = /(?:^|\.)(?:accounts|auth|login|signin|sso)\./i;
const SIGN_IN_PATH = /\/(?:log[-_]?in|log[-_]?out|sign[-_]?in|sign[-_]?out|sso|saml2?|authorize|two-factor|2fa|mfa)(?:[/.]|$)/i;
const SECRET_PARAMETER = /[?&#](?:[^?&#=]*(?:token|secret|password|signature)[^?&#=]*|code|otp|sig|jwt|samlrequest|samlresponse)=/i;

/** Reopening a sign-in step leads nowhere, an address holding a secret must not be saved, and a Lab address changes with every launch. */
function saves(address: string): boolean {
  try {
    const { hostname, pathname, search, hash } = new URL(normalizeWebAddress(address));
    return labPage(address) === null && !SIGN_IN_HOST.test(hostname) && !SIGN_IN_PATH.test(pathname) && !SECRET_PARAMETER.test(search + hash);
  }
  catch { return false; }
}

/** The same page at another heading keeps its title; a site that routes by hash, such as Gmail, changes it. */
function samePage(left: RecentWebPage, right: RecentWebPage): boolean {
  return left.url === right.url || (left.title === right.title && left.url.split('#')[0] === right.url.split('#')[0]);
}

function savedPages(value: unknown): RecentWebPage[] {
  if (!Array.isArray(value)) return [];
  return value.flatMap((item: unknown) => {
    if (!item || typeof item !== 'object') return [];
    const { url, title, favicon, visitedAt } = item as Record<string, unknown>;
    if (typeof url !== 'string' || !saves(url) || typeof title !== 'string' || typeof visitedAt !== 'string') return [];
    return [{ url, title, favicon: faviconUrl(favicon), visitedAt }];
  });
}

/** Replaces the file whole, readable by this user alone. */
export function writePrivateJson(file: string, value: unknown): void {
  fs.writeFileSync(`${file}.tmp`, JSON.stringify(value), { mode: 0o600 });
  fs.chmodSync(`${file}.tmp`, 0o600);
  fs.renameSync(`${file}.tmp`, file);
}

/** The web pages opened in the last three days, newest first, kept only on this Mac. */
export class RecentWebPages {
  private pages: RecentWebPage[] | null = null;

  constructor(private readonly storagePath: () => string) {}

  list(): RecentWebPage[] {
    const saved = this.pages ??= this.read();
    const oldest = Date.now() - RETENTION_MS;
    const pages = saved.filter(page => Date.parse(page.visitedAt) > oldest);
    if (pages.length < saved.length) this.keep(pages);
    return pages;
  }

  add(visited: Omit<RecentWebPage, 'visitedAt'>): void {
    if (!saves(visited.url)) return;
    const page = { ...visited, visitedAt: new Date().toISOString() };
    this.keep([page, ...this.list().filter(saved => !samePage(saved, page))].slice(0, MAX_PAGES));
  }

  /** Throws when the file keeps its pages, so nothing looks cleared that is not. */
  clear(): void {
    writePrivateJson(this.storagePath(), []);
    this.pages = [];
  }

  private keep(pages: RecentWebPage[]): void {
    this.pages = pages;
    try { writePrivateJson(this.storagePath(), pages); }
    catch (error) { console.warn('Unable to save recent web pages', error); }
  }

  private read(): RecentWebPage[] {
    try { return savedPages(JSON.parse(fs.readFileSync(this.storagePath(), 'utf8'))); }
    catch (error) {
      if ((error as NodeJS.ErrnoException).code !== 'ENOENT') console.warn('Unable to read recent web pages', error);
      return [];
    }
  }
}
