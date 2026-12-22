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
import fs from 'node:fs';

/** Replaces the file whole, readable by this user alone. */
export function writePrivateJson(file: string, value: unknown): void {
  fs.writeFileSync(`${file}.tmp`, JSON.stringify(value), { mode: 0o600 });
  fs.chmodSync(`${file}.tmp`, 0o600);
  fs.renameSync(`${file}.tmp`, file);
}

/** A private JSON file, read once and kept. `parse` turns what it holds into this version's shape, and `{}` into the start. */
export class PrivateJsonFile<T> {
  private saved: T | null = null;

  constructor(private readonly file: () => string, private readonly name: string, private readonly parse: (value: Record<string, unknown>) => T) {}

  read(): T {
    if (this.saved !== null) return this.saved;
    try { this.saved = this.parse(JSON.parse(fs.readFileSync(this.file(), 'utf8')) as Record<string, unknown>); }
    catch (error) {
      if ((error as NodeJS.ErrnoException).code !== 'ENOENT') console.warn(`Unable to read ${this.name}`, error);
      this.saved = this.parse({});
    }
    return this.saved;
  }

  write(next: T): void {
    writePrivateJson(this.file(), next);
    this.saved = next;
  }
}
