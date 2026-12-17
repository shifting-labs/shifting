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
import { createContext } from 'react';
import type { InAppBrowserTab, WebPageRead } from '../types';
import { signInAddress, withoutSecrets } from '../webPageRules';
import { jiraAccountLabel, jiraTicketLink, type JiraConnection } from './contracts';

export const AskTicket = createContext<ReturnType<typeof askTicket>>(null);

/** A sign-in space doesn't identify a Jira account. Offer a ticket only when exactly one connected account matches the page. */
export function askTicket(page: Pick<InAppBrowserTab, 'url' | 'private' | 'error' | 'certError' | 'loading'>, connections: JiraConnection[]) {
  if (page.private || page.error || page.certError || page.loading) return null;
  const address = page.url;
  const ticket = jiraTicketLink(address);
  if (!ticket || signInAddress(address)) return null;
  const url = new URL(address);
  if (url.username || url.password) return null;
  const matches = connections.filter(connection => connection.state === 'connected' && !connection.duplicateOf)
    .flatMap(connection => connection.sites.filter(site => URL.parse(site.url)?.origin === ticket.origin)
      .map(site => ({ connectionId: connection.id, cloudId: site.id, account: jiraAccountLabel(connection) })));
  return matches.length === 1 ? { ...matches[0], address: withoutSecrets(address), key: ticket.key } : null;
}

/** A redirect, a failed front-page read or a password field discovered on Send must never turn another page into the ticket. */
export function ticketSite(ticket: ReturnType<typeof askTicket>, front: WebPageRead | null) {
  if (!ticket || front?.url !== ticket.address || (front.read !== 'WHOLE' && front.read !== 'PART')) return undefined;
  return { connectionId: ticket.connectionId, cloudId: ticket.cloudId };
}
