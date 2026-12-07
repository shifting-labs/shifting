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
import { Sparkles } from 'lucide-react';
import { useState } from 'react';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import { PageIcon } from './BrowserRail';
import { host } from './SitePanel';
import type { InAppBrowserTab } from './types';

/** What Ask sends: the page's title and address, the quoted text or link, and the question. Nothing else leaves the page. */
export function askMessage(page: Pick<InAppBrowserTab, 'title' | 'url'>, quote: string, link: string | null, question: string): string {
  const about = `About the page “${page.title || page.url}” (${page.url})`;
  const quoted = quote ? `, where it says:\n${quote.split('\n').map(line => `> ${line}`).join('\n')}` : link ? `, and its link ${link}` : '';
  return `${about}${quoted}\n\n${question.trim()}`;
}

/** Ask about this page: the Assistant answers, or a task starts with the question drafted. */
export function AskPanel({ tab, quote, link, onClose, onAssistant, onTask }: {
  tab: InAppBrowserTab;
  quote: string;
  link: string | null;
  onClose: () => void;
  onAssistant: (message: string) => void;
  onTask: (draft: string) => void;
}) {
  const ref = usePopoverDismiss<HTMLDivElement>(onClose, true);
  const [question, setQuestion] = useState('');
  const message = askMessage(tab, quote, link, question);
  return <div ref={ref} className="ask-panel" role="dialog" aria-label="Ask about this page">
    <div className="ask-panel__head"><Sparkles size={14} aria-hidden="true" />Ask about this page</div>
    <div className="ask-panel__page"><PageIcon tab={tab} /><span className="ask-panel__title">{tab.name ?? (tab.title || tab.url)}</span><span className="ask-panel__host">{host(tab.url)}</span></div>
    {(quote || link) && <blockquote className="ask-panel__quote">{quote || link}</blockquote>}
    <textarea className="sh-input ask-panel__question" aria-label="Question" rows={3} autoFocus placeholder="What would you like to know?" value={question}
      onChange={event => setQuestion(event.target.value)}
      onKeyDown={event => { if (event.key === 'Enter' && (event.metaKey || event.ctrlKey) && question.trim()) onAssistant(message); }} />
    <div className="ask-panel__foot">
      <span className="ask-panel__note">Sends the page address{quote ? ' and your selection' : link ? ' and the link' : ''}.</span>
      <button type="button" className="sh-button" disabled={!question.trim()} onClick={() => onTask(message)}>Start a task</button>
      <button type="button" className="sh-button sh-button--primary" disabled={!question.trim()} onClick={() => onAssistant(message)}>Ask Assistant</button>
    </div>
  </div>;
}
