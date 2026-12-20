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
import { errorMessage } from '../../errorMessage';
import type { GuideRecall, GuideRequest, GuideSubject, GuideView } from './contracts';

/** The host mounts only after the reviewer clicks Guide me. Each mount belongs to exactly one workspace, account and revision. */
export function useGuideSession(subject: GuideSubject, active: boolean) {
  const [view, setView] = useState<GuideView | null>(null);
  const [sending, setSending] = useState(false);
  const [problem, setProblem] = useState<string | null>(null);
  const [pending, setPending] = useState<GuideRequest | null>(null);
  const sequence = useRef(0);
  const opened = useRef(false);
  const writing = useRef(false);

  const run = useCallback(async (operation: () => Promise<GuideView>, write = false) => {
    const ticket = ++sequence.current;
    if (write) {
      writing.current = true;
      setSending(true);
    }
    try {
      const next = await operation();
      if (ticket !== sequence.current) return;
      setView(next);
      setProblem(null);
      return next;
    }
    catch (cause) {
      if (ticket === sequence.current) setProblem(errorMessage(cause));
    }
    finally {
      if (write) {
        writing.current = false;
        setSending(false);
      }
    }
  }, []);

  const read = useCallback(() => run(() => window.bridge.getGuide(subject)), [run, subject]);
  const start = useCallback((request: GuideRequest, files: { id: string; title: string }[] = []) => {
    if (writing.current) return;
    setPending(request);
    setProblem(null);
    void run(() => files.length > 0 ? window.bridge.startGuide(subject, request, files) : window.bridge.startGuide(subject, request), true);
  }, [run, subject]);

  useEffect(() => {
    if (!active || writing.current) return;
    let here = true;
    void read().then(next => {
      if (!here || !next || opened.current) return;
      opened.current = true;
      if (!next.lesson && !next.running && !next.failure) {
        start({ action: 'open', requestId: crypto.randomUUID(), version: next.version });
      }
    });
    return () => { here = false; };
  }, [active, read, start]);

  useEffect(() => {
    if (!active || sending || !view?.running || problem) return;
    const timer = window.setTimeout(() => { void read(); }, 1200);
    return () => window.clearTimeout(timer);
  }, [active, sending, view, problem, read]);

  const stop = () => {
    if (!view?.running || writing.current) return;
    const id = view.running;
    setPending(null);
    void run(() => window.bridge.stopGuide(subject, id), true);
  };
  const save = useCallback((memory: GuideRecall) => {
    if (writing.current || view?.running) return;
    return run(() => window.bridge.saveGuideRecall(subject, memory), true);
  }, [run, subject, view?.running]);
  return { view, sending, working: sending || !!view?.running, problem, pending, start, read, stop, save };
}

export type GuideSession = ReturnType<typeof useGuideSession>;
