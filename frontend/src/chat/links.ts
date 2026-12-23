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
import type { ChatMessage } from '@shifting/remote/contracts';
import { shortSha } from '@shifting/ui/displayText';
import { parseGitHubReference, type GitHubReference } from '../githubReference';

/** Something a message links: a pull request or issue, a review comment on one, or any other page. */
export type ChatLink = { key: string; href: string } & (
  | { kind: 'item'; reference: GitHubReference }
  | { kind: 'comment'; reference: GitHubReference; comment: number }
  | { kind: 'page'; title: string; where: string });

/** A web address, or `owner/repo#12`, which never starts inside an address or a word. */
const LINK = /https?:\/\/[^\s<>()\]]*[^\s<>()\].,!?;:'"*]|(?<![\p{L}\p{N}_&/.-])[a-z0-9][a-z0-9-]*\/[a-z0-9_.-]+#[1-9][0-9]*(?![\p{L}\p{N}_])/giu;
// ponytail: fenced and inline code only; a link in code indented by four spaces still counts as one.
const CODE = /^ {0,3}(`{3,}|~{3,})[^\n]*(?:\n[^]*?(?:^ {0,3}\1[`~]*[ \t]*$|(?![^]))|$)|(?<!`)(`+)(?!`)[^]*?(?<!`)\2(?!`)/gm;

/** What a message links, in order and each once, leaving out what stands in code. */
export function chatLinks(text: string): ChatLink[] {
  const links = new Map<string, ChatLink>();
  for (const [found] of text.replace(CODE, ' ').matchAll(LINK)) {
    const link = linkOf(found);
    if (link !== null && !links.has(link.key)) links.set(link.key, link);
  }
  return [...links.values()];
}

const held = new WeakMap<ChatMessage, ChatLink[]>();

/** What a message links, looked for once: a changed one is another object, and a chat holds thousands as each new one comes. */
export function linksOf(message: ChatMessage): ChatLink[] {
  const links = held.get(message) ?? (message.deleted ? [] : chatLinks(message.text));
  held.set(message, links);
  return links;
}

const linkOf = (found: string): ChatLink | null => /^https?:/i.test(found) ? pageLink(found) : itemLink(`https://github.com/${found.replace('#', '/issues/')}`);

/** A text with each pull request, issue and comment it links as the number alone, where there's little room. */
export const withNumbers = (text: string): string => text.replace(LINK, found => {
  const link = linkOf(found);
  return link === null || link.kind === 'page' ? found : `#${link.reference.number}`;
});

/** GitHub answers /issues/{number} for a pull request too, so which one it is shows once it's read. */
function itemLink(href: string): ChatLink | null {
  const reference = parseGitHubReference(href);
  return reference === null ? null : { kind: 'item', key: itemKey(reference), href, reference };
}

/** A topic about a pull request or issue is named `owner/repo#12 Its title`, which reads as `#12 Its title`; any other topic is its own words. */
export function topicAbout(name: string): { reference: GitHubReference; short: string } | null {
  const [link] = chatLinks(name);
  return link?.kind === 'item' && name.toLowerCase().split(' ', 1)[0] === itemKey(link.reference) ? { reference: link.reference, short: name.slice(name.indexOf('#')) } : null;
}

export const itemKey = ({ owner, repo, number }: GitHubReference): string => `${owner}/${repo}#${number}`.toLowerCase();

function pageLink(href: string): ChatLink | null {
  let url: URL;
  let path: string[];
  try {
    url = new URL(href);
    path = url.pathname.split('/').slice(1).map(decodeURIComponent);
  }
  catch { return null; }
  const page = (title: string, where: string): ChatLink => ({ kind: 'page', key: href, href, title, where });
  const host = url.hostname.toLowerCase().replace(/^www\./, '');
  const [owner, repo, area, name, ...rest] = path;
  const repository = `${owner}/${repo}`;
  if (host === 'github.com') {
    // Any tab of a pull request is still that pull request, but for one commit of it.
    const sha = area === 'commit' ? name : area === 'pull' && /^(?:commits|changes)$/.test(rest[0] ?? '') ? rest[1] : undefined;
    const item = itemLink(`https://github.com/${owner}/${repo}/${area}/${name}`);
    const comment = area === 'pull' ? /^#(?:discussion_)?r([1-9]\d*)$/.exec(url.hash)?.[1] : undefined;
    if (item?.kind === 'item' && comment !== undefined) return { kind: 'comment', key: `comment:${comment}`, href, reference: item.reference, comment: Number(comment) };
    if (sha !== undefined && /^[0-9a-f]{7,40}$/i.test(sha)) return page(`Commit ${shortSha(sha)}`, repository);
    if (item !== null) return item;
    if (area === 'blob' && rest.length > 0) {
      const lines = /^#L(\d+)(?:-L(\d+))?/.exec(url.hash);
      return page(`${rest.at(-1)}${lines === null ? '' : `:${lines[1]}${lines[2] === undefined ? '' : `–${lines[2]}`}`}`, repository);
    }
  }
  const last = path.filter(part => part !== '');
  return page(last.length === 0 ? host : last.join('/'), host);
}
