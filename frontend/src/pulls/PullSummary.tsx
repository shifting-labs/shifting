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
import { Sparkle } from 'lucide-react';
import { useEffect, useState } from 'react';
import { ago } from '@shifting/ui/relativeTime';
import type { Bridge } from '../types';
import { usePullRequestBridge } from './PullRequestWorkspace';

/** What the change does, at the top of the Summary, from the read Home already made of the pull request; reaches neither the host nor a model. */
export function PullSummary({ repo, number }: { repo: string; number: number }) {
  const bridge = usePullRequestBridge();
  const [summary, setSummary] = useState<StoredIntent | null>(null);
  useEffect(() => {
    let live = true;
    Promise.resolve().then(() => bridge.findStoredPullRequestIntent(repo, number))
      .then(found => { if (live) setSummary(found); })
      .catch(() => { /* Without a read the page simply has no summary. */ });
    return () => { live = false; };
  }, [bridge, number, repo]);
  return <PullSummaryCard summary={summary} />;
}

type StoredIntent = Awaited<ReturnType<Bridge['findStoredPullRequestIntent']>>;

/** Slate's AI summary Card; nothing without a stored intent. */
export function PullSummaryCard({ summary }: { summary: StoredIntent }) {
  if (summary === null) return null;
  return (
    <section className="pr-ai-summary" aria-label="AI summary">
      <header>
        <Sparkle aria-hidden="true" />
        AI summary
        <time dateTime={summary.at} title={summary.at}>Read {ago(summary.at)}</time>
      </header>
      <p>{summary.intent}</p>
    </section>
  );
}
