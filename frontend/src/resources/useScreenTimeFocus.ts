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
import { useEffect } from 'react';
import { workspaceLocationFromRoute } from '../workspaces/model';

// A review's route names the review, not its task; the review screen notes which task it is once it has loaded it.
const reviewTasks = new Map<string, string>();

export function rememberReviewTask(reviewId: string, taskId: string): void {
  reviewTasks.set(reviewId, taskId);
}

/**
 * Tells the main process which task's page is in front, and whether its terminal has focus, so it can count the
 * user's time on the task. Routes change by pushState too, which fires no event, so it also looks every few seconds.
 */
export function useScreenTimeFocus(): void {
  useEffect(() => {
    let last = '';
    const report = () => {
      const location = workspaceLocationFromRoute(window.location.hash);
      const taskId = location?.agentTaskId ?? (location?.reviewId === undefined ? null : reviewTasks.get(location.reviewId) ?? null);
      const focus = taskId === null ? null : { taskId, surface: document.activeElement?.closest('.xterm') ? 'TERMINAL' as const : 'PAGE' as const };
      const key = JSON.stringify(focus);
      if (key === last) return;
      last = key;
      try {
        void window.bridge.reportResourceFocus(focus).catch(() => undefined);
      } catch {
        // Counting your time is never worth breaking the page for, such as in a window whose bridge lacks the call.
      }
    };
    report();
    const timer = window.setInterval(report, 5_000);
    window.addEventListener('hashchange', report);
    document.addEventListener('focusin', report);
    document.addEventListener('focusout', report);
    return () => {
      window.clearInterval(timer);
      window.removeEventListener('hashchange', report);
      document.removeEventListener('focusin', report);
      document.removeEventListener('focusout', report);
    };
  }, []);
}
