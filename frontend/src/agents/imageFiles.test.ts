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
import { mkdtemp, rm, truncate, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { expect, it } from 'vitest';
import { MAX_ATTACHMENT_BYTES } from './clipboardImage';
import { readPicked, savedName } from './imageFiles';

it('rejects a selection over the remaining image count before opening files', async () => {
  await expect(readPicked(['missing.png', 'also-missing.png'], 1)).rejects.toThrow('Select one image');
  await expect(readPicked(Array.from({ length: 9 }, (_, index) => `missing-${index}.log`), 8)).rejects.toThrow('Select up to 8 files');
});

it('reads pictures and other files, each within its own limit', async () => {
  const directory = await mkdtemp(path.join(tmpdir(), 'shifting-images-'));
  try {
    const image = path.join(directory, 'screenshot.PNG');
    const report = path.join(directory, 'Q4 report (final).pdf');
    await writeFile(image, 'image');
    await writeFile(report, 'pdf');
    await truncate(image, MAX_ATTACHMENT_BYTES);
    const { images: [picked], files } = await readPicked([image, report], 1);
    expect(picked).toMatchObject({ name: 'screenshot.PNG', mediaType: 'image/png' });
    expect(picked.bytes).toHaveLength(MAX_ATTACHMENT_BYTES);
    expect(files.map(file => [file.name, file.title, file.bytes.toString()])).toEqual([['Q4-report-final.pdf', 'Q4 report (final).pdf', 'pdf']]);
    await truncate(image, MAX_ATTACHMENT_BYTES + 1);
    await expect(readPicked([image], 1)).rejects.toThrow('under 10 MiB');
    await truncate(report, 20 * 1024 * 1024 + 1);
    await expect(readPicked([report], 1)).rejects.toThrow('20 MB or less');
    await expect(readPicked([directory], 1)).rejects.toThrow('must be a file');
  }
  finally { await rm(directory, { recursive: true, force: true }); }
});

it('gives a file a name its task’s folder takes, whatever it is called on the Mac', () => {
  // As the backend's TaskFile accepts it.
  const accepted = /^[A-Za-z0-9](?:[A-Za-z0-9._-]{0,98}[A-Za-z0-9_-])?$/;
  const names = { 'error.log': 'error.log', 'Résumé v2.docx': 'Resume-v2.docx', '报告.pdf': 'file.pdf', '.env': 'file.env', 'Makefile': 'Makefile', 'a b/c.txt': 'a-b-c.txt',
    'ends with dots...': 'ends-with-dots', 'archive.tar.gz': 'archive.tar.gz', [`${'x'.repeat(200)}.csv`]: `${'x'.repeat(80)}.csv`, '“quoted”.md': 'quoted.md', '...': 'file' };
  for (const [title, name] of Object.entries(names)) {
    expect(savedName(title)).toBe(name);
    expect(savedName(title)).toMatch(accepted);
  }
});
