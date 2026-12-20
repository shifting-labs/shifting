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
import { useLayoutEffect, useRef, useState, type ClipboardEvent, type RefObject } from 'react';
import { FileText, Image } from 'lucide-react';
import { pasteImage } from '../agents/clipboard';
import { fileSize, pageDetail, splitPages } from '../agents/pageBlocks';
import { ContextChip } from '../ContextChip';
import { errorMessage } from '../errorMessage';
import type { AgentDraftAttachmentDto, AssistantFileDto } from '../types';

/** A file added to words for the Assistant. It waits in main under its id until they are sent. */
export type MessageFile = { id: string; title: string; detail: string; picture: boolean; /** The picture, for its chip. */ url?: string };

/** The backend's AssistantFiles.MAXIMUM_FILES. */
const MAX_FILES = 8;

/** Lets go of files whose words were sent, or that were left out of them. */
export function dropFiles(files: readonly MessageFile[]): void {
  for (const { url } of files) if (url !== undefined) URL.revokeObjectURL(url);
  const pictures = files.filter(file => file.picture).map(file => file.id);
  const others = files.filter(file => !file.picture).map(file => file.id);
  if (pictures.length > 0) void window.bridge.discardAgentDraftAttachments(pictures).catch(() => {});
  if (others.length > 0) void window.bridge.discardPageTextDrafts(others).catch(() => {});
}

const picture = ({ id, name, mediaType, bytes }: AgentDraftAttachmentDto): MessageFile =>
  ({ id, title: name, detail: fileSize(bytes.length), picture: true, url: URL.createObjectURL(new Blob([new Uint8Array(bytes)], { type: mediaType })) });

/** Adds files to the words of a composer that asks the Assistant, with its + or ⌘U, or a picture by pasting it; their chips go over the words. */
export function useMessageFiles({ files, kept = 0, change, inputRef }: {
  files: readonly MessageFile[];
  /** How many go along from earlier messages. */
  kept?: number;
  change: (update: (now: readonly MessageFile[]) => readonly MessageFile[]) => void;
  inputRef: RefObject<HTMLTextAreaElement | null>;
}) {
  const [error, setError] = useState<string | null>(null);
  // Others may be added between a press and its files arriving, so they are counted when they arrive.
  const count = useRef(0);
  useLayoutEffect(() => { count.current = kept + files.length; });
  const add = async (read: () => Promise<MessageFile[]>) => {
    setError(null);
    try {
      const added = await read();
      if (count.current + added.length > MAX_FILES) {
        dropFiles(added);
        setError(`Add up to ${MAX_FILES} files`);
      }
      else if (added.length > 0) change(now => [...now, ...added]);
    }
    catch (failure) { setError(errorMessage(failure)); }
    inputRef.current?.focus();
  };
  return {
    error,
    attach: () => void add(async () => {
      const { images, text, pageIds } = await window.bridge.pickAgentDraftAttachments(true);
      return [...images.map(picture), ...splitPages(text).pages.map((page, index) => ({ id: pageIds[index], title: page.title, detail: pageDetail(page), picture: false }))];
    }),
    paste: (event: ClipboardEvent<HTMLTextAreaElement>) => pasteImage(event, true,
      () => void add(async () => (await window.bridge.pasteAgentDraftAttachments()).map(picture))),
    chips: <FileChips files={files} onRemove={file => {
      setError(null);
      dropFiles([file]);
      change(now => now.filter(each => each.id !== file.id));
      inputRef.current?.focus();
    }} />,
  };
}

/** The files of a message as its conversation keeps them. */
export const sentFiles = (files: readonly AssistantFileDto[] | undefined): MessageFile[] =>
  (files ?? []).map(file => ({ id: file.path, title: file.title, detail: fileSize(file.bytes), picture: file.picture != null }));

/** One chip for each file that goes with words: sent with them, or still to be. */
export function FileChips({ files, onRemove }: { files: readonly MessageFile[]; onRemove?: (file: MessageFile) => void }) {
  if (files.length === 0) return null;
  return (
    <div className="ctx-chips">
      {files.map(file => <ContextChip key={file.id} name={file.title} detail={file.detail} title={`${file.title} · ${file.detail}`}
        icon={file.url !== undefined ? <img className="page-chips__thumb" src={file.url} alt="" />
          : file.picture ? <Image size={14} aria-hidden="true" /> : <FileText size={14} aria-hidden="true" />}
        removeLabel={`Leave out ${file.title}`} onRemove={onRemove === undefined ? undefined : () => onRemove(file)} />)}
    </div>
  );
}
