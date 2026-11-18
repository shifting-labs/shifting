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
import { constants } from 'node:fs';
import { open } from 'node:fs/promises';
import path from 'node:path';
import type { AgentDraftAttachmentDto } from '../types';
import { MAX_ATTACHMENT_BYTES } from './clipboardImage';

export async function readSelectedImages(filePaths: string[], available: number): Promise<Omit<AgentDraftAttachmentDto, 'id'>[]> {
  if (filePaths.length > available) {
    throw new Error(available === 0 ? 'Remove an image before adding another' : `Select ${available === 1 ? 'one image' : `up to ${available} images`}`);
  }
  const images: Omit<AgentDraftAttachmentDto, 'id'>[] = [];
  for (const filePath of filePaths) {
    const name = path.basename(filePath);
    const file = await open(filePath, constants.O_RDONLY | constants.O_NONBLOCK);
    try {
      const stat = await file.stat();
      if (!stat.isFile() || stat.size > MAX_ATTACHMENT_BYTES) throw new Error(`${name} must be an image under 10 MiB`);
      // A file can grow after stat. The extra byte detects growth without an unbounded read.
      const buffer = Buffer.alloc(stat.size + 1);
      let length = 0;
      while (length < buffer.length) {
        const { bytesRead } = await file.read(buffer, length, buffer.length - length, length);
        if (bytesRead === 0) break;
        length += bytesRead;
      }
      if (length > stat.size) throw new Error(`${name} changed while reading. Select it again.`);
      const extension = path.extname(name).toLowerCase();
      const mediaType = extension === '.png' ? 'image/png' : extension === '.gif' ? 'image/gif' : 'image/jpeg';
      images.push({ name, mediaType, bytes: buffer.subarray(0, length) });
    }
    finally { await file.close(); }
  }
  return images;
}
