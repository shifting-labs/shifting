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
import { useEffect, useState } from 'react';
import { getCached, setCached } from '../dataCache';
import { errorMessage } from '../errorMessage';
import type { PullRequestDto } from '../types';
import { ATTENTION_SEED } from './attention';
import { readAttentionPrs } from './attentionPrs';

/** The pull requests that may ask for the viewer, as stored: read on mount, after a sync, and as main sends changed rows. Null until the first read. */
export function useAttentionPrs(): { prs: PullRequestDto[] | null; error: string | null } {
  const [prs, setPrs] = useState<PullRequestDto[] | null>(() => getCached<PullRequestDto[]>(ATTENTION_SEED.prs) ?? null);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    let active = true;
    let request = 0;
    const reload = () => {
      const current = ++request;
      void readAttentionPrs().then(rows => {
        if (!active || current !== request) return;
        setCached(ATTENTION_SEED.prs, rows);
        setPrs(rows); setError(null);
      }).catch(error => {
        if (active && current === request) setError(errorMessage(error));
      });
    };
    const updated = (event: Event) => {
      request++;
      // A CustomEvent sent without rows carries null, a plain Event none at all.
      const rows = (event as CustomEvent<PullRequestDto[] | null | undefined>).detail;
      if (rows == null) { reload(); return; }
      setCached(ATTENTION_SEED.prs, rows);
      setPrs(rows);
      setError(null);
    };
    reload();
    const stopSync = window.bridge.onPullRequestsSynced(reload);
    window.addEventListener('shifting:pr-attention-updated', updated);
    window.addEventListener('shifting:pr-monitor-changed', reload);
    return () => {
      active = false;
      stopSync();
      window.removeEventListener('shifting:pr-attention-updated', updated);
      window.removeEventListener('shifting:pr-monitor-changed', reload);
    };
  }, []);
  return { prs, error };
}
