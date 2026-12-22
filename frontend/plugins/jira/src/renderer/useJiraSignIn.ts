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
import { useCallback, useEffect, useRef, useState } from 'react';
import type { JiraConnection } from '../contracts';
import { useJiraHost } from './host';

const message = (cause: unknown) => cause instanceof Error ? cause.message : String(cause);

/** Checks an account whose sign-in is open in the browser until it finishes; after ten minutes that takes a `check` of the user's own. */
export function useJiraSignIn(connection: JiraConnection | null, onChanged: (connection: JiraConnection) => void) {
  const host = useJiraHost();
  const [error, setError] = useState<string | null>(null);
  const [paused, setPaused] = useState(false);
  const [checking, setChecking] = useState(false);
  const checkActive = useRef(false);
  const mounted = useRef(true);
  useEffect(() => { mounted.current = true; return () => { mounted.current = false; }; }, []);
  const changed = useRef(onChanged);
  changed.current = onChanged;
  const id = connection?.id ?? null;
  const authorizationUrl = connection?.authorizationUrl ?? null;
  const pending = connection?.state === 'pending';
  useEffect(() => {
    setError(null); setPaused(false);
    if (!pending || id === null) return;
    let active = true;
    let timer: number | undefined;
    let delay = 2_000;
    const deadline = Date.now() + 10 * 60_000;
    const poll = async () => {
      if (!active) return;
      if (Date.now() >= deadline) { setPaused(true); return; }
      try {
        const value = await host.bridge.refreshJiraConnection(id);
        if (!active) return;
        setError(null); changed.current(value);
        if (value.state !== 'pending') return;
      }
      catch (cause) { if (active) setError(message(cause)); }
      if (active) { delay = Math.min(delay * 2, 15_000); timer = window.setTimeout(() => { void poll(); }, Math.min(delay, Math.max(0, deadline - Date.now()))); }
    };
    timer = window.setTimeout(() => { void poll(); }, delay);
    return () => { active = false; window.clearTimeout(timer); };
  }, [id, authorizationUrl, pending, host.bridge]);
  const check = useCallback(async () => {
    if (checkActive.current || id === null) return;
    checkActive.current = true; setChecking(true); setError(null);
    try { const value = await host.bridge.refreshJiraConnection(id); if (mounted.current) changed.current(value); }
    catch (cause) { if (mounted.current) setError(message(cause)); }
    finally { checkActive.current = false; if (mounted.current) setChecking(false); }
  }, [id, host.bridge]);
  return { error, setError, paused, checking, check };
}
