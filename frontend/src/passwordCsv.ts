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
/** A sign-in read from a password export: its site, name and password. */
export type ImportedLogin = { origin: string; username: string; password: string };

/** Splits CSV text into rows of fields, with quoted fields, doubled quotes and line breaks inside quotes. */
export function csvRows(text: string): string[][] {
  const rows: string[][] = [];
  let row: string[] = [];
  let field = '';
  let quoted = false;
  for (let index = 0; index < text.length; index++) {
    const char = text[index];
    if (quoted) {
      if (char === '"' && text[index + 1] === '"') { field += '"'; index++; }
      else if (char === '"') quoted = false;
      else field += char;
    }
    else if (char === '"') quoted = true;
    else if (char === ',') { row.push(field); field = ''; }
    else if (char === '\n' || char === '\r') {
      if (char === '\r' && text[index + 1] === '\n') index++;
      row.push(field);
      if (row.some(value => value !== '')) rows.push(row);
      row = [];
      field = '';
    }
    else field += char;
  }
  row.push(field);
  if (row.some(value => value !== '')) rows.push(row);
  return rows;
}

/**
 * The https sign-ins in a password export from Chrome (name,url,username,password) or Apple Passwords
 * (Title,URL,Username,Password), found by their column names. Rows for other kinds of address are skipped.
 */
export function importedLogins(text: string): { logins: ImportedLogin[]; skipped: number } {
  const [header, ...rows] = csvRows(text.replace(/^\uFEFF/, ''));
  const column = (name: string) => (header ?? []).findIndex(value => value.trim().toLowerCase() === name);
  const [url, username, password] = [column('url'), column('username'), column('password')];
  if (url < 0 || username < 0 || password < 0) throw new Error('This file has no url, username and password columns.');
  const logins: ImportedLogin[] = [];
  let skipped = 0;
  for (const row of rows) {
    let origin: string | null = null;
    try { origin = new URL(row[url] ?? '').protocol === 'https:' ? new URL(row[url]).origin : null; }
    catch { origin = null; }
    if (origin === null || !row[password]) skipped++;
    else logins.push({ origin, username: row[username] ?? '', password: row[password] });
  }
  return { logins, skipped };
}
