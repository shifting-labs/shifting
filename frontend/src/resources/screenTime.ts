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
// Main-process tracker for "your time": how long each task's page, editor or terminal was in front of the user.

export type Surface = 'PAGE' | 'EDITOR' | 'TERMINAL';
/** What the window shows, as the renderer reports it: a task's page, or its terminal while the terminal has focus. */
export type Focus = { taskId: string; surface: 'PAGE' | 'TERMINAL' } | null;
export type ScreenTimeEntry = { taskId: string; day: string; surface: Surface; seconds: number };

export const TICK_SECONDS = 15;
/** Without mouse or keyboard input for this long, the user is taken to be away. */
export const AWAY_SECONDS = 60;

export type TrackerHost = {
  now(): Date;
  /** Seconds since the last mouse or keyboard input anywhere on the Mac. */
  idleSeconds(): number;
  /** Whether a Shifting window is the active window. */
  windowFocused(): boolean;
  /** The task whose editor is showing in the active window, if any; it covers the task's page. */
  visibleEditorTask(): string | null;
  send(entries: ScreenTimeEntry[]): Promise<void>;
};

/** Local calendar day, as the backend stores it. */
export function localDay(date: Date): string {
  const pad = (value: number) => String(value).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
}

export class ScreenTimeTracker {
  private focus: Focus = null;
  private readonly pending = new Map<string, ScreenTimeEntry>();
  private sending = false;

  constructor(private readonly host: TrackerHost) {}

  setFocus(focus: Focus): void {
    this.focus = focus;
  }

  /** Counts one tick for what is in front, when Shifting is active and the user is not away. */
  tick(seconds = TICK_SECONDS): void {
    if (!this.host.windowFocused() || this.host.idleSeconds() >= AWAY_SECONDS) return;
    const editor = this.host.visibleEditorTask();
    const front = editor !== null ? { taskId: editor, surface: 'EDITOR' as const } : this.focus;
    if (front === null) return;
    this.add({ taskId: front.taskId, day: localDay(this.host.now()), surface: front.surface, seconds });
  }

  /** Sends what has built up; a failed send keeps it for the next one, so time is never counted twice or lost. */
  async flush(): Promise<void> {
    if (this.sending || this.pending.size === 0) return;
    const entries = [...this.pending.values()];
    this.pending.clear();
    this.sending = true;
    try {
      await this.host.send(entries);
    } catch {
      for (const entry of entries) this.add(entry);
    } finally {
      this.sending = false;
    }
  }

  private add(entry: ScreenTimeEntry): void {
    const key = `${entry.taskId}|${entry.day}|${entry.surface}`;
    const known = this.pending.get(key);
    this.pending.set(key, known ? { ...known, seconds: known.seconds + entry.seconds } : entry);
  }
}
