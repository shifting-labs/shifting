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

const IMAGES: Record<string, string> = { '.png': 'image/png', '.gif': 'image/gif', '.jpg': 'image/jpeg', '.jpeg': 'image/jpeg' };
const MAX_FILES = 8;
/** The backend's TaskFile.MAX_BYTES. */
const MAX_FILE_BYTES = 20 * 1024 * 1024;

/** A picked file that isn't a picture the agent can see: the name it gets in the task's folder, and its own. */
export type PickedFile = { name: string; title: string; bytes: Buffer };

/** The name a file gets in a task's folder, which the message names without spaces or quotes. */
export function savedName(title: string): string {
  const extension = /\.[A-Za-z0-9]{1,10}$/.exec(title)?.[0] ?? '';
  const stem = title.slice(0, title.length - extension.length).normalize('NFKD').replace(/[\u0300-\u036f]/g, '').replace(/[^A-Za-z0-9._-]+/g, '-')
    .replace(/^[^A-Za-z0-9]+/, '').slice(0, 80).replace(/[-.]+$/, '');
  return `${stem || 'file'}${extension}`;
}

/** Reads what the user picked: pictures the agent sees with the message, and other files it reads from the task's folder. */
export async function readPicked(filePaths: string[], imagesLeft: number): Promise<{ images: Omit<AgentDraftAttachmentDto, 'id'>[]; files: PickedFile[] }> {
  const mediaType = (filePath: string): string | undefined => IMAGES[path.extname(filePath).toLowerCase()];
  const pictures = filePaths.filter(filePath => mediaType(filePath) !== undefined).length;
  if (pictures > imagesLeft) {
    throw new Error(imagesLeft === 0 ? 'Remove an image before adding another' : `Select ${imagesLeft === 1 ? 'one image' : `up to ${imagesLeft} images`}`);
  }
  if (filePaths.length - pictures > MAX_FILES) throw new Error(`Select up to ${MAX_FILES} files`);
  const images: Omit<AgentDraftAttachmentDto, 'id'>[] = [];
  const files: PickedFile[] = [];
  for (const filePath of filePaths) {
    const title = path.basename(filePath);
    const type = mediaType(filePath);
    if (type !== undefined) images.push({ name: title, mediaType: type, bytes: await readWhole(filePath, title, MAX_ATTACHMENT_BYTES, 'an image under 10 MiB') });
    else files.push({ name: savedName(title), title, bytes: await readWhole(filePath, title, MAX_FILE_BYTES, 'a file of 20 MB or less') });
  }
  return { images, files };
}

async function readWhole(filePath: string, name: string, limit: number, wanted: string): Promise<Buffer> {
  const file = await open(filePath, constants.O_RDONLY | constants.O_NONBLOCK);
  try {
    const stat = await file.stat();
    if (!stat.isFile() || stat.size > limit) throw new Error(`${name} must be ${wanted}`);
    // A file can grow after stat. The extra byte detects growth without an unbounded read.
    const buffer = Buffer.alloc(stat.size + 1);
    let length = 0;
    while (length < buffer.length) {
      const { bytesRead } = await file.read(buffer, length, buffer.length - length, length);
      if (bytesRead === 0) break;
      length += bytesRead;
    }
    if (length > stat.size) throw new Error(`${name} changed while reading. Select it again.`);
    return buffer.subarray(0, length);
  }
  finally { await file.close(); }
}
