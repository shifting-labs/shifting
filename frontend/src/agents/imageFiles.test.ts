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
import { readSelectedImages } from './imageFiles';

it('rejects a selection over the remaining image count before opening files', async () => {
  await expect(readSelectedImages(['missing.png', 'also-missing.png'], 1)).rejects.toThrow('Select one image');
});

it('accepts an image at the byte limit and refuses a larger one', async () => {
  const directory = await mkdtemp(path.join(tmpdir(), 'shifting-images-'));
  try {
    const image = path.join(directory, 'screenshot.PNG');
    await writeFile(image, 'image');
    await truncate(image, MAX_ATTACHMENT_BYTES);
    const [picked] = await readSelectedImages([image], 1);
    expect(picked).toMatchObject({ name: 'screenshot.PNG', mediaType: 'image/png' });
    expect(picked.bytes).toHaveLength(MAX_ATTACHMENT_BYTES);
    await truncate(image, MAX_ATTACHMENT_BYTES + 1);
    await expect(readSelectedImages([image], 1)).rejects.toThrow('under 10 MiB');
  }
  finally { await rm(directory, { recursive: true, force: true }); }
});
