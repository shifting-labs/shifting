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
import { GOOGLE_CHANGED, type GoogleBridge, type GoogleStatus } from '../contracts';

const POLL_MS = 1200;

/** True while Shifting waits on the connector's install or on a browser sign-in. */
export const googleWorking = (status: GoogleStatus | null) => status !== null
  && (status.connector.state === 'INSTALLING' || status.signIn?.state === 'CHECKING' || status.signIn?.state === 'WAITING');

/**
 * The connector and accounts, read again on focus and while something runs. Only an action the user started reports an error;
 * a background read that fails keeps what is on screen.
 */
export function useGoogle(bridge: GoogleBridge) {
  const [status, setStatus] = useState<GoogleStatus | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [pending, setPending] = useState(false);
  const revision = useRef(0);
  const mounted = useRef(true);
  const reload = useCallback(async () => {
    const current = ++revision.current;
    try {
      const next = await bridge.getGoogleStatus();
      if (mounted.current && current === revision.current) { setStatus(next); setLoadError(null); }
    } catch (cause) {
      if (mounted.current && current === revision.current) setLoadError(cause instanceof Error ? cause.message : 'Unable to read Google settings.');
    }
  }, [bridge]);
  useEffect(() => {
    mounted.current = true;
    const refresh = () => { void reload(); };
    refresh();
    window.addEventListener(GOOGLE_CHANGED, refresh);
    window.addEventListener('focus', refresh);
    return () => { mounted.current = false; window.removeEventListener(GOOGLE_CHANGED, refresh); window.removeEventListener('focus', refresh); };
  }, [reload]);
  const working = googleWorking(status);
  useEffect(() => {
    if (!working) return;
    const timer = window.setInterval(() => { void reload(); }, POLL_MS);
    return () => window.clearInterval(timer);
  }, [working, reload]);
  const act = async (action: () => Promise<GoogleStatus>) => {
    revision.current++; setPending(true); setError(null);
    try {
      const next = await action();
      if (mounted.current) { setStatus(next); window.dispatchEvent(new Event(GOOGLE_CHANGED)); }
    } catch (cause) {
      if (mounted.current) setError(cause instanceof Error ? cause.message : 'Google request failed.');
    } finally { if (mounted.current) setPending(false); }
  };
  return { status, error, loadError, busy: pending || working, act, reload };
}
